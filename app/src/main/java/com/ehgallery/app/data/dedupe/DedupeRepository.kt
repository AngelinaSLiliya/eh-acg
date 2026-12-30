package com.ehgallery.app.data.dedupe

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.ehgallery.app.data.model.GalleryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Orchestrates the 1.2 conservative dedupe:
 *
 *  - queues gdata only for galleries that actually entered the screen
 *    (<=25 per request, serial, >=5 s, cached, no retries);
 *  - computes cover hashes only from thumbnails already cached by Coil
 *    (`networkCachePolicy(DISABLED)`); never downloads an image for hashing;
 *  - recomputes strict groups after each batch/hash and persists them in
 *    [DedupeStore] (manual groups survive automatic recomputation);
 *  - exposes a [StateFlow] snapshot the search/recommendation UI can observe;
 *  - records site rate-limit / ban responses into the persisted pause state so
 *    the global [NetworkPauseGate] stops every site request.
 *
 * The UI is responsible for `everVisible` tracking and for asking the
 * [DedupeVisibilityPlanner] what to show; this class never mutates a list.
 */
class DedupeRepository(
    context: Context,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val imageLoader: ImageLoader,
    val store: DedupeStore = DedupeStore(
        File(context.applicationContext.filesDir, "dedupe_store.json"),
    ),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext

    private val _snapshot = MutableStateFlow(store.snapshot())
    val snapshot: StateFlow<DedupeStoreSnapshot> = _snapshot.asStateFlow()

    private val pauseController = NetworkPauseController(store, now)
    private val groupLock = Any()
    private val gdataClient = GdataClient(client)
    private val hashInFlight = ConcurrentHashMap.newKeySet<Long>()

    /** Once a rate limit is seen, online dedupe is disabled for this process. */
    private val onlineDedupeEnabled = AtomicBoolean(true)

    private val queue = DedupeQueue(
        scope = scope,
        fetcher = { pairs -> gdataClient.fetch(pairs) },
        store = store,
        now = now,
        pauseGate = { !onlineDedupeEnabled.get() || pauseController.isPaused() },
        onBatch = { result -> onQueueBatch(result) },
    )

    init {
        // Groups persisted by an older rule set (e.g. 1.2.0 before the
        // additional-information fix) must not survive an upgrade, so rebuild
        // them from the cached metadata and cover hashes in the background.
        // Do NOT clear the old auto groups or stamp the new version up front:
        // if the process dies before recompute finishes, the store must still
        // report the old version so the next launch retries (rather than
        // leaving the user with permanently missing automatic groups). The
        // atomic store write in [recomputeGroups] switches groups + version
        // together; manual groups/overrides, settings, blocked groups and the
        // pause state are preserved by the store.
        if (store.snapshot().groupingVersion < DEDUPE_GROUPING_VERSION) {
            scope.launch(Dispatchers.IO) { recomputeGroups() }
        }
    }

    val pause: NetworkPauseController get() = pauseController

    fun isPaused(): Boolean = pauseController.isPaused()

    fun remainingPauseMs(): Long = pauseController.remainingMs()

    fun pauseUntilMs(): Long = store.pauseUntil()

    fun pauseReason(): String = store.pauseReason()

    /** Builds the OkHttp interceptor wired to the persisted pause state. */
    fun pauseGate(): NetworkPauseGate = pauseController.gate()

    /** Current settings (dedupe master switch, read-group filter, language preference). */
    val settings: DedupeSettings get() = store.settings()

    fun groupsByGid(): Map<Long, DedupeGroupInfo> = _snapshot.value.groupsByGid()

    /** All groups (auto + manual) for recommendation grouping. */
    fun groupsForRecommendations(): List<DedupeGroupInfo> = store.groups()

    /**
     * Called by the list UI with the gids currently visible on screen. Only
     * these gids are queued for gdata; cached gids are skipped by the queue.
     */
    fun onItemsVisible(items: List<GalleryItem>) {
        if (!onlineDedupeEnabled.get()) return
        if (!store.settings().enabled) return
        if (pauseController.isPaused()) return
        val pairs = items.asSequence()
            .filter { it.gid > 0L && it.token.isNotBlank() }
            .filter { store.metaFor(it.gid) == null }
            .map { it.gid to it.token }
            .distinctBy { it.first }
            .toList()
        if (pairs.isEmpty()) return
        queue.enqueue(pairs, priority = false)
    }

    /**
     * Computes and caches the perceptual hash of [item]'s thumbnail ONLY when
     * Coil already has it in memory or on disk. A network fetch is explicitly
     * disabled: an uncached thumbnail simply yields no hash (and therefore no
     * cover-based merge for that gallery, as the conservative spec requires).
     */
    fun requestCoverHash(item: GalleryItem) {
        val gid = item.gid
        val url = item.thumbUrl
        if (gid <= 0L || url.isBlank()) return
        if (store.coverFor(gid) != null) return
        if (!hashInFlight.add(gid)) return
        scope.launch(Dispatchers.IO) {
            try {
                val request = ImageRequest.Builder(appContext)
                    .data(url)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .networkCachePolicy(CachePolicy.DISABLED)
                    .allowHardware(false)
                    .build()
                val result = runCatching { imageLoader.execute(request) }.getOrNull()
                val drawable = (result as? SuccessResult)?.drawable ?: return@launch
                val bitmap = runCatching { drawable.toBitmap() }.getOrNull() ?: return@launch
                val width = bitmap.width
                val height = bitmap.height
                if (width < CoverHash.MIN_WIDTH || height < CoverHash.MIN_HEIGHT) return@launch
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                val hash = CoverHash.fromArgb(pixels, width, height) ?: return@launch
                store.putCoverHash(gid, hash)
                recomputeGroups()
            } finally {
                hashInFlight.remove(gid)
            }
        }
    }

    /**
     * Recomputes automatic groups from all known metadata + cached cover hashes
     * and stores them (manual groups/overrides are preserved by the store).
     */
    fun recomputeGroups() {
        synchronized(groupLock) {
            val snap = store.snapshot()
            if (snap.metas.isEmpty()) {
                // No cached metadata to rebuild from: clear stale auto groups
                // and stamp the current version atomically. Manual groups are
                // kept by applyAutoGroups; without this the upgrade recompute
                // would retry on every launch.
                if (snap.groupingVersion < DEDUPE_GROUPING_VERSION) {
                    store.applyAutoGroups(emptyList())
                    _snapshot.value = store.snapshot()
                } else {
                    _snapshot.value = snap
                }
                return
            }
            val metas = snap.metas.values.toList()
            val hashes = HashMap<Long, DedupeCoverHash>(snap.coverHashes.size)
            for ((key, value) in snap.coverHashes) key.toLongOrNull()?.let { hashes[it] = value }
            val policy = snap.settings.representativePolicy()
            val result = DedupeGrouper.group(metas, hashes, policy)
            store.applyAutoGroups(result)
            _snapshot.value = store.snapshot()
        }
    }

    private fun onQueueBatch(result: DedupeQueueBatchResult) {
        val error = result.error
        if (error != null) {
            classifyAndPause(error)
        }
        if (result.succeeded && result.metas.isNotEmpty()) {
            recomputeGroups()
        }
        publishSnapshot()
    }

    /**
     * A rate-limit / ban response pauses ALL site requests (persisted) and
     * disables online dedupe for the rest of this process. Normal network
     * failures never trigger this.
     */
    private fun classifyAndPause(error: Throwable) {
        val code = (error as? GdataHttpException)?.code ?: return
        val reason = when (code) {
            429 -> "站点限速（HTTP 429），已暂停全部站点请求，请稍后再试。"
            403 -> "站点返回 403（可能为临时封禁或 Cloudflare 挑战），已暂停全部站点请求，请稍后再试。"
            503 -> "站点暂时不可用（HTTP 503），已暂停全部站点请求，请稍后再试。"
            else -> return
        }
        onlineDedupeEnabled.set(false)
        val until = now() + RATE_LIMIT_PAUSE_MS
        pauseController.pause(until, reason)
        queue.discardPending()
    }

    private fun publishSnapshot() {
        _snapshot.value = store.snapshot()
    }

    // ---------------------------------------------------------------------
    // User controls
    // ---------------------------------------------------------------------

    fun setEnabled(enabled: Boolean): Boolean {
        val ok = store.setSettings(store.settings().copy(enabled = enabled))
        publishSnapshot()
        return ok
    }

    fun setFilterReadGroups(enabled: Boolean): Boolean {
        val ok = store.setSettings(store.settings().copy(filterReadGroups = enabled))
        publishSnapshot()
        return ok
    }

    fun setBlocked(groupId: String, blocked: Boolean): Boolean {
        val ok = store.setBlocked(groupId, blocked)
        publishSnapshot()
        return ok
    }

    fun clearPause() {
        pauseController.clear()
        publishSnapshot()
    }

    fun clearPublicCache() {
        store.clearPublicCache()
        publishSnapshot()
    }

    /**
     * Manual split: [gid] becomes its own manual group and the remaining
     * members stay together as a second manual group (if more than one).
     */
    fun splitGid(gid: Long): Boolean {
        val group = store.groupFor(gid) ?: return false
        if (group.memberGids.size <= 1) return false
        val rest = group.memberGids.filter { it != gid }
        val stamp = now()
        var ok = store.putManualGroup(
            DedupeGroupInfo(
                id = "manual:split:${gid}:$stamp",
                memberGids = listOf(gid),
                representativeGid = gid,
                manual = true,
            ),
            action = "split",
            note = "split gid $gid",
        )
        if (rest.isNotEmpty()) {
            ok = store.putManualGroup(
                DedupeGroupInfo(
                    id = "manual:split:rest:${gid}:$stamp",
                    memberGids = rest,
                    representativeGid = group.representativeGid.takeIf { it in rest } ?: rest.first(),
                    manual = true,
                ),
                action = "split",
                note = "split rest from gid $gid",
            ) && ok
        }
        recomputeGroups()
        publishSnapshot()
        return ok
    }

    /** Manual merge of the groups containing [gidA] and [gidB]. */
    fun mergeGroups(gidA: Long, gidB: Long): Boolean {
        if (gidA == gidB) return false
        val first = store.groupFor(gidA)
        val second = store.groupFor(gidB)
        val members = ((first?.memberGids ?: listOf(gidA)) + (second?.memberGids ?: listOf(gidB)))
            .distinct()
        if (members.size <= 1) return false
        val representative = first?.representativeGid?.takeIf { it in members }
            ?: second?.representativeGid?.takeIf { it in members }
            ?: members.first()
        val ok = store.putManualGroup(
            DedupeGroupInfo(
                id = "manual:merge:${members.minOrNull()}-${members.maxOrNull()}",
                memberGids = members,
                representativeGid = representative,
                manual = true,
            ),
            action = "merge",
            note = "merge $gidA + $gidB",
        )
        recomputeGroups()
        publishSnapshot()
        return ok
    }

    /**
     * Restores automatic behavior for [gid]'s manual group: the manual group is
     * removed and the automatic rules run again over all known metadata.
     */
    fun restoreAuto(gid: Long): Boolean {
        val group = store.groupFor(gid) ?: return false
        if (!group.manual) return false
        val ok = store.removeManualGroup(group.id)
        recomputeGroups()
        publishSnapshot()
        return ok
    }

    /** Finds the other groups currently known, for the "merge into…" picker. */
    fun otherGroups(gid: Long): List<DedupeGroupInfo> {
        val own = store.groupFor(gid)
        return store.groups()
            .filter { it.memberGids.size > 1 || own == null }
            .filter { g -> g.memberGids.none { it == gid } }
            .filter { g -> g.id != own?.id }
            .sortedBy { it.memberGids.firstOrNull() ?: 0L }
    }

    companion object {
        /** Conservative pause length after a rate-limit / ban signal. */
        const val RATE_LIMIT_PAUSE_MS: Long = 10L * 60L * 1000L
    }
}
