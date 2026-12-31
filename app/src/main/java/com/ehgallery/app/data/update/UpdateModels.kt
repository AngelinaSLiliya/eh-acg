package com.ehgallery.app.data.update

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Default GitHub owner for the public release feed (user-confirmed). */
const val UPDATE_DEFAULT_OWNER = "AngelinaSLiliya"

/** Default GitHub repository for the public release feed (user-confirmed). */
const val UPDATE_DEFAULT_REPO = "eh-acg"

/** GitHub REST API base used by [GitHubUpdateClient]. */
const val UPDATE_DEFAULT_API_BASE_URL = "https://api.github.com"

/**
 * Number of releases requested from the GitHub release-list endpoint when
 * routing around a release whose `minFromVersionCode` is newer than the
 * running client. The public repository has few releases; pagination is
 * intentionally not implemented yet.
 */
const val UPDATE_RELEASES_PER_PAGE = 30

/**
 * Configuration for the in-app updater.
 *
 * The default values point at the public `AngelinaSLiliya/eh-acg` repository
 * and require no token. A blank/placeholder owner or repo (or [enabled] =
 * false) disables the updater. The API base URL is injectable so tests can
 * point the client at a local MockWebServer.
 */
data class UpdateConfig(
    val owner: String = UPDATE_DEFAULT_OWNER,
    val repo: String = UPDATE_DEFAULT_REPO,
    val enabled: Boolean = true,
    val apiBaseUrl: String = UPDATE_DEFAULT_API_BASE_URL,
) {
    /** True when owner/repo look like real values rather than placeholders. */
    val isConfigured: Boolean
        get() {
            val o = owner.trim().lowercase()
            val r = repo.trim().lowercase()
            if (o.isEmpty() || r.isEmpty()) return false
            return o !in PLACEHOLDERS && r !in PLACEHOLDERS
        }

    /** `GET` URL for the latest non-draft, non-prerelease release. */
    val releasesLatestUrl: String
        get() = "${apiBaseUrl.trim().trimEnd('/')}/repos/${owner.trim()}/${repo.trim()}/releases/latest"

    /**
     * `GET` URL for the published release list, newest first. Used only by
     * version routing when the latest release is gated for this client.
     */
    val releasesUrl: String
        get() = "${apiBaseUrl.trim().trimEnd('/')}/repos/${owner.trim()}/${repo.trim()}/releases?per_page=$UPDATE_RELEASES_PER_PAGE"

    private companion object {
        val PLACEHOLDERS = setOf(
            "owner",
            "repo",
            "your_owner",
            "your_repo",
            "your-github-username",
            "your-repo",
            "changeme",
            "placeholder",
        )
    }
}

/**
 * One installable release as resolved from the GitHub release plus its
 * `update.json` / `SHA256SUMS.txt` assets.
 *
 * [versionCode] is 0 when no `update.json` (or a manifest without a
 * versionCode) was available; in that case the manager falls back to semantic
 * comparison of [versionName]. [sha256] is null when no valid checksum could
 * be resolved, and the downloader refuses such a release. [downloadUrl] is the
 * APK asset's `browser_download_url`.
 *
 * [minFromVersionCode] is the minimum installed `versionCode` allowed to jump
 * directly to this release. `0` (also the default for old cached JSON without
 * the field) means unrestricted, preserving the pre-routing behavior.
 */
@Serializable
data class UpdateRelease(
    val versionName: String,
    val versionCode: Int = 0,
    val tag: String = "",
    val apkAsset: String = "",
    val sha256: String? = null,
    val size: Long = 0L,
    val notes: String = "",
    val htmlUrl: String = "",
    val publishedAt: String = "",
    val downloadUrl: String = "",
    val minFromVersionCode: Int = 0,
)

/** JSON (de)serialization for the cached "last known release" preference. */
object UpdateReleaseCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(release: UpdateRelease): String =
        runCatching { json.encodeToString(release) }.getOrDefault("")

    fun decode(raw: String?): UpdateRelease? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<UpdateRelease>(raw) }
            .getOrNull()
            ?.takeIf { it.versionName.isNotBlank() }
    }
}

/** Machine-readable reason attached to [UpdateState.Error]. */
enum class UpdateErrorKind {
    RATE_LIMITED,
    NOT_FOUND,
    NETWORK,
    INVALID_RELEASE,
    CHECKSUM_MISSING,
    CHECKSUM_MISMATCH,
    SIZE_MISMATCH,
    DOWNLOAD_FAILED,
    FILE_ERROR,
    VERIFICATION_FAILED,
    INSTALL_FAILED,
    UNKNOWN,
}

/**
 * UI-facing state of the updater. Only one value is active at a time.
 *
 * - [Idle]: nothing to show (initial state, or a startup check failed
 *   silently / was dismissed).
 * - [Disabled]: debug build or updater not configured.
 * - [Checking]: a check is in flight; [Checking.manual] tells whether it was
 *   triggered from "check for updates".
 * - [Available]: a newer release was found and is waiting for the user.
 * - [Downloading]: APK download in progress.
 * - [ReadyToInstall]: APK downloaded and checksum-verified; ready for
 *   [UpdateManager.installDownloaded].
 * - [NeedsInstallPermission]: the system "install unknown apps" permission is
 *   missing; the settings screen was opened. Call
 *   [UpdateManager.onResumeAfterInstallPermission] when the user returns.
 * - [Installing]: the system package installer was launched. The app can
 *   never install silently; the user still has to confirm in the system UI.
 * - [UpToDate]: the latest release is not newer than the running app.
 * - [Skipped]: the latest release matches the user's ignored version.
 * - [Error]: a manual check, download or install failed. Startup check
 *   failures never produce this state (they stay [Idle]).
 */
sealed interface UpdateState {
    data object Idle : UpdateState

    data object Disabled : UpdateState

    data class Checking(val manual: Boolean = false) : UpdateState

    data class Available(val release: UpdateRelease) : UpdateState

    data class Downloading(
        val release: UpdateRelease,
        val bytesRead: Long = 0L,
        val totalBytes: Long = 0L,
    ) : UpdateState {
        /** 0f..1f when the total size is known, otherwise null (indeterminate). */
        val progress: Float?
            get() = if (totalBytes > 0L) {
                (bytesRead.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            } else {
                null
            }
    }

    data class ReadyToInstall(
        val release: UpdateRelease,
        val apkPath: String,
    ) : UpdateState

    data class NeedsInstallPermission(
        val release: UpdateRelease,
        val apkPath: String,
    ) : UpdateState

    data class Installing(
        val release: UpdateRelease,
        val apkPath: String,
    ) : UpdateState

    data class UpToDate(
        val checkedAtMs: Long = 0L,
        val manual: Boolean = false,
    ) : UpdateState

    data class Skipped(val release: UpdateRelease) : UpdateState

    data class Error(
        val kind: UpdateErrorKind,
        val message: String,
        val release: UpdateRelease? = null,
        val manual: Boolean = false,
        val retryAfterMs: Long? = null,
    ) : UpdateState
}

/**
 * Return value of [UpdateManager.checkForUpdates]. The same information is
 * published through [UpdateManager.state]; the return value lets a manual
 * "check for updates" button show a snackbar for throttled/failed attempts
 * without having to interpret the state.
 */
sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: UpdateRelease) : UpdateCheckResult

    data object UpToDate : UpdateCheckResult

    data object Skipped : UpdateCheckResult

    /** Startup 24h throttle or manual 10s throttle; no network request was made. */
    data object Throttled : UpdateCheckResult

    /** A download or install is in flight; no check was attempted. */
    data object Busy : UpdateCheckResult

    data object Disabled : UpdateCheckResult

    data class Failed(
        val kind: UpdateErrorKind,
        val message: String,
        val retryAfterMs: Long? = null,
        /** True for startup checks: callers must not show an error dialog. */
        val silent: Boolean = false,
    ) : UpdateCheckResult
}

/**
 * Persistent preferences owned by the updater. Kept separate from
 * `AppPreferences` so the updater can be injected/unit-tested with
 * [InMemoryUpdatePreferences]; production uses [SharedPrefsUpdatePreferences].
 *
 * `cachedReleaseJson` is the release currently selected for this client (the
 * latest release, or the routed intermediate release) and
 * `cachedLatestReleaseJson` is the last raw `releases/latest` release. Both are
 * JSON. They let a `304 Not Modified` response re-evaluate the release:
 * "later" prompts can reappear after the 24h startup throttle while "ignored"
 * versions stay suppressed through [skippedVersion]. Keeping the raw latest
 * separately means a gated latest is offered as soon as the app has upgraded
 * to the intermediate release, without another release-list query.
 */
interface UpdatePreferences {
    /** Wall-clock time (ms) of the last network check attempt. */
    var lastCheckMs: Long

    /** ETag of the last `releases/latest` response, sent as `If-None-Match`. */
    var etag: String?

    /** Normalized version name the user chose to ignore (e.g. "1.2.0"). */
    var skippedVersion: String?

    /** Auto-download preference; defaults to false (user-confirmed). */
    var autoDownload: Boolean

    /** Last version announced as available (informational for the UI). */
    var lastNotifiedVersion: String?

    /** Epoch ms before which checks should back off after a 403/429. */
    var rateLimitedUntilMs: Long

    /** JSON of the release selected for this client (latest or routed intermediate). */
    var cachedReleaseJson: String?

    /**
     * JSON of the last raw `releases/latest` [UpdateRelease]. Missing in older
     * preference files; callers fall back to [cachedReleaseJson].
     */
    var cachedLatestReleaseJson: String?
}

/**
 * SharedPreferences-backed [UpdatePreferences] in its own file
 * (`eh_gallery_update_prefs`), independent of `AppPreferences`.
 */
class SharedPrefsUpdatePreferences(context: Context) : UpdatePreferences {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override var lastCheckMs: Long
        get() = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_CHECK_MS, value).apply()
        }

    override var etag: String?
        get() = prefs.getString(KEY_ETAG, null)
        set(value) = putOptionalString(KEY_ETAG, value)

    override var skippedVersion: String?
        get() = prefs.getString(KEY_SKIPPED_VERSION, null)
        set(value) = putOptionalString(KEY_SKIPPED_VERSION, value)

    override var autoDownload: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DOWNLOAD, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD, value).apply()
        }

    override var lastNotifiedVersion: String?
        get() = prefs.getString(KEY_LAST_NOTIFIED_VERSION, null)
        set(value) = putOptionalString(KEY_LAST_NOTIFIED_VERSION, value)

    override var rateLimitedUntilMs: Long
        get() = prefs.getLong(KEY_RATE_LIMITED_UNTIL_MS, 0L)
        set(value) {
            prefs.edit().putLong(KEY_RATE_LIMITED_UNTIL_MS, value).apply()
        }

    override var cachedReleaseJson: String?
        get() = prefs.getString(KEY_CACHED_RELEASE_JSON, null)
        set(value) = putOptionalString(KEY_CACHED_RELEASE_JSON, value)

    override var cachedLatestReleaseJson: String?
        get() = prefs.getString(KEY_CACHED_LATEST_RELEASE_JSON, null)
        set(value) = putOptionalString(KEY_CACHED_LATEST_RELEASE_JSON, value)

    private fun putOptionalString(key: String, value: String?) {
        prefs.edit().apply {
            if (value.isNullOrBlank()) remove(key) else putString(key, value)
        }.apply()
    }

    companion object {
        const val PREFS_NAME = "eh_gallery_update_prefs"
        const val KEY_LAST_CHECK_MS = "update_last_check_ms"
        const val KEY_ETAG = "update_etag"
        const val KEY_SKIPPED_VERSION = "update_skipped_version"
        const val KEY_AUTO_DOWNLOAD = "update_auto_download"
        const val KEY_LAST_NOTIFIED_VERSION = "update_last_notified_version"
        const val KEY_RATE_LIMITED_UNTIL_MS = "update_rate_limited_until_ms"
        const val KEY_CACHED_RELEASE_JSON = "update_cached_release_json"
        const val KEY_CACHED_LATEST_RELEASE_JSON = "update_cached_latest_release_json"
    }
}

/** In-memory [UpdatePreferences] for tests and previews. */
class InMemoryUpdatePreferences(
    override var lastCheckMs: Long = 0L,
    override var etag: String? = null,
    override var skippedVersion: String? = null,
    override var autoDownload: Boolean = false,
    override var lastNotifiedVersion: String? = null,
    override var rateLimitedUntilMs: Long = 0L,
    override var cachedReleaseJson: String? = null,
    override var cachedLatestReleaseJson: String? = null,
) : UpdatePreferences
