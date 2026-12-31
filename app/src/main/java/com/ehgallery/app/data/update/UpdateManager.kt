package com.ehgallery.app.data.update

import android.content.Context
import com.ehgallery.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Orchestrates update checks, APK downloads, verification and installation for
 * the UI. Pure state machine around injectable [GitHubUpdateClient],
 * [UpdatePreferences], [UpdateDownloader] and [UpdateInstaller].
 *
 * ### Behavior
 * - **Startup check** (`checkForUpdates(manual = false)`): at most once per
 *   24h (tracked via [UpdatePreferences.lastCheckMs]); sends the cached ETag;
 *   failures (rate limit, 404, network) are silent — [state] returns to
 *   [UpdateState.Idle] and [UpdateCheckResult.Failed.silent] is true. Never
 *   throws for network/parse failures.
 * - **Manual check** (`checkForUpdates(manual = true)`): at most once per 10s;
 *   failures become [UpdateState.Error] and a non-silent
 *   [UpdateCheckResult.Failed] so the UI can show a message.
 * - **304 / ETag**: the cached release (from `update.json` at the last 200
 *   response) is re-evaluated, so "later" prompts can reappear after the 24h
 *   throttle and "ignored" versions remain suppressed via
 *   [UpdatePreferences.skippedVersion].
 * - **403/429 backoff**: `Retry-After` / `X-RateLimit-Reset` is persisted in
 *   [UpdatePreferences.rateLimitedUntilMs]; no request is made before it
 *   expires. Startup stays silent; manual reports `RATE_LIMITED`.
 * - **Skipped version**: a release whose normalized `versionName` or `tag`
 *   equals [UpdatePreferences.skippedVersion] becomes [UpdateState.Skipped]
 *   and is never offered or auto-downloaded.
 * - **Version decision**: [VersionCompare.isNewerRelease] — versionCode first,
 *   semantic version name fallback.
 * - **Version routing**: a release whose `minFromVersionCode` is above the
 *   installed versionCode is never offered as a direct update. When that
 *   release is the latest one, the manager asks
 *   [GitHubUpdateClient.fetchEligibleRelease] for the highest directly
 *   reachable intermediate release, caches that selected release (while also
 *   keeping the raw latest release for 304 re-evaluation) and runs the normal
 *   [handleRelease] flow (skip / auto-download / notify) with it. If no
 *   intermediate release qualifies, a manual check reports a NOT_FOUND error
 *   and a startup check stays silent. An unrestricted latest release (gate 0 or
 *   at/below the installed versionCode), and a retry after routing to a cached
 *   intermediate release, never query the release list. Once the app upgrades
 *   to that intermediate release, a 304 for the unchanged latest release
 *   offers the newly reachable latest directly.
 * - **Auto-download**: off by default ([UpdatePreferences.autoDownload] =
 *   false). When enabled, a newly found (non-skipped) release starts
 *   downloading immediately; installation still goes through the system
 *   installer and the user's confirmation.
 * - **Debug / unconfigured**: [enabled] is false; [state] is
 *   [UpdateState.Disabled] and every operation is a no-op.
 *
 * ### UI integration
 * Observe [state]; show the "new version" dialog for [UpdateState.Available]
 * with "download & update" → [startDownload], "later" → [dismiss], "ignore
 * version" → [skipVersion]. Download progress is in [UpdateState.Downloading];
 * call [installDownloaded] from [UpdateState.ReadyToInstall]. When the state is
 * [UpdateState.NeedsInstallPermission], the unknown-sources settings screen
 * has already been opened; call [onResumeAfterInstallPermission] when the
 * screen resumes. When the state is [UpdateState.Installing], the system
 * installer is on top; returning from it resets to [UpdateState.ReadyToInstall]
 * via [onResumeAfterInstallPermission] if the user cancelled.
 *
 * For a manual check, also inspect the returned [UpdateCheckResult]:
 * [UpdateCheckResult.Throttled] means the 10s throttle suppressed the request
 * (the state is unchanged), and [UpdateCheckResult.Failed] carries the
 * user-presentable message for the snackbar (the state is [UpdateState.Error]).
 * A startup check never shows an error: it returns
 * [UpdateCheckResult.Failed] with `silent = true` and resets to
 * [UpdateState.Idle].
 *
 * Provide a long-lived scope (application/ViewModel scope), not a composable's
 * `rememberCoroutineScope`, because downloads/installs outlive a single screen.
 */
class UpdateManager(
    private val client: GitHubUpdateClient,
    private val prefs: UpdatePreferences,
    private val scope: CoroutineScope,
    private val downloadDir: File,
    private val installer: UpdateInstaller,
    private val config: UpdateConfig = UpdateConfig(),
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val isDebug: Boolean = BuildConfig.DEBUG,
    private val clock: () -> Long = System::currentTimeMillis,
    private val downloader: UpdateDownloader =
        HttpUpdateDownloader(downloadDir = downloadDir, userAgentVersion = currentVersionName),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Production/UI constructor: builds the default client, preferences,
     * download directory (`cacheDir/updates`) and Android installer from
     * [context]. Everything can still be overridden for tests/previews.
     */
    constructor(
        context: Context,
        scope: CoroutineScope,
        client: GitHubUpdateClient? = null,
        prefs: UpdatePreferences = SharedPrefsUpdatePreferences(context),
        config: UpdateConfig = UpdateConfig(),
        currentVersionName: String = BuildConfig.VERSION_NAME,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        isDebug: Boolean = BuildConfig.DEBUG,
        clock: () -> Long = System::currentTimeMillis,
        downloadDir: File = defaultDownloadDir(context),
        installer: UpdateInstaller = AndroidUpdateInstaller(
            context.applicationContext,
            currentVersionCode,
            currentVersionName,
        ),
        downloader: UpdateDownloader? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        client = client ?: GitHubUpdateClient(userAgentVersion = currentVersionName),
        prefs = prefs,
        scope = scope,
        downloadDir = downloadDir,
        installer = installer,
        config = config,
        currentVersionName = currentVersionName,
        currentVersionCode = currentVersionCode,
        isDebug = isDebug,
        clock = clock,
        downloader = downloader
            ?: HttpUpdateDownloader(downloadDir = downloadDir, userAgentVersion = currentVersionName),
        ioDispatcher = ioDispatcher,
    )

    /** False for debug builds or an unconfigured/disabled [UpdateConfig]. */
    val enabled: Boolean = config.enabled && config.isConfigured && !isDebug

    private val _state = MutableStateFlow<UpdateState>(
        if (enabled) UpdateState.Idle else UpdateState.Disabled,
    )

    /** Current UI state; see [UpdateState]. */
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Auto-download preference (default false). */
    val autoDownload: Boolean
        get() = prefs.autoDownload

    /** Wall-clock time (ms) of the last check attempt, or 0 if never checked. */
    val lastCheckMs: Long
        get() = prefs.lastCheckMs

    /** Normalized version the user chose to ignore, if any. */
    val skippedVersion: String?
        get() = prefs.skippedVersion

    /** Last version announced as available (for UI badges/informational use). */
    val lastNotifiedVersion: String?
        get() = prefs.lastNotifiedVersion

    /** Epoch ms before which GitHub requests are backed off after a 403/429. */
    val rateLimitedUntilMs: Long
        get() = prefs.rateLimitedUntilMs

    private val checkMutex = Mutex()
    private val lock = Any()
    private var lastAttemptMs: Long = prefs.lastCheckMs
    private var currentRelease: UpdateRelease? = null
    private var downloadJob: Job? = null
    private var installJob: Job? = null
    private var downloadedRelease: UpdateRelease? = null
    private var downloadedFile: File? = null

    /**
     * Checks GitHub for the latest release.
     *
     * @param manual false for the automatic startup check (24h throttle, silent
     *   failures), true for a user-triggered check (10s throttle, visible
     *   errors). Never throws for network/parse/HTTP failures; coroutine
     *   cancellation is propagated.
     * @return a summary of the outcome; [state] carries the same information
     *   for UI observation.
     */
    suspend fun checkForUpdates(manual: Boolean = false): UpdateCheckResult {
        if (!enabled) {
            _state.value = UpdateState.Disabled
            return UpdateCheckResult.Disabled
        }
        return checkMutex.withLock {
            val now = clock()
            // Never interrupt an active download/install or discard a package
            // that is already downloaded and waiting to be installed.
            if (isBusyState(_state.value)) return@withLock UpdateCheckResult.Busy
            if (!manual && !isStartupCheckDue(now)) return@withLock UpdateCheckResult.Throttled
            val rateLimitedUntil = prefs.rateLimitedUntilMs
            if (now < rateLimitedUntil) {
                val retryAfterMs = rateLimitedUntil - now
                val message = "GitHub 访问受限，请稍后再试。"
                if (manual) {
                    _state.value = UpdateState.Error(
                        kind = UpdateErrorKind.RATE_LIMITED,
                        message = message,
                        release = currentRelease,
                        manual = true,
                        retryAfterMs = retryAfterMs,
                    )
                    return@withLock UpdateCheckResult.Failed(
                        kind = UpdateErrorKind.RATE_LIMITED,
                        message = message,
                        retryAfterMs = retryAfterMs,
                        silent = false,
                    )
                }
                return@withLock UpdateCheckResult.Failed(
                    kind = UpdateErrorKind.RATE_LIMITED,
                    message = message,
                    retryAfterMs = retryAfterMs,
                    silent = true,
                )
            }
            if (manual && now - lastAttemptMs < MANUAL_CHECK_INTERVAL_MS) {
                return@withLock UpdateCheckResult.Throttled
            }
            // Record the attempt up front so the startup 24h throttle and the
            // manual 10s throttle also hold when the request fails or the
            // process dies mid-flight.
            lastAttemptMs = now
            prefs.lastCheckMs = now
            _state.value = UpdateState.Checking(manual)
            try {
                when (val result = client.fetchLatest(config, etag = prefs.etag)) {
                    is GitHubReleaseResult.UpToDate -> {
                        if (!result.etag.isNullOrBlank()) prefs.etag = result.etag
                        handleCachedRelease(manual, now)
                    }
                    is GitHubReleaseResult.Update -> {
                        prefs.etag = result.etag
                        prefs.cachedLatestReleaseJson = UpdateReleaseCodec.encode(result.release)
                        prefs.cachedReleaseJson = UpdateReleaseCodec.encode(result.release)
                        handleFetchedRelease(result.release, manual, now)
                    }
                    is GitHubReleaseResult.RateLimited -> handleFetchFailure(result, manual, now)
                    is GitHubReleaseResult.NotFound -> handleFetchFailure(result, manual, now)
                    is GitHubReleaseResult.NetworkError -> handleFetchFailure(result, manual, now)
                }
            } catch (e: CancellationException) {
                // A cancelled check must not leave a spinner behind.
                _state.update { state ->
                    if (state is UpdateState.Checking) UpdateState.Idle else state
                }
                throw e
            } catch (e: Throwable) {
                val message = "检查更新失败：${e.message ?: "未知错误"}"
                if (manual) {
                    _state.value = UpdateState.Error(
                        kind = UpdateErrorKind.NETWORK,
                        message = message,
                        release = currentRelease,
                        manual = true,
                    )
                    UpdateCheckResult.Failed(
                        kind = UpdateErrorKind.NETWORK,
                        message = message,
                        silent = false,
                    )
                } else {
                    _state.value = UpdateState.Idle
                    UpdateCheckResult.Failed(
                        kind = UpdateErrorKind.NETWORK,
                        message = message,
                        silent = true,
                    )
                }
            }
        }
    }

    /**
     * Dismisses the update prompt ("later"). [UpdateState.Available],
     * [UpdateState.Skipped], [UpdateState.UpToDate] and [UpdateState.Error]
     * become [UpdateState.Idle]; an active download/install is left untouched.
     * If an install failed but the downloaded package is still present and
     * verified, the state returns to [UpdateState.ReadyToInstall] so the user
     * can retry installing.
     */
    fun dismiss() {
        val file = downloadedFile
        val release = downloadedRelease
        _state.update { state ->
            when (state) {
                is UpdateState.Available,
                is UpdateState.Skipped,
                is UpdateState.UpToDate,
                -> UpdateState.Idle
                is UpdateState.Error -> {
                    if (file != null && release != null && file.isFile && state.release == release) {
                        UpdateState.ReadyToInstall(release, file.absolutePath)
                    } else {
                        UpdateState.Idle
                    }
                }
                else -> state
            }
        }
    }

    /**
     * Remembers [version] as ignored: it will not be offered (or
     * auto-downloaded) again until a newer release appears or
     * [clearSkippedVersion] is called. Any active download/package for that
     * version is cancelled/removed.
     */
    fun skipVersion(version: String) {
        val normalized = VersionCompare.normalizeVersionName(version)
        if (normalized.isEmpty()) return
        // The system installer is already reading the package; do not delete it
        // out from under the installer or hide the in-progress install.
        if (_state.value is UpdateState.Installing) return
        prefs.skippedVersion = normalized
        val release = currentRelease ?: releaseOf(_state.value) ?: return
        if (!matchesSkipped(release, normalized)) return
        if (!VersionCompare.isNewerRelease(release, currentVersionName, currentVersionCode)) return
        var job: Job? = null
        var fileToDelete: File? = null
        synchronized(lock) {
            job = downloadJob
            downloadJob = null
            fileToDelete = downloadedFile
            downloadedFile = null
            downloadedRelease = null
        }
        job?.cancel()
        fileToDelete?.let { file -> runCatching { if (file.exists()) file.delete() } }
        _state.value = UpdateState.Skipped(release)
    }

    /** Clears the ignored version so the next check can offer it again. */
    fun clearSkippedVersion() {
        prefs.skippedVersion = null
        _state.update { state ->
            if (state is UpdateState.Skipped) UpdateState.Idle else state
        }
    }

    /**
     * Enables/disables auto-download. When enabled while an update is already
     * [UpdateState.Available], the download starts immediately. Default is
     * false; enabling it never installs silently.
     */
    fun setAutoDownload(auto: Boolean) {
        prefs.autoDownload = auto
        if (!auto || !enabled) return
        val release = currentRelease ?: return
        if (_state.value is UpdateState.Available && !isSkipped(release)) {
            startDownloadInternal(release)
        }
    }

    /**
     * Starts downloading the release currently offered by the updater.
     * No-op when nothing is available, the release is ignored, a download or
     * install is already running, or the release is not newer. A release
     * without a valid SHA-256 is refused with
     * [UpdateErrorKind.CHECKSUM_MISSING].
     */
    fun startDownload() {
        if (!enabled) return
        val release = releaseOf(_state.value) ?: currentRelease ?: return
        startDownloadInternal(release)
    }

    /**
     * Cancels an in-progress download. The partial file is removed by the
     * downloader and the state returns to [UpdateState.Available]. No-op when
     * no download is running.
     */
    fun cancelDownload() {
        val job = synchronized(lock) {
            val active = downloadJob
            downloadJob = null
            active
        }
        job?.cancel()
        _state.update { state ->
            if (state is UpdateState.Downloading) UpdateState.Available(state.release) else state
        }
    }

    /**
     * Verifies the downloaded APK (SHA-256 again, then package name,
     * versionCode and signing certificate via [UpdateInstaller]) and either
     * opens the unknown-sources settings screen or launches the system package
     * installer. Never installs silently. No-op when nothing has been
     * downloaded or a download/install is already running.
     */
    fun installDownloaded() {
        if (!enabled) return
        synchronized(lock) {
            if (installJob?.isActive == true) return
            val state = _state.value
            if (state is UpdateState.Downloading) return
            val release = downloadedRelease ?: return
            val file = downloadedFile ?: return
            val stateRelease = releaseOf(state)
            if (stateRelease != null && stateRelease != release) return
            val allowed = state is UpdateState.ReadyToInstall ||
                state is UpdateState.NeedsInstallPermission ||
                state is UpdateState.Error ||
                state is UpdateState.Installing ||
                state is UpdateState.Idle
            if (!allowed) return
            val job = scope.launch { runInstall(release, file) }
            installJob = job
            job.invokeOnCompletion {
                synchronized(lock) {
                    if (installJob === job) installJob = null
                }
            }
        }
    }

    /**
     * Call from the UI when the app resumes (e.g. after returning from the
     * "install unknown apps" settings screen or from the system installer).
     *
     * - [UpdateState.NeedsInstallPermission]: if permission is now granted,
     *   retries [installDownloaded]; otherwise stays waiting.
     * - [UpdateState.Installing]: the system installer is no longer on top; if
     *   the user cancelled it, the state returns to
     *   [UpdateState.ReadyToInstall] so they can try again. (If the update was
     *   actually installed, the process is replaced and this state is gone.)
     */
    fun onResumeAfterInstallPermission() {
        if (!enabled) return
        when (_state.value) {
            is UpdateState.NeedsInstallPermission -> {
                if (installer.canRequestPackageInstalls()) {
                    installDownloaded()
                }
            }
            is UpdateState.Installing -> {
                _state.update { state ->
                    if (state is UpdateState.Installing) {
                        UpdateState.ReadyToInstall(state.release, state.apkPath)
                    } else {
                        state
                    }
                }
            }
            else -> Unit
        }
    }

    // ---------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------

    private fun isBusyState(state: UpdateState): Boolean =
        state is UpdateState.Downloading ||
            state is UpdateState.ReadyToInstall ||
            state is UpdateState.NeedsInstallPermission ||
            state is UpdateState.Installing ||
            downloadJob?.isActive == true ||
            installJob?.isActive == true

    private fun isStartupCheckDue(now: Long): Boolean {
        val last = prefs.lastCheckMs
        return last <= 0L || now - last >= STARTUP_CHECK_INTERVAL_MS
    }

    /**
     * Re-evaluates the ETag cache after a 304. The raw latest response is kept
     * separately from the release selected for this client:
     *
     * - The latest release is newer and directly reachable (e.g. the app has
     *   since upgraded to the previously cached intermediate release): offer
     *   the latest release without querying the release list.
     * - The latest release is still gated for this client: offer the cached
     *   intermediate selection when it is still eligible, otherwise route
     *   again. The gated latest itself is never offered.
     * - The latest release is not newer: behave as before ([UpdateState.UpToDate]).
     *
     * Older preference files only have [UpdatePreferences.cachedReleaseJson];
     * it is treated as both the latest and the selection, preserving the old
     * behavior (including routing when it turns out to be gated).
     */
    private suspend fun handleCachedRelease(
        manual: Boolean,
        now: Long,
    ): UpdateCheckResult {
        val cachedLatest = UpdateReleaseCodec.decode(prefs.cachedLatestReleaseJson)
        val cachedSelected = UpdateReleaseCodec.decode(prefs.cachedReleaseJson)
        if (cachedLatest == null && cachedSelected == null) {
            _state.value = UpdateState.UpToDate(checkedAtMs = now, manual = manual)
            return UpdateCheckResult.UpToDate
        }
        val latest = cachedLatest ?: cachedSelected!!
        val selected = cachedSelected ?: latest
        if (cachedLatest == null) {
            // Migrate a legacy cache: before routing existed, the cached
            // release was always the raw latest response.
            prefs.cachedLatestReleaseJson = UpdateReleaseCodec.encode(latest)
        }

        val latestIsNewer = VersionCompare.isNewerRelease(
            latest,
            currentVersionName,
            currentVersionCode,
        )
        if (latestIsNewer && !UpdateRouting.isDirectlyReachable(latest, currentVersionCode)) {
            if (selected != latest &&
                UpdateRouting.isEligibleRelease(selected, currentVersionName, currentVersionCode)
            ) {
                return handleRelease(selected, manual, now)
            }
            return routeToEligibleRelease(manual, now)
        }
        if (latestIsNewer) {
            // The previously gated latest is now directly reachable (typically
            // right after upgrading to the cached intermediate release). Keep
            // the effective selection in sync and offer it.
            prefs.cachedReleaseJson = UpdateReleaseCodec.encode(latest)
        }
        return handleRelease(latest, manual, now)
    }

    /**
     * Handles a release obtained from a fresh `releases/latest` response. When
     * it is newer than the running app but its
     * `minFromVersionCode` gate is above the installed versionCode, the
     * release itself is never offered: the highest directly reachable
     * intermediate release is requested from the release list instead and,
     * when found, cached (while the `releases/latest` ETag is kept) and passed
     * through the normal [handleRelease] flow (skip / auto-download / notify).
     * If no candidate qualifies, a readable NOT_FOUND failure is reported
     * (silent for startup checks); the gated latest stays out of the UI.
     */
    private suspend fun handleFetchedRelease(
        release: UpdateRelease,
        manual: Boolean,
        now: Long,
    ): UpdateCheckResult {
        val gated = VersionCompare.isNewerRelease(release, currentVersionName, currentVersionCode) &&
            !UpdateRouting.isDirectlyReachable(release, currentVersionCode)
        if (!gated) return handleRelease(release, manual, now)
        return routeToEligibleRelease(manual, now)
    }

    /**
     * Queries the release list for the highest directly reachable intermediate
     * release. On success the selected release replaces
     * [UpdatePreferences.cachedReleaseJson] (the latest ETag and
     * [UpdatePreferences.cachedLatestReleaseJson] stay untouched) and runs
     * through the normal [handleRelease] flow so skip / auto-download / notify
     * all use it. A missing candidate is reported as a readable NOT_FOUND.
     */
    private suspend fun routeToEligibleRelease(
        manual: Boolean,
        now: Long,
    ): UpdateCheckResult {
        return when (
            val routed = client.fetchEligibleRelease(
                config = config,
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
            )
        ) {
            is GitHubReleaseResult.Update -> {
                // Cache the release actually selected for this client. The
                // ETag of the latest response is kept (it belongs to
                // `releases/latest`), so a later 304 re-evaluates this
                // intermediate release (or, once the app has upgraded, the raw
                // latest) without another release-list query.
                prefs.cachedReleaseJson = UpdateReleaseCodec.encode(routed.release)
                handleRelease(routed.release, manual, now)
            }
            is GitHubReleaseResult.UpToDate -> failCheck(
                kind = UpdateErrorKind.NOT_FOUND,
                message = UPDATE_NO_ELIGIBLE_MESSAGE,
                manual = manual,
            )
            is GitHubReleaseResult.RateLimited -> handleFetchFailure(routed, manual, now)
            is GitHubReleaseResult.NotFound -> handleFetchFailure(routed, manual, now)
            is GitHubReleaseResult.NetworkError -> handleFetchFailure(routed, manual, now)
        }
    }

    /**
     * Maps a failed GitHub query (latest or release-list routing) to state and
     * result, keeping the existing semantics: rate limits persist their
     * backoff, startup failures stay silent and manual failures are visible.
     */
    private fun handleFetchFailure(
        result: GitHubReleaseResult,
        manual: Boolean,
        now: Long,
    ): UpdateCheckResult = when (result) {
        is GitHubReleaseResult.RateLimited -> {
            val retryAfterMs = result.retryAfterMs
                .coerceAtLeast(RateLimitHeaders.MIN_BACKOFF_MS)
            prefs.rateLimitedUntilMs = now + retryAfterMs
            failCheck(
                kind = UpdateErrorKind.RATE_LIMITED,
                message = "GitHub 访问受限，请稍后再试。",
                manual = manual,
                retryAfterMs = retryAfterMs,
            )
        }
        is GitHubReleaseResult.NotFound -> failCheck(
            kind = UpdateErrorKind.NOT_FOUND,
            message = result.message?.takeIf { it.isNotBlank() } ?: "未找到可用发布。",
            manual = manual,
        )
        is GitHubReleaseResult.NetworkError -> failCheck(
            kind = UpdateErrorKind.NETWORK,
            message = result.message.ifBlank { "无法连接 GitHub，请检查网络或 VPN 设置。" },
            manual = manual,
        )
        // These branches are unreachable for a failed query; keep the mapping
        // total and conservative.
        is GitHubReleaseResult.UpToDate,
        is GitHubReleaseResult.Update,
        -> failCheck(
            kind = UpdateErrorKind.NOT_FOUND,
            message = UPDATE_NO_ELIGIBLE_MESSAGE,
            manual = manual,
        )
    }

    private fun failCheck(
        kind: UpdateErrorKind,
        message: String,
        manual: Boolean,
        retryAfterMs: Long? = null,
    ): UpdateCheckResult {
        if (manual) {
            _state.value = UpdateState.Error(
                kind = kind,
                message = message,
                release = currentRelease,
                manual = true,
                retryAfterMs = retryAfterMs,
            )
            return UpdateCheckResult.Failed(
                kind = kind,
                message = message,
                retryAfterMs = retryAfterMs,
                silent = false,
            )
        }
        _state.value = UpdateState.Idle
        return UpdateCheckResult.Failed(
            kind = kind,
            message = message,
            retryAfterMs = retryAfterMs,
            silent = true,
        )
    }

    private fun handleRelease(
        release: UpdateRelease,
        manual: Boolean,
        now: Long,
    ): UpdateCheckResult {
        currentRelease = release
        if (isSkipped(release)) {
            _state.value = UpdateState.Skipped(release)
            return UpdateCheckResult.Skipped
        }
        if (!VersionCompare.isNewerRelease(release, currentVersionName, currentVersionCode)) {
            _state.value = UpdateState.UpToDate(checkedAtMs = now, manual = manual)
            return UpdateCheckResult.UpToDate
        }
        prefs.lastNotifiedVersion = release.versionName
        _state.value = UpdateState.Available(release)
        if (prefs.autoDownload) {
            startDownloadInternal(release)
        }
        return UpdateCheckResult.UpdateAvailable(release)
    }

    private fun startDownloadInternal(release: UpdateRelease) {
        if (!enabled) return
        if (isSkipped(release)) return
        if (!VersionCompare.isNewerRelease(release, currentVersionName, currentVersionCode)) return
        val sha = release.sha256?.trim()
        if (sha == null || !Sha256.isHex64(sha)) {
            _state.value = UpdateState.Error(
                kind = UpdateErrorKind.CHECKSUM_MISSING,
                message = "发布缺少有效的 SHA-256 校验信息，已拒绝下载。",
                release = release,
                manual = false,
            )
            return
        }
        synchronized(lock) {
            if (downloadJob?.isActive == true || installJob?.isActive == true) return
            val state = _state.value
            if (state is UpdateState.ReadyToInstall ||
                state is UpdateState.NeedsInstallPermission ||
                state is UpdateState.Installing
            ) {
                return
            }
            currentRelease = release
            // A fresh download supersedes any previous package (including one
            // left over from a failed install attempt).
            val oldFile = downloadedFile
            downloadedFile = null
            downloadedRelease = null
            oldFile?.let { file -> runCatching { if (file.exists()) file.delete() } }
            _state.value = UpdateState.Downloading(
                release = release,
                bytesRead = 0L,
                totalBytes = release.size.coerceAtLeast(0L),
            )
            val job = scope.launch { runDownload(release) }
            downloadJob = job
            job.invokeOnCompletion {
                synchronized(lock) {
                    if (downloadJob === job) downloadJob = null
                }
            }
        }
    }

    private suspend fun runDownload(release: UpdateRelease) {
        try {
            val result = downloader.download(release) { bytesRead, totalBytes ->
                _state.update { state ->
                    if (state is UpdateState.Downloading && state.release == release) {
                        state.copy(
                            bytesRead = bytesRead.coerceAtLeast(0L),
                            totalBytes = if (totalBytes > 0L) totalBytes else state.totalBytes,
                        )
                    } else {
                        state
                    }
                }
            }
            when (result) {
                is UpdateDownloadResult.Success -> {
                    synchronized(lock) {
                        downloadedRelease = release
                        downloadedFile = result.file
                    }
                    _state.update { state ->
                        if (state is UpdateState.Downloading && state.release == release) {
                            UpdateState.ReadyToInstall(release, result.file.absolutePath)
                        } else {
                            state
                        }
                    }
                }
                is UpdateDownloadResult.Failure -> {
                    _state.update { state ->
                        if (state is UpdateState.Downloading && state.release == release) {
                            UpdateState.Error(
                                kind = result.kind,
                                message = result.message,
                                release = release,
                                manual = false,
                            )
                        } else {
                            state
                        }
                    }
                }
                UpdateDownloadResult.Cancelled -> {
                    _state.update { state ->
                        if (state is UpdateState.Downloading &&
                            state.release == release &&
                            !isSkipped(release)
                        ) {
                            UpdateState.Available(release)
                        } else {
                            state
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            _state.update { state ->
                if (state is UpdateState.Downloading &&
                    state.release == release &&
                    !isSkipped(release)
                ) {
                    UpdateState.Available(release)
                } else {
                    state
                }
            }
            throw e
        } catch (e: Throwable) {
            _state.update { state ->
                if (state is UpdateState.Downloading && state.release == release) {
                    UpdateState.Error(
                        kind = UpdateErrorKind.DOWNLOAD_FAILED,
                        message = e.message ?: "下载更新失败。",
                        release = release,
                        manual = false,
                    )
                } else {
                    state
                }
            }
        }
    }

    private suspend fun runInstall(release: UpdateRelease, file: File) {
        try {
            val step = withContext(ioDispatcher) {
                if (!file.isFile) {
                    return@withContext InstallStep.Failed(
                        kind = UpdateErrorKind.DOWNLOAD_FAILED,
                        message = "安装包不存在或已被清理，请重新下载。",
                        deleteFile = false,
                    )
                }
                val expected = release.sha256?.let { Sha256.normalizeHex(it) }
                if (expected == null) {
                    return@withContext InstallStep.Failed(
                        kind = UpdateErrorKind.CHECKSUM_MISSING,
                        message = "发布缺少有效的 SHA-256 校验信息，已拒绝安装。",
                        deleteFile = true,
                    )
                }
                // Re-verify the bytes on disk right before installing, so a
                // package modified after download is rejected.
                val actual = Sha256.hexOrNull(file)
                if (actual == null || !actual.equals(expected, ignoreCase = true)) {
                    return@withContext InstallStep.Failed(
                        kind = UpdateErrorKind.CHECKSUM_MISMATCH,
                        message = "安装包校验失败（SHA-256 不一致），已删除，请重新下载。",
                        deleteFile = true,
                    )
                }
                when (val verification = installer.verifyApk(file)) {
                    is ApkVerification.Invalid -> {
                        return@withContext InstallStep.Failed(
                            kind = UpdateErrorKind.VERIFICATION_FAILED,
                            message = verification.reason,
                            deleteFile = true,
                        )
                    }
                    ApkVerification.Valid -> Unit
                }
                if (!installer.canRequestPackageInstalls()) {
                    return@withContext InstallStep.NeedsPermission
                }
                when (val launched = installer.launchInstaller(file)) {
                    is InstallLaunchResult.Started -> InstallStep.Started
                    is InstallLaunchResult.Failed -> InstallStep.Failed(
                        kind = UpdateErrorKind.INSTALL_FAILED,
                        message = launched.message,
                        deleteFile = false,
                    )
                }
            }
            when (step) {
                InstallStep.Started -> {
                    _state.update { state ->
                        if (isInstallStateFor(state, release)) {
                            UpdateState.Installing(release, file.absolutePath)
                        } else {
                            state
                        }
                    }
                }
                InstallStep.NeedsPermission -> {
                    _state.update { state ->
                        if (isInstallStateFor(state, release)) {
                            UpdateState.NeedsInstallPermission(release, file.absolutePath)
                        } else {
                            state
                        }
                    }
                    // Guide the user to the system screen. If this returns false
                    // the UI should show manual instructions; the state stays
                    // NeedsInstallPermission either way.
                    installer.openUnknownSourcesSettings()
                }
                is InstallStep.Failed -> {
                    if (step.deleteFile) clearDownloaded(file, release)
                    _state.update { state ->
                        if (isInstallStateFor(state, release)) {
                            UpdateState.Error(
                                kind = step.kind,
                                message = step.message,
                                release = release,
                                manual = false,
                            )
                        } else {
                            state
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            _state.update { state ->
                if (state is UpdateState.Installing && state.release == release) {
                    UpdateState.ReadyToInstall(release, file.absolutePath)
                } else {
                    state
                }
            }
            throw e
        } catch (e: Throwable) {
            _state.update { state ->
                if (isInstallStateFor(state, release)) {
                    UpdateState.Error(
                        kind = UpdateErrorKind.INSTALL_FAILED,
                        message = "安装失败：${e.message ?: "未知错误"}",
                        release = release,
                        manual = false,
                    )
                } else {
                    state
                }
            }
        }
    }

    private fun isInstallStateFor(state: UpdateState, release: UpdateRelease): Boolean =
        when (state) {
            is UpdateState.ReadyToInstall -> state.release == release
            is UpdateState.NeedsInstallPermission -> state.release == release
            is UpdateState.Installing -> state.release == release
            is UpdateState.Error -> state.release == release
            is UpdateState.Idle -> true
            else -> false
        }

    private fun clearDownloaded(file: File, release: UpdateRelease) {
        synchronized(lock) {
            if (downloadedFile == file && downloadedRelease == release) {
                downloadedFile = null
                downloadedRelease = null
            }
        }
        runCatching { if (file.exists()) file.delete() }
    }

    private fun releaseOf(state: UpdateState): UpdateRelease? = when (state) {
        is UpdateState.Available -> state.release
        is UpdateState.Downloading -> state.release
        is UpdateState.ReadyToInstall -> state.release
        is UpdateState.NeedsInstallPermission -> state.release
        is UpdateState.Installing -> state.release
        is UpdateState.Skipped -> state.release
        is UpdateState.Error -> state.release
        else -> null
    }

    private fun isSkipped(release: UpdateRelease): Boolean {
        val skipped = prefs.skippedVersion
            ?.let { VersionCompare.normalizeVersionName(it) }
            ?: return false
        return matchesSkipped(release, skipped)
    }

    private fun matchesSkipped(release: UpdateRelease, normalizedSkipped: String): Boolean =
        VersionCompare.normalizeVersionName(release.versionName)
            .equals(normalizedSkipped, ignoreCase = true) ||
            VersionCompare.normalizeVersionName(release.tag)
                .equals(normalizedSkipped, ignoreCase = true)

    companion object {
        /** Startup checks are throttled to at most one per 24 hours. */
        const val STARTUP_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

        /** Manual checks are throttled to at most one per 10 seconds. */
        const val MANUAL_CHECK_INTERVAL_MS = 10_000L

        /** Subdirectory of `cacheDir` shared with FileProvider (`update_paths.xml`). */
        const val DOWNLOAD_DIR_NAME = "updates"

        /** `cacheDir/updates`, the FileProvider `cache-path`. */
        fun defaultDownloadDir(context: Context): File =
            File(context.applicationContext.cacheDir, DOWNLOAD_DIR_NAME)
    }
}

private sealed interface InstallStep {
    data object Started : InstallStep

    data object NeedsPermission : InstallStep

    data class Failed(
        val kind: UpdateErrorKind,
        val message: String,
        val deleteFile: Boolean,
    ) : InstallStep
}
