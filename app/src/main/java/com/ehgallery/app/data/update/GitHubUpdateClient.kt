package com.ehgallery.app.data.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Result of one GitHub release query (`releases/latest`, or the release-list
 * query used for version routing).
 *
 * - [UpToDate]: HTTP 304 (ETag matched) — the cached release is still latest.
 * - [Update]: a usable non-draft, non-prerelease release with an APK asset.
 *   The caller still has to compare versions / honor skipped versions.
 * - [RateLimited]: HTTP 403/429; [RateLimited.retryAfterMs] is computed from
 *   `Retry-After` / `X-RateLimit-Reset`.
 * - [NotFound]: HTTP 404, a draft/prerelease response, or a release without a
 *   usable APK asset. [NotFound.message] is a user-presentable reason.
 * - [NetworkError]: I/O failure, timeout, non-2xx server error or malformed
 *   response.
 */
sealed interface GitHubReleaseResult {
    data class UpToDate(val etag: String? = null) : GitHubReleaseResult

    data class Update(
        val release: UpdateRelease,
        val etag: String? = null,
    ) : GitHubReleaseResult

    data class RateLimited(
        val retryAfterMs: Long,
        val message: String? = null,
    ) : GitHubReleaseResult

    data class NotFound(val message: String? = null) : GitHubReleaseResult

    data class NetworkError(
        val message: String,
        val cause: Throwable? = null,
    ) : GitHubReleaseResult
}

/**
 * Read-only GitHub Releases client for the updater.
 *
 * Uses its own [OkHttpClient] — no CookieJar, no `EhHttp` interceptor, no
 * e-hentai Referer, no Authorization header and no embedded token. Requests:
 *
 * ```
 * GET {apiBaseUrl}/repos/{owner}/{repo}/releases/latest
 * User-Agent: EH-Acg/<versionName>
 * Accept: application/vnd.github+json
 * X-GitHub-Api-Version: 2022-11-28
 * If-None-Match: <etag>            (when a previous ETag is cached)
 * ```
 *
 * When the latest release is newer than the running app but its
 * `update.json.minFromVersionCode` is above the installed `versionCode`, the
 * manager asks [fetchEligibleRelease] for the highest directly reachable
 * intermediate release:
 *
 * ```
 * GET {apiBaseUrl}/repos/{owner}/{repo}/releases?per_page=30
 * ```
 *
 * That list is only requested for a gated latest release; an unrestricted
 * latest release keeps the original single-query HTTP sequence.
 *
 * A release's `update.json` asset (when present) supplies versionName /
 * versionCode / tag / apkAsset / sha256 / size / notes. When `update.json` is
 * missing, malformed or lacks a valid sha256, the release tag/name/body and
 * the `SHA256SUMS.txt` asset are used as a fallback. The APK is chosen by
 * `update.json.apkAsset`, then `*-release.apk`, never a debug-named APK.
 *
 * Timeouts: connect 8s, read/write 10s, whole call 12s. Metadata asset fetches
 * use the same client. The APK itself is downloaded by [HttpUpdateDownloader]
 * with its own client and longer read timeout.
 *
 * This class never throws for network/parse failures; callers receive a
 * [GitHubReleaseResult]. Coroutine cancellation is propagated.
 */
class GitHubUpdateClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    userAgentVersion: String = "0",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val userAgent: String = buildUserAgent(userAgentVersion)

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /**
     * Fetches the latest release. [etag] is sent as `If-None-Match`; a 304
     * returns [GitHubReleaseResult.UpToDate] with the (possibly refreshed)
     * ETag. Never throws except for coroutine cancellation.
     */
    suspend fun fetchLatest(config: UpdateConfig, etag: String? = null): GitHubReleaseResult {
        val request = try {
            Request.Builder()
                .url(config.releasesLatestUrl)
                .header("User-Agent", userAgent)
                .header("Accept", ACCEPT)
                .header("X-GitHub-Api-Version", API_VERSION)
                .apply {
                    if (!etag.isNullOrBlank()) header("If-None-Match", etag)
                }
                .get()
                .build()
        } catch (e: IllegalArgumentException) {
            return GitHubReleaseResult.NetworkError("更新配置无效，无法构造 GitHub 请求。", e)
        }

        val call = httpClient.newCall(request)
        return try {
            val response = call.await()
            val code = response.code
            val responseEtag = response.header("ETag")
            val retryAfter = response.header("Retry-After")
            val rateLimitReset = response.header("X-RateLimit-Reset")
            val rateLimitRemaining = response.header("X-RateLimit-Remaining")
            val bodyText = response.use { it.body?.string().orEmpty() }
            when {
                code == 304 -> GitHubReleaseResult.UpToDate(responseEtag ?: etag)
                code == 404 -> GitHubReleaseResult.NotFound("未找到可用发布。")
                code == 403 || code == 429 -> GitHubReleaseResult.RateLimited(
                    retryAfterMs = RateLimitHeaders.retryAfterMs(
                        retryAfter = retryAfter,
                        rateLimitResetEpochSeconds = rateLimitReset,
                        rateLimitRemaining = rateLimitRemaining,
                        nowMs = clock(),
                    ),
                )
                code in 200..299 -> parseRelease(bodyText, responseEtag)
                else -> GitHubReleaseResult.NetworkError("GitHub 服务返回错误（HTTP $code）。")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            GitHubReleaseResult.NetworkError("无法连接 GitHub，请检查网络或 VPN 设置。", e)
        } catch (e: Throwable) {
            GitHubReleaseResult.NetworkError("检查更新失败：${e.message ?: "未知错误"}", e)
        }
    }

    private suspend fun parseRelease(bodyText: String, etag: String?): GitHubReleaseResult {
        if (bodyText.isBlank()) {
            return GitHubReleaseResult.NetworkError("GitHub 返回了空响应。")
        }
        val dto = try {
            json.decodeFromString<GitHubReleaseDto>(bodyText)
        } catch (e: Throwable) {
            return GitHubReleaseResult.NetworkError("GitHub 返回了无法解析的数据。", e)
        }
        if (dto.draft || dto.prerelease) {
            return GitHubReleaseResult.NotFound("当前最新发布为预发布版本，已跳过。")
        }
        return when (val resolved = resolveRelease(dto)) {
            is ReleaseResolution.Resolved -> GitHubReleaseResult.Update(resolved.release, etag)
            is ReleaseResolution.Rejected -> GitHubReleaseResult.NotFound(resolved.message)
        }
    }

    /**
     * Finds the highest published release this client may jump to directly,
     * for use only when the latest release is newer than the running app but
     * gated by `minFromVersionCode`.
     *
     * Reads the release list (newest first) and resolves each published
     * candidate. Unlike [fetchLatest], a routing candidate must carry a
     * parseable `update.json` (so its gate is known), a usable APK asset and
     * a valid SHA-256 (from `update.json` or the `SHA256SUMS` fallback).
     * Draft/prerelease releases and candidates that cannot be fully resolved
     * are skipped, never treated as reachable. The returned
     * [GitHubReleaseResult.Update.etag] belongs to the list response and must
     * not be persisted as the `releases/latest` ETag; the manager keeps using
     * the latest release's ETag.
     *
     * Never throws except for coroutine cancellation.
     */
    suspend fun fetchEligibleRelease(
        config: UpdateConfig,
        currentVersionCode: Int,
        currentVersionName: String,
    ): GitHubReleaseResult {
        val request = try {
            Request.Builder()
                .url(config.releasesUrl)
                .header("User-Agent", userAgent)
                .header("Accept", ACCEPT)
                .header("X-GitHub-Api-Version", API_VERSION)
                .get()
                .build()
        } catch (e: IllegalArgumentException) {
            return GitHubReleaseResult.NetworkError("更新配置无效，无法构造 GitHub 请求。", e)
        }

        val call = httpClient.newCall(request)
        return try {
            val response = call.await()
            val code = response.code
            val responseEtag = response.header("ETag")
            val retryAfter = response.header("Retry-After")
            val rateLimitReset = response.header("X-RateLimit-Reset")
            val rateLimitRemaining = response.header("X-RateLimit-Remaining")
            val bodyText = response.use { it.body?.string().orEmpty() }
            when {
                code == 404 -> GitHubReleaseResult.NotFound(UPDATE_NO_ELIGIBLE_MESSAGE)
                code == 403 || code == 429 -> GitHubReleaseResult.RateLimited(
                    retryAfterMs = RateLimitHeaders.retryAfterMs(
                        retryAfter = retryAfter,
                        rateLimitResetEpochSeconds = rateLimitReset,
                        rateLimitRemaining = rateLimitRemaining,
                        nowMs = clock(),
                    ),
                )
                code in 200..299 -> selectEligibleFrom(
                    bodyText = bodyText,
                    currentVersionCode = currentVersionCode,
                    currentVersionName = currentVersionName,
                    etag = responseEtag,
                )
                else -> GitHubReleaseResult.NetworkError("GitHub 服务返回错误（HTTP $code）。")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            GitHubReleaseResult.NetworkError("无法连接 GitHub，请检查网络或 VPN 设置。", e)
        } catch (e: Throwable) {
            GitHubReleaseResult.NetworkError("检查更新失败：${e.message ?: "未知错误"}", e)
        }
    }

    /** Parses a release-list response and selects the highest eligible release. */
    private suspend fun selectEligibleFrom(
        bodyText: String,
        currentVersionCode: Int,
        currentVersionName: String,
        etag: String?,
    ): GitHubReleaseResult {
        if (bodyText.isBlank()) {
            return GitHubReleaseResult.NetworkError("GitHub 返回了空响应。")
        }
        val dtos = try {
            json.decodeFromString<List<GitHubReleaseDto>>(bodyText)
        } catch (e: Throwable) {
            return GitHubReleaseResult.NetworkError("GitHub 返回了无法解析的数据。", e)
        }
        val candidates = ArrayList<UpdateRelease>()
        for (dto in dtos) {
            if (dto.draft || dto.prerelease) continue
            val resolved = resolveRelease(
                dto = dto,
                requireManifest = true,
                requireChecksum = true,
            )
            if (resolved is ReleaseResolution.Resolved) {
                candidates += resolved.release
            }
        }
        val selected = UpdateRouting.selectEligibleRelease(
            candidates = candidates,
            currentVersionName = currentVersionName,
            currentVersionCode = currentVersionCode,
        ) ?: return GitHubReleaseResult.NotFound(UPDATE_NO_ELIGIBLE_MESSAGE)
        return GitHubReleaseResult.Update(selected, etag)
    }

    /**
     * Resolves a release DTO to an [UpdateRelease] using `update.json` and the
     * `SHA256SUMS` fallback exactly like the latest-release path. With
     * [requireManifest] a missing/malformed manifest is a rejection (used for
     * routing so an unknown gate is never treated as unrestricted); with
     * [requireChecksum] a release without a valid SHA-256 is rejected too.
     */
    private suspend fun resolveRelease(
        dto: GitHubReleaseDto,
        requireManifest: Boolean = false,
        requireChecksum: Boolean = false,
    ): ReleaseResolution {
        val tag = dto.tagName.trim()
        val assets = dto.assets.map {
            ReleaseAsset(
                name = it.name.trim(),
                size = it.size,
                downloadUrl = it.browserDownloadUrl.trim(),
            )
        }
        val manifestAsset = assets.firstOrNull {
            it.name.equals(UPDATE_MANIFEST_ASSET, ignoreCase = true) && it.downloadUrl.isNotBlank()
        }
        val sumsAsset = assets.firstOrNull {
            it.name.equals(SHA256SUMS_ASSET, ignoreCase = true) && it.downloadUrl.isNotBlank()
        } ?: assets.firstOrNull {
            it.name.equals("SHA256SUMS", ignoreCase = true) && it.downloadUrl.isNotBlank()
        }

        val manifest = manifestAsset
            ?.let { fetchAssetText(it.downloadUrl) }
            ?.let { UpdateJsonParser.parse(it) }
        if (requireManifest && manifest == null) {
            return ReleaseResolution.Rejected("发布缺少可用的 update.json。")
        }
        val preferredApk = manifest?.apkAsset?.trim()?.takeIf { it.isNotEmpty() }
        val apkAsset = selectApkAsset(assets, preferredApk)
            ?: return ReleaseResolution.Rejected("发布中未找到可安装的 APK 文件。")

        val manifestSha = manifest?.sha256?.let { Sha256.normalizeHex(it) }
        val sha256 = manifestSha ?: sumsAsset
            ?.let { fetchAssetText(it.downloadUrl) }
            ?.let { parseSha256Sums(it) }
            ?.let { lookupSha256(it, apkAsset.name) }
        if (requireChecksum && sha256 == null) {
            return ReleaseResolution.Rejected("发布缺少有效的 SHA-256 校验信息。")
        }

        val rawVersionName = manifest?.versionName?.trim()?.takeIf { it.isNotEmpty() }
            ?: tag.removePrefix("v").removePrefix("V")
        val versionName = VersionCompare.normalizeVersionName(rawVersionName)
        if (versionName.isEmpty()) {
            return ReleaseResolution.Rejected("发布版本信息无效。")
        }
        val versionCode = manifest?.versionCode?.takeIf { it > 0 } ?: 0
        val notes = manifest?.notes?.takeIf { it.isNotBlank() } ?: dto.body.orEmpty()
        val size = manifest?.size?.takeIf { it > 0L } ?: apkAsset.size
        val release = UpdateRelease(
            versionName = versionName,
            versionCode = versionCode,
            tag = manifest?.tag?.trim()?.takeIf { it.isNotEmpty() } ?: tag,
            apkAsset = apkAsset.name,
            sha256 = sha256,
            size = size,
            notes = notes,
            htmlUrl = dto.htmlUrl.orEmpty(),
            publishedAt = dto.publishedAt.orEmpty(),
            downloadUrl = apkAsset.downloadUrl,
            minFromVersionCode = manifest?.minFromVersionCode ?: 0,
        )
        return ReleaseResolution.Resolved(release)
    }

    /**
     * Fetches a small release asset (update.json / SHA256SUMS.txt). Any
     * failure returns null so the caller can fall back; cancellation still
     * propagates.
     */
    private suspend fun fetchAssetText(url: String): String? {
        if (url.isBlank()) return null
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/octet-stream, application/json;q=0.9, */*;q=0.8")
                .get()
                .build()
            val call = httpClient.newCall(request)
            call.await().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                body.readTextLimited(MAX_METADATA_BYTES)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }

    companion object {
        const val ACCEPT = "application/vnd.github+json"
        const val API_VERSION = "2022-11-28"
        const val UPDATE_MANIFEST_ASSET = "update.json"
        const val SHA256SUMS_ASSET = "SHA256SUMS.txt"
        const val MAX_METADATA_BYTES = 512 * 1024

        /** `EH-Acg/<versionName>` with the debug suffix and a leading `v` removed. */
        fun buildUserAgent(versionName: String): String {
            val normalized = VersionCompare.normalizeVersionName(versionName).ifBlank { "0" }
            return "EH-Acg/$normalized"
        }

        /**
         * Dedicated API client: no CookieJar, no shared EhHttp interceptor or
         * connection pool, short timeouts.
         */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}

/** Suspends for an OkHttp call, cancelling the call when the coroutine is cancelled. */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response)
            } else {
                runCatching { response.close() }
            }
        }
    })
}

/** Reads at most [maxBytes] of a small text asset; returns null when too large. */
private fun ResponseBody.readTextLimited(maxBytes: Int): String? {
    val declared = contentLength()
    if (declared > maxBytes) return null
    val out = ByteArrayOutputStream()
    byteStream().use { input ->
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
private data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
)

/** Outcome of resolving one release DTO (latest or routing candidate). */
private sealed interface ReleaseResolution {
    data class Resolved(val release: UpdateRelease) : ReleaseResolution

    data class Rejected(val message: String) : ReleaseResolution
}
