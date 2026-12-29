package com.ehgallery.app.data.update

import com.ehgallery.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Result of one APK download attempt.
 *
 * - [Success]: file is fully written, size-checked and SHA-256-verified.
 * - [Failure]: nothing usable is left in the download directory. [Failure.kind]
 *   distinguishes a missing checksum, checksum mismatch, size mismatch and
 *   transport/disk errors so the UI can present the right message.
 * - [Cancelled]: reserved for downloaders that report cancellation as a value;
 *   [HttpUpdateDownloader] cancels via coroutine cancellation instead.
 */
sealed interface UpdateDownloadResult {
    data class Success(
        val file: File,
        val bytes: Long,
        val sha256: String,
    ) : UpdateDownloadResult

    data class Failure(
        val kind: UpdateErrorKind,
        val message: String,
        val cause: Throwable? = null,
    ) : UpdateDownloadResult

    data object Cancelled : UpdateDownloadResult
}

/**
 * APK downloader abstraction. [HttpUpdateDownloader] is the production
 * implementation; tests may substitute a fake to drive [UpdateManager]
 * deterministically.
 */
interface UpdateDownloader {
    /**
     * Downloads and verifies [release]'s APK. [onProgress] receives
     * (bytesRead, totalBytes); totalBytes is 0 when unknown. Throws
     * `CancellationException` when the calling coroutine is cancelled.
     */
    suspend fun download(
        release: UpdateRelease,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): UpdateDownloadResult

    /** Removes stale packages/partial files; [keep] is preserved. */
    fun cleanupOldDownloads(keep: File? = null) {}
}

/**
 * Streaming APK downloader.
 *
 * - Uses its own [OkHttpClient]: no CookieJar, no EhHttp interceptor, no
 *   Authorization/Referer, follows GitHub's asset redirects. Read timeout is
 *   longer than the metadata client's because APKs are large.
 * - Refuses to start when the release has no valid SHA-256 (a checksum file is
 *   mandatory; unsigned/unverified updates are never installed).
 * - Writes to `<name>.part` in the download directory while streaming and
 *   renames to `<name>` only after the byte count and SHA-256 match. On any
 *   failure/cancellation the `.part` file is deleted.
 * - Verifies both the expected size (when known) and the SHA-256 digest.
 * - After success removes older `.apk`/`.part` files in the download
 *   directory, keeping only the new package.
 *
 * The target filename is derived from `release.apkAsset` via
 * [safeApkFileName]; the directory is `cacheDir/updates` in production and
 * matches `res/xml/update_paths.xml` for FileProvider sharing.
 */
class HttpUpdateDownloader(
    private val okHttpClient: OkHttpClient = defaultDownloadClient(),
    private val downloadDir: File,
    userAgentVersion: String = BuildConfig.VERSION_NAME,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : UpdateDownloader {
    private val userAgent: String = GitHubUpdateClient.buildUserAgent(userAgentVersion)

    override suspend fun download(
        release: UpdateRelease,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
    ): UpdateDownloadResult {
        val expectedSha = release.sha256?.let { Sha256.normalizeHex(it) }
            ?: return UpdateDownloadResult.Failure(
                UpdateErrorKind.CHECKSUM_MISSING,
                "发布缺少有效的 SHA-256 校验信息，已拒绝下载。",
            )
        if (release.downloadUrl.isBlank()) {
            return UpdateDownloadResult.Failure(
                UpdateErrorKind.DOWNLOAD_FAILED,
                "更新下载地址为空，无法下载。",
            )
        }
        return withContext(ioDispatcher) {
            val dir = downloadDir
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
                return@withContext UpdateDownloadResult.Failure(
                    UpdateErrorKind.FILE_ERROR,
                    "无法创建更新下载目录。",
                )
            }
            val target = File(dir, safeApkFileName(release.apkAsset))
            val part = File(dir, target.name + PART_SUFFIX)
            cleanupStaleParts(dir, keep = part)
            runCatching { if (part.exists()) part.delete() }

            val request = try {
                Request.Builder()
                    .url(release.downloadUrl)
                    .header("User-Agent", userAgent)
                    .header("Accept", "application/octet-stream, */*;q=0.8")
                    .get()
                    .build()
            } catch (e: IllegalArgumentException) {
                return@withContext UpdateDownloadResult.Failure(
                    UpdateErrorKind.DOWNLOAD_FAILED,
                    "更新下载地址无效，无法下载。",
                    e,
                )
            }
            val call = okHttpClient.newCall(request)
            val job = currentCoroutineContext()[Job]
            // Cancel the blocking OkHttp call as soon as the coroutine is cancelled.
            val cancellationHandle = job?.invokeOnCompletion { cause ->
                if (cause != null) runCatching { call.cancel() }
            }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext UpdateDownloadResult.Failure(
                            UpdateErrorKind.DOWNLOAD_FAILED,
                            "下载更新失败（HTTP ${response.code}）。",
                        )
                    }
                    val body = response.body
                        ?: return@withContext UpdateDownloadResult.Failure(
                            UpdateErrorKind.DOWNLOAD_FAILED,
                            "下载更新失败：响应内容为空。",
                        )
                    val contentLength = body.contentLength()
                    val totalBytes = when {
                        contentLength > 0L -> contentLength
                        release.size > 0L -> release.size
                        else -> 0L
                    }
                    onProgress(0L, totalBytes)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var bytesRead = 0L
                    var lastReported = 0L
                    FileOutputStream(part).use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                bytesRead += read
                                if (bytesRead - lastReported >= PROGRESS_STEP_BYTES ||
                                    (totalBytes > 0L && bytesRead >= totalBytes)
                                ) {
                                    lastReported = bytesRead
                                    onProgress(bytesRead, totalBytes)
                                }
                            }
                        }
                        output.flush()
                    }
                    if (bytesRead - lastReported > 0L) onProgress(bytesRead, totalBytes)

                    if (release.size > 0L && bytesRead != release.size) {
                        runCatching { part.delete() }
                        return@withContext UpdateDownloadResult.Failure(
                            UpdateErrorKind.SIZE_MISMATCH,
                            "更新包大小校验失败（期望 ${release.size} 字节，实际 $bytesRead 字节），已删除下载文件。",
                        )
                    }
                    val actualSha = Sha256.bytesToHex(digest.digest())
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        runCatching { part.delete() }
                        return@withContext UpdateDownloadResult.Failure(
                            UpdateErrorKind.CHECKSUM_MISMATCH,
                            "更新包 SHA-256 校验失败，已删除下载文件，请重新下载。",
                        )
                    }
                    if (target.exists()) runCatching { target.delete() }
                    val moved = runCatching { part.renameTo(target) }.getOrDefault(false)
                    if (!moved) {
                        runCatching { part.copyTo(target, overwrite = true) }
                        runCatching { part.delete() }
                    }
                    if (!target.isFile) {
                        runCatching { part.delete() }
                        return@withContext UpdateDownloadResult.Failure(
                            UpdateErrorKind.FILE_ERROR,
                            "无法保存更新包，请检查存储空间后重试。",
                        )
                    }
                    cleanupOldPackages(dir, keep = target)
                    UpdateDownloadResult.Success(
                        file = target,
                        bytes = bytesRead,
                        sha256 = actualSha,
                    )
                }
            } catch (e: CancellationException) {
                runCatching { part.delete() }
                throw e
            } catch (e: IOException) {
                runCatching { part.delete() }
                if (call.isCanceled() || !currentCoroutineContext().isActive) {
                    throw CancellationException("更新下载已取消")
                }
                UpdateDownloadResult.Failure(
                    UpdateErrorKind.DOWNLOAD_FAILED,
                    "下载更新失败：${e.message ?: "网络错误"}",
                    e,
                )
            } catch (e: Throwable) {
                runCatching { part.delete() }
                UpdateDownloadResult.Failure(
                    UpdateErrorKind.DOWNLOAD_FAILED,
                    "下载更新失败：${e.message ?: "未知错误"}",
                    e,
                )
            } finally {
                cancellationHandle?.dispose()
            }
        }
    }

    /**
     * Deletes `.apk` and `.part` files in the download directory except
     * [keep]. Safe to call on startup/after installs.
     */
    override fun cleanupOldDownloads(keep: File?) {
        cleanupOldPackages(downloadDir, keep)
    }

    private fun cleanupStaleParts(dir: File, keep: File) {
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (!file.isFile) continue
            if (file.absolutePath == keep.absolutePath) continue
            if (file.name.endsWith(PART_SUFFIX, ignoreCase = true)) {
                runCatching { file.delete() }
            }
        }
    }

    private fun cleanupOldPackages(dir: File, keep: File?) {
        val files = dir.listFiles() ?: return
        val keepPath = keep?.absolutePath
        for (file in files) {
            if (!file.isFile) continue
            if (file.absolutePath == keepPath) continue
            val name = file.name
            if (name.endsWith(".apk", ignoreCase = true) ||
                name.endsWith(PART_SUFFIX, ignoreCase = true)
            ) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        const val PART_SUFFIX = ".part"
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 64L * 1024L

        /**
         * Dedicated download client: no CookieJar, no shared EhHttp state,
         * long read timeout for large APKs and no overall call timeout.
         */
        fun defaultDownloadClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
