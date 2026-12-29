package com.ehgallery.app.data.dedupe

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Terminal outcome of one queued gdata batch.
 *
 * - `error != null`: the fetch (or [DedupeQueue.beforeRequest]) failed; no
 *   automatic retry is attempted.
 * - [discarded]: the batch was dropped via [DedupeQueue.discardPending] before
 *   it was sent (an in-flight request is never cancelled).
 * - [paused]: [DedupeQueue.pauseGate] was true, so no request was sent.
 * - `metas` is non-empty on success; [persisted] tells whether writing the
 *   metadata into the [DedupeStore] succeeded.
 * - [requestedGids] are the gids actually sent; [skippedGids] were cache hits
 *   found at enqueue/execution time and never sent.
 */
data class DedupeQueueBatchResult(
    val gids: List<Long> = emptyList(),
    val requestedGids: List<Long> = emptyList(),
    val skippedGids: List<Long> = emptyList(),
    val metas: List<DedupeGalleryMeta> = emptyList(),
    val error: Throwable? = null,
    val priority: Boolean = false,
    val discarded: Boolean = false,
    val paused: Boolean = false,
    val persisted: Boolean = true,
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
) {
    /** True only for a fetch that completed without error and was not dropped/paused. */
    val succeeded: Boolean get() = error == null && !discarded && !paused

    val fetchedCount: Int get() = metas.size
}

/**
 * Global serial gdata queue.
 *
 * Behaviour:
 * - **Serial + interval**: one worker coroutine processes batches one at a
 *   time. Two requests are at least [intervalMs] apart, measured start to
 *   start (`lastRequestAt + intervalMs - now()`). [now] and [delayFn] are
 *   injectable for deterministic tests (defaults: wall clock and `delay`).
 * - **Batching**: each enqueue is split into chunks of at most [maxBatchSize]
 *   (<= 25). A page of 25 items is one request.
 * - **Cache**: gids for which [isCached] returns true are never enqueued or
 *   sent. The cache is checked at enqueue, before the interval wait, and
 *   again just before sending; [DedupeQueueBatchResult.skippedGids] lists
 *   cache hits removed at execution. The default callback treats any stored
 *   metadata as a hit; pass a TTL-aware callback to refresh stale metadata.
 * - **Priority**: `enqueue(pairs, priority = true)` puts batches at the front
 *   of the queue (ahead of all queued normal batches). A batch already being
 *   processed is not preempted. [beforeRequest] is a yield hook called right
 *   before each actual request, so the caller can wait for user-initiated
 *   requests (the dedupe queue always yields to the user).
 * - **Discard**: [discardPending] drops all batches that have not been sent
 *   yet, including a batch that was popped and is waiting for the interval;
 *   a batch whose fetch has already started is not cancelled. [clearPending]
 *   is an alias.
 * - **Pause/circuit breaker**: if [pauseGate] is true at enqueue time nothing
 *   is queued; if it becomes true before a request is sent, the batch is
 *   dropped with `paused = true` and no request is made. Batches are not kept
 *   across a pause; re-enqueue after the pause clears. A request already in
 *   flight is not cancelled.
 * - **No retry**: a failed fetch produces `error` and the batch is not retried.
 *   Remaining batches continue. 429/403 are whatever the fetcher throws; this
 *   queue does not classify errors itself.
 * - **Completion events**: subscribe to [events] (a [SharedFlow] with no replay,
 *   buffer 64) and/or pass [onBatch]. Every terminal outcome is emitted,
 *   including failures, discards, pauses and cached-only batches. Callback
 *   exceptions are swallowed so they can never kill the worker.
 *
 * Thread-safe. `enqueue` is non-suspending; the worker runs in [scope].
 */
class DedupeQueue(
    private val scope: CoroutineScope,
    private val fetcher: suspend (List<Pair<Long, String>>) -> List<DedupeGalleryMeta>,
    private val store: DedupeStore,
    private val intervalMs: Long = DEDUPE_GDATA_INTERVAL_MS,
    private val now: () -> Long = System::currentTimeMillis,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val maxBatchSize: Int = DEDUPE_MAX_BATCH_SIZE,
    private val isCached: (Long, String) -> Boolean = { gid, _ -> store.metaFor(gid) != null },
    private val pauseGate: () -> Boolean = { false },
    private val beforeRequest: suspend () -> Unit = {},
    private val onBatch: ((DedupeQueueBatchResult) -> Unit)? = null,
) {
    init {
        require(intervalMs >= 0L) { "intervalMs must be >= 0" }
        require(maxBatchSize in 1..DEDUPE_MAX_BATCH_SIZE) {
            "maxBatchSize must be in 1..$DEDUPE_MAX_BATCH_SIZE"
        }
    }

    private data class PendingBatch(
        val pairs: List<Pair<Long, String>>,
        val gids: List<Long>,
        val priority: Boolean,
        val generation: Long,
    )

    private val lock = Any()
    private val priorityQueue = ArrayDeque<PendingBatch>()
    private val normalQueue = ArrayDeque<PendingBatch>()
    private val pendingGids = HashSet<Long>()
    private var generation = 0L
    private var worker: Job? = null
    private var lastRequestAt: Long? = null

    private val _events = MutableSharedFlow<DedupeQueueBatchResult>(extraBufferCapacity = 64)

    /** Terminal batch events for UI/repository subscription. No replay; buffer 64. */
    val events: SharedFlow<DedupeQueueBatchResult> = _events.asSharedFlow()

    /**
     * Enqueues `(gid, token)` pairs. Returns the number of unique, uncached
     * gids actually queued (0 when paused, empty, all cached or already pending).
     * Blank tokens, non-positive gids and duplicate gids are ignored.
     */
    fun enqueue(pairs: List<Pair<Long, String>>, priority: Boolean = false): Int {
        if (pairs.isEmpty()) return 0
        return synchronized(lock) {
            if (pauseGate()) return@synchronized 0
            val fresh = ArrayList<Pair<Long, String>>(pairs.size)
            val seen = HashSet<Long>(pairs.size)
            for ((gid, token) in pairs) {
                if (gid <= 0L) continue
                val trimmed = token.trim()
                if (trimmed.isEmpty()) continue
                if (!seen.add(gid)) continue
                if (gid in pendingGids) continue
                if (isCached(gid, trimmed)) continue
                fresh += gid to trimmed
            }
            if (fresh.isEmpty()) return@synchronized 0
            for (chunk in fresh.chunked(maxBatchSize)) {
                val batch = PendingBatch(
                    pairs = chunk,
                    gids = chunk.map { it.first },
                    priority = priority,
                    generation = generation,
                )
                if (priority) priorityQueue.addLast(batch) else normalQueue.addLast(batch)
                pendingGids.addAll(batch.gids)
            }
            ensureWorkerLocked()
            fresh.size
        }
    }

    /**
     * Drops every batch that has not been sent yet (queued batches and a batch
     * currently waiting for the interval). An in-flight fetch is not cancelled.
     * Returns the number of queued batches that were cleared; a discarded event
     * is emitted when at least one batch was cleared.
     */
    fun discardPending(): Int {
        val cleared: List<PendingBatch>
        synchronized(lock) {
            generation++
            val all = ArrayList<PendingBatch>(priorityQueue.size + normalQueue.size)
            all.addAll(priorityQueue)
            all.addAll(normalQueue)
            priorityQueue.clear()
            normalQueue.clear()
            pendingGids.clear()
            cleared = all
        }
        if (cleared.isNotEmpty()) {
            emit(
                DedupeQueueBatchResult(
                    gids = cleared.flatMap { it.gids },
                    discarded = true,
                    finishedAt = now(),
                ),
            )
        }
        return cleared.size
    }

    /** Alias for [discardPending]. */
    fun clearPending(): Int = discardPending()

    /** Number of batches waiting in the queues (does not include the one being processed). */
    fun pendingBatchCount(): Int = synchronized(lock) { priorityQueue.size + normalQueue.size }

    /** True when no worker is running (no queued or in-progress batch). */
    fun isIdle(): Boolean = synchronized(lock) { worker?.isActive != true }

    /**
     * Cancels the worker and clears pending batches. Unlike [discardPending],
     * this also cancels an in-flight fetch; intended for shutdown, not for
     * "scrolled away" discards.
     */
    fun close() {
        val job: Job?
        synchronized(lock) {
            generation++
            priorityQueue.clear()
            normalQueue.clear()
            pendingGids.clear()
            job = worker
            worker = null
        }
        job?.cancel()
    }

    // ------------------------------------------------------------- worker

    private fun ensureWorkerLocked() {
        val current = worker
        if (current != null && current.isActive) return
        worker = scope.launch { runWorker() }
    }

    private suspend fun runWorker() {
        while (true) {
            val batch: PendingBatch = synchronized(lock) {
                val next = when {
                    priorityQueue.isNotEmpty() -> priorityQueue.removeFirst()
                    normalQueue.isNotEmpty() -> normalQueue.removeFirst()
                    else -> null
                }
                if (next == null) {
                    worker = null
                    return
                }
                for (gid in next.gids) pendingGids.remove(gid)
                next
            }
            try {
                process(batch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Defensive: process() already catches fetcher/yield failures.
                // Anything else must not kill the worker and strand later batches.
                emit(
                    DedupeQueueBatchResult(
                        gids = batch.gids,
                        error = e,
                        priority = batch.priority,
                        finishedAt = now(),
                    ),
                )
            }
        }
    }

    private suspend fun process(batch: PendingBatch) {
        if (pauseGate()) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    priority = batch.priority,
                    paused = true,
                    finishedAt = now(),
                ),
            )
            return
        }

        // Cache check #1: before waiting.
        val skipped = ArrayList<Long>()
        val remaining = ArrayList<Pair<Long, String>>()
        for (pair in batch.pairs) {
            if (isCached(pair.first, pair.second)) skipped += pair.first else remaining += pair
        }
        if (remaining.isEmpty()) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    skippedGids = skipped,
                    priority = batch.priority,
                    finishedAt = now(),
                ),
            )
            return
        }

        // Global interval, start to start.
        val waitMs: Long = synchronized(lock) {
            val last = lastRequestAt
            if (last == null) 0L else (last + intervalMs - now()).coerceAtLeast(0L)
        }
        if (waitMs > 0L) delayFn(waitMs)

        // Discarded while waiting? Never send it.
        if (!isGenerationCurrent(batch)) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    skippedGids = skipped,
                    priority = batch.priority,
                    discarded = true,
                    finishedAt = now(),
                ),
            )
            return
        }
        if (pauseGate()) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    skippedGids = skipped,
                    priority = batch.priority,
                    paused = true,
                    finishedAt = now(),
                ),
            )
            return
        }

        // Cache check #2: another path may have stored the metadata while we waited.
        val toSend = ArrayList<Pair<Long, String>>()
        for (pair in remaining) {
            if (isCached(pair.first, pair.second)) skipped += pair.first else toSend += pair
        }
        if (toSend.isEmpty()) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    skippedGids = skipped,
                    priority = batch.priority,
                    finishedAt = now(),
                ),
            )
            return
        }

        // Yield to user-initiated requests (and let the caller check the gate).
        try {
            beforeRequest()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    requestedGids = toSend.map { it.first },
                    skippedGids = skipped,
                    error = e,
                    priority = batch.priority,
                    finishedAt = now(),
                ),
            )
            return
        }
        if (pauseGate()) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    skippedGids = skipped,
                    priority = batch.priority,
                    paused = true,
                    finishedAt = now(),
                ),
            )
            return
        }
        if (!isGenerationCurrent(batch)) {
            emit(
                DedupeQueueBatchResult(
                    gids = batch.gids,
                    skippedGids = skipped,
                    priority = batch.priority,
                    discarded = true,
                    finishedAt = now(),
                ),
            )
            return
        }

        val startedAt = now()
        synchronized(lock) { lastRequestAt = now() }
        val requested = toSend.map { it.first }
        val result = try {
            val metas = fetcher(toSend)
            val finishedAt = now()
            val persisted = store.putMetadata(metas, fetchedAt = finishedAt)
            DedupeQueueBatchResult(
                gids = batch.gids,
                requestedGids = requested,
                skippedGids = skipped,
                metas = metas,
                priority = batch.priority,
                persisted = persisted,
                startedAt = startedAt,
                finishedAt = finishedAt,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // No retry: report the failure and move on to the next batch.
            DedupeQueueBatchResult(
                gids = batch.gids,
                requestedGids = requested,
                skippedGids = skipped,
                error = e,
                priority = batch.priority,
                startedAt = startedAt,
                finishedAt = now(),
            )
        }
        emit(result)
    }

    private fun isGenerationCurrent(batch: PendingBatch): Boolean =
        synchronized(lock) { batch.generation == generation }

    private fun emit(result: DedupeQueueBatchResult) {
        _events.tryEmit(result)
        val callback = onBatch
        if (callback != null) {
            runCatching { callback(result) }
        }
    }
}
