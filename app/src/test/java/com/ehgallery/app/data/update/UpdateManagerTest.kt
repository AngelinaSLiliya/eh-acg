package com.ehgallery.app.data.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket

class UpdateManagerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    // A realistic wall-clock base so `now - 23h` stays positive in throttle tests.
    private var now = 1_700_000_000_000L
    private val apkBytes = "fake-apk-bytes-for-update".toByteArray()
    private val apkSha = Sha256.hex(apkBytes)
    private val apkName = "EH-Acg-1.2.0-release.apk"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun serverConfig(apiBaseUrl: String = server.url("/").toString()) = UpdateConfig(
        owner = "AngelinaSLiliya",
        repo = "eh-acg",
        apiBaseUrl = apiBaseUrl,
    )

    /**
     * Enqueues a 200 release JSON, optionally followed by update.json and
     * SHA256SUMS.txt responses in the order the client requests them.
     */
    private fun enqueueRelease(
        versionName: String = "1.2.0",
        versionCode: Int = 13,
        tag: String = "v$versionName",
        apkAsset: String = apkName,
        sha: String = apkSha,
        notes: String = "Update notes",
        withManifest: Boolean = true,
        withSums: Boolean = false,
        etag: String = "\"etag-1\"",
    ) {
        val base = server.url("/downloads/").toString()
        val assets = buildList {
            if (withManifest) add("update.json")
            add(apkAsset)
            if (withSums) add("SHA256SUMS.txt")
        }
        val assetsJson = assets.joinToString(",") { name ->
            val size = if (name == apkAsset) apkBytes.size.toLong() else 256L
            """{"name":"$name","size":$size,"browser_download_url":"$base$name"}"""
        }
        val releaseBody = """{"tag_name":"$tag","name":"EH Acg $versionName","body":"$notes","draft":false,"prerelease":false,"html_url":"https://github.com/AngelinaSLiliya/eh-acg/releases/tag/$tag","published_at":"2026-12-29T12:00:00Z","assets":[$assetsJson]}"""
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("ETag", etag).setBody(releaseBody),
        )
        if (withManifest) {
            val manifest = """{"versionName":"$versionName","versionCode":$versionCode,"tag":"$tag","apkAsset":"$apkAsset","sha256":"$sha","size":${apkBytes.size},"notes":"$notes"}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(manifest))
        }
        if (withSums) {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody("$sha  $apkAsset\n"),
            )
        }
    }

    private fun manager(
        prefs: InMemoryUpdatePreferences = InMemoryUpdatePreferences(),
        isDebug: Boolean = false,
        downloader: UpdateDownloader = FakeDownloader(),
        installer: UpdateInstaller = FakeInstaller(),
        currentVersionName: String = "1.1.2",
        currentVersionCode: Int = 12,
        downloadDir: File = temp.newFolder(),
        config: UpdateConfig = serverConfig(),
    ): UpdateManager = UpdateManager(
        client = GitHubUpdateClient(userAgentVersion = currentVersionName, clock = { now }),
        prefs = prefs,
        scope = scope,
        downloadDir = downloadDir,
        installer = installer,
        config = config,
        currentVersionName = currentVersionName,
        currentVersionCode = currentVersionCode,
        isDebug = isDebug,
        clock = { now },
        downloader = downloader,
        ioDispatcher = Dispatchers.Unconfined,
    )

    private fun successDownloader(dir: File): FakeDownloader = FakeDownloader().apply {
        behavior = { release, onProgress ->
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, safeApkFileName(release.apkAsset))
            file.writeBytes(apkBytes)
            onProgress(apkBytes.size.toLong(), apkBytes.size.toLong())
            UpdateDownloadResult.Success(file, apkBytes.size.toLong(), apkSha)
        }
    }

    @Test
    fun debugBuildDisablesUpdater() = runBlocking {
        val prefs = InMemoryUpdatePreferences()
        val downloader = FakeDownloader()
        val manager = manager(prefs = prefs, isDebug = true, downloader = downloader)

        assertEquals(UpdateState.Disabled, manager.state.value)
        assertFalse(manager.enabled)
        assertEquals(UpdateCheckResult.Disabled, manager.checkForUpdates(manual = true))
        assertEquals(UpdateState.Disabled, manager.state.value)
        manager.startDownload()
        manager.installDownloaded()
        manager.onResumeAfterInstallPermission()

        assertEquals(UpdateState.Disabled, manager.state.value)
        assertEquals(0, server.requestCount)
        assertEquals(0, downloader.calls)
        assertEquals(0L, prefs.lastCheckMs)
    }

    @Test
    fun startupCheckFindsUpdateAndAutoDownloadIsOffByDefault() = runBlocking {
        val prefs = InMemoryUpdatePreferences()
        val downloader = FakeDownloader()
        val manager = manager(prefs = prefs, downloader = downloader)
        enqueueRelease()

        val result = manager.checkForUpdates(manual = false)

        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        val state = manager.state.value
        assertTrue(state is UpdateState.Available)
        val release = (state as UpdateState.Available).release
        assertEquals("1.2.0", release.versionName)
        assertEquals(13, release.versionCode)
        assertEquals("v1.2.0", release.tag)
        assertEquals(apkName, release.apkAsset)
        assertEquals(apkSha, release.sha256)
        assertEquals(apkBytes.size.toLong(), release.size)
        assertEquals("Update notes", release.notes)
        assertEquals(now, prefs.lastCheckMs)
        assertEquals("\"etag-1\"", prefs.etag)
        assertNotNull(prefs.cachedReleaseJson)
        assertEquals("1.2.0", prefs.lastNotifiedVersion)
        assertFalse(prefs.autoDownload)
        assertEquals(0, downloader.calls)
        assertEquals(2, server.requestCount)

        manager.dismiss()
        assertEquals(UpdateState.Idle, manager.state.value)
    }

    @Test
    fun startupCheckIsThrottledFor24Hours() = runBlocking {
        val prefs = InMemoryUpdatePreferences(lastCheckMs = now - 23L * 60L * 60L * 1000L)
        val manager = manager(prefs = prefs)

        assertEquals(UpdateCheckResult.Throttled, manager.checkForUpdates(manual = false))
        assertEquals(0, server.requestCount)
        assertEquals(UpdateState.Idle, manager.state.value)

        now = prefs.lastCheckMs + UpdateManager.STARTUP_CHECK_INTERVAL_MS
        enqueueRelease()
        val second = manager.checkForUpdates(manual = false)
        assertTrue(second is UpdateCheckResult.UpdateAvailable)
    }

    @Test
    fun manualCheckIsThrottledForTenSecondsButBypasses24HourWindow() = runBlocking {
        val prefs = InMemoryUpdatePreferences(lastCheckMs = now - 60L * 60L * 1000L)
        val manager = manager(prefs = prefs)
        enqueueRelease()

        val first = manager.checkForUpdates(manual = true)
        assertTrue(first is UpdateCheckResult.UpdateAvailable)
        manager.dismiss()

        assertEquals(UpdateCheckResult.Throttled, manager.checkForUpdates(manual = true))
        assertEquals(2, server.requestCount)

        now += UpdateManager.MANUAL_CHECK_INTERVAL_MS
        enqueueRelease()
        val third = manager.checkForUpdates(manual = true)
        assertTrue(third is UpdateCheckResult.UpdateAvailable)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun etag304ReEvaluatesCachedReleaseAfterStartupThrottle() = runBlocking {
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs)
        enqueueRelease()
        assertTrue(manager.checkForUpdates(manual = false) is UpdateCheckResult.UpdateAvailable)
        manager.dismiss()

        now += UpdateManager.STARTUP_CHECK_INTERVAL_MS + 1L
        server.enqueue(MockResponse().setResponseCode(304).setHeader("ETag", "\"etag-1\""))
        val result = manager.checkForUpdates(manual = false)

        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        assertTrue(manager.state.value is UpdateState.Available)
        assertEquals(3, server.requestCount)
        server.takeRequest()
        server.takeRequest()
        val conditional = server.takeRequest()
        assertEquals("\"etag-1\"", conditional.getHeader("If-None-Match"))
    }

    @Test
    fun etag304WithoutCachedReleaseIsUpToDate() = runBlocking {
        val prefs = InMemoryUpdatePreferences(
            etag = "\"etag-1\"",
            lastCheckMs = now - UpdateManager.STARTUP_CHECK_INTERVAL_MS - 1L,
        )
        val manager = manager(prefs = prefs)
        server.enqueue(MockResponse().setResponseCode(304))

        val result = manager.checkForUpdates(manual = false)

        assertEquals(UpdateCheckResult.UpToDate, result)
        val state = manager.state.value
        assertTrue(state is UpdateState.UpToDate)
        assertEquals(now, (state as UpdateState.UpToDate).checkedAtMs)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun releaseNotNewerThanCurrentIsUpToDate() = runBlocking {
        val manager = manager(currentVersionName = "1.2.0", currentVersionCode = 13)
        enqueueRelease(versionName = "1.2.0", versionCode = 13)

        val result = manager.checkForUpdates(manual = false)

        assertEquals(UpdateCheckResult.UpToDate, result)
        val state = manager.state.value
        assertTrue(state is UpdateState.UpToDate)
        assertEquals(now, (state as UpdateState.UpToDate).checkedAtMs)
        assertFalse((state as UpdateState.UpToDate).manual)
    }

    @Test
    fun skippedVersionIsNotOfferedOrAutoDownloadedButNewerVersionIs() = runBlocking {
        val dir = temp.newFolder("skipped")
        val downloader = successDownloader(dir)
        val prefs = InMemoryUpdatePreferences(skippedVersion = "1.2.0", autoDownload = true)
        val manager = manager(prefs = prefs, downloader = downloader, downloadDir = dir)
        enqueueRelease()

        assertEquals(UpdateCheckResult.Skipped, manager.checkForUpdates(manual = false))
        assertTrue(manager.state.value is UpdateState.Skipped)
        assertEquals(0, downloader.calls)
        assertEquals(2, server.requestCount)

        now += UpdateManager.STARTUP_CHECK_INTERVAL_MS + 1L
        enqueueRelease(
            versionName = "1.2.1",
            versionCode = 14,
            apkAsset = "EH-Acg-1.2.1-release.apk",
        )
        val next = manager.checkForUpdates(manual = false)
        assertTrue(next is UpdateCheckResult.UpdateAvailable)
        assertEquals(1, downloader.calls)
        val state = manager.state.value
        assertTrue(state is UpdateState.ReadyToInstall)
        assertEquals("1.2.1", (state as UpdateState.ReadyToInstall).release.versionName)
    }

    @Test
    fun skipVersionPersistsAndCanBeCleared() = runBlocking {
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs)
        enqueueRelease()
        manager.checkForUpdates(manual = false)

        manager.skipVersion("v1.2.0")

        assertEquals("1.2.0", prefs.skippedVersion)
        assertTrue(manager.state.value is UpdateState.Skipped)

        now += UpdateManager.STARTUP_CHECK_INTERVAL_MS + 1L
        enqueueRelease()
        assertEquals(UpdateCheckResult.Skipped, manager.checkForUpdates(manual = false))

        manager.clearSkippedVersion()
        assertNull(prefs.skippedVersion)
        assertEquals(UpdateState.Idle, manager.state.value)
        now += UpdateManager.STARTUP_CHECK_INTERVAL_MS + 1L
        enqueueRelease()
        val again = manager.checkForUpdates(manual = false)
        assertTrue(again is UpdateCheckResult.UpdateAvailable)
    }

    @Test
    fun autoDownloadEnabledStartsDownloadImmediately() = runBlocking {
        val dir = temp.newFolder("auto")
        val downloader = successDownloader(dir)
        val prefs = InMemoryUpdatePreferences(autoDownload = true)
        val manager = manager(prefs = prefs, downloader = downloader, downloadDir = dir)
        enqueueRelease()

        val result = manager.checkForUpdates(manual = false)

        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        assertEquals(1, downloader.calls)
        val state = manager.state.value
        assertTrue(state is UpdateState.ReadyToInstall)
        val ready = state as UpdateState.ReadyToInstall
        assertTrue(File(ready.apkPath).isFile)
        assertEquals(apkBytes.size.toLong(), File(ready.apkPath).length())
    }

    @Test
    fun enablingAutoDownloadWhileUpdateAvailableStartsDownload() = runBlocking {
        val dir = temp.newFolder("auto-toggle")
        val downloader = successDownloader(dir)
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs, downloader = downloader, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        assertEquals(0, downloader.calls)

        manager.setAutoDownload(true)

        assertTrue(manager.autoDownload)
        assertEquals(1, downloader.calls)
        assertTrue(manager.state.value is UpdateState.ReadyToInstall)
    }

    @Test
    fun downloadFailureSurfacesErrorWithRelease() = runBlocking {
        val downloader = FakeDownloader().apply {
            behavior = { _, _ ->
                UpdateDownloadResult.Failure(UpdateErrorKind.CHECKSUM_MISMATCH, "checksum bad")
            }
        }
        val manager = manager(downloader = downloader)
        enqueueRelease()
        manager.checkForUpdates(manual = false)

        manager.startDownload()

        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        val error = state as UpdateState.Error
        assertEquals(UpdateErrorKind.CHECKSUM_MISMATCH, error.kind)
        assertEquals("checksum bad", error.message)
        assertEquals("1.2.0", error.release?.versionName)
        assertFalse(error.manual)
    }

    @Test
    fun releaseWithoutChecksumIsRefusedBeforeDownload() = runBlocking {
        val downloader = FakeDownloader()
        val manager = manager(downloader = downloader)
        enqueueRelease(withManifest = false, withSums = false)

        val result = manager.checkForUpdates(manual = false)

        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        val available = manager.state.value as UpdateState.Available
        assertNull(available.release.sha256)
        assertEquals(0, available.release.versionCode)

        manager.startDownload()

        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        assertEquals(UpdateErrorKind.CHECKSUM_MISSING, (state as UpdateState.Error).kind)
        assertEquals(0, downloader.calls)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun cancelDownloadReturnsToAvailableAndCancelsJob() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val downloader = FakeDownloader().apply {
            behavior = { _, onProgress ->
                onProgress(5L, 10L)
                gate.await()
                UpdateDownloadResult.Failure(UpdateErrorKind.DOWNLOAD_FAILED, "should not finish")
            }
        }
        val manager = manager(downloader = downloader)
        enqueueRelease()
        manager.checkForUpdates(manual = false)

        manager.startDownload()

        val downloading = manager.state.value
        assertTrue(downloading is UpdateState.Downloading)
        val progressState = downloading as UpdateState.Downloading
        assertEquals(5L, progressState.bytesRead)
        assertEquals(10L, progressState.totalBytes)
        assertEquals(0.5f, progressState.progress ?: -1f, 0.0001f)

        manager.cancelDownload()
        assertTrue(manager.state.value is UpdateState.Available)
        gate.complete(Unit)
        val state = manager.state.value
        assertTrue(state is UpdateState.Available)
        assertEquals("1.2.0", (state as UpdateState.Available).release.versionName)
    }

    @Test
    fun checkDuringActiveDownloadReturnsBusyWithoutNetworkRequest() = runBlocking {
        val dir = temp.newFolder("busy")
        val gate = CompletableDeferred<Unit>()
        val downloader = FakeDownloader().apply {
            behavior = { release, onProgress ->
                onProgress(1L, apkBytes.size.toLong())
                gate.await()
                val file = File(dir, safeApkFileName(release.apkAsset))
                file.writeBytes(apkBytes)
                UpdateDownloadResult.Success(file, apkBytes.size.toLong(), apkSha)
            }
        }
        val manager = manager(downloader = downloader, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        assertTrue(manager.state.value is UpdateState.Downloading)

        val busy = manager.checkForUpdates(manual = true)

        assertEquals(UpdateCheckResult.Busy, busy)
        assertEquals(2, server.requestCount)
        gate.complete(Unit)
        assertTrue(manager.state.value is UpdateState.ReadyToInstall)
    }

    @Test
    fun installRequestsPermissionThenLaunchesSystemInstallerAndResetsOnResume() = runBlocking {
        val dir = temp.newFolder("install")
        val downloader = successDownloader(dir)
        val installer = FakeInstaller().apply { canInstall = false }
        val manager = manager(downloader = downloader, installer = installer, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        val ready = manager.state.value as UpdateState.ReadyToInstall
        val apk = File(ready.apkPath)
        assertTrue(apk.isFile)

        manager.installDownloaded()

        assertTrue(manager.state.value is UpdateState.NeedsInstallPermission)
        assertEquals(1, installer.settingsOpened)
        assertEquals(0, installer.launchCalls)
        assertEquals(listOf(apk), installer.verifiedFiles)

        // Still denied: stays waiting, does not launch the installer.
        manager.onResumeAfterInstallPermission()
        assertTrue(manager.state.value is UpdateState.NeedsInstallPermission)
        assertEquals(0, installer.launchCalls)

        // Permission granted: verify again and launch the system installer.
        installer.canInstall = true
        manager.onResumeAfterInstallPermission()
        assertTrue(manager.state.value is UpdateState.Installing)
        assertEquals(1, installer.launchCalls)
        assertEquals(2, installer.verifiedFiles.size)

        // Returning from the system installer without installing resets to ready.
        manager.onResumeAfterInstallPermission()
        assertTrue(manager.state.value is UpdateState.ReadyToInstall)
        assertTrue(apk.isFile)
        manager.installDownloaded()
        assertTrue(manager.state.value is UpdateState.Installing)
        assertEquals(2, installer.launchCalls)
    }

    @Test
    fun installRejectsSignatureMismatchAndDeletesPackage() = runBlocking {
        val dir = temp.newFolder("bad-signature")
        val downloader = successDownloader(dir)
        val installer = FakeInstaller().apply {
            verification = ApkVerification.Invalid(
                "安装包签名与当前应用不一致，已拒绝安装。",
                ApkRejectReason.SIGNATURE_MISMATCH,
            )
        }
        val manager = manager(downloader = downloader, installer = installer, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        val ready = manager.state.value as UpdateState.ReadyToInstall
        val apk = File(ready.apkPath)
        assertTrue(apk.isFile)

        manager.installDownloaded()

        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        val error = state as UpdateState.Error
        assertEquals(UpdateErrorKind.VERIFICATION_FAILED, error.kind)
        assertTrue(error.message.contains("签名"))
        assertEquals(0, installer.launchCalls)
        assertFalse(apk.exists())

        // Nothing downloaded anymore: a retry is a no-op and the error remains.
        manager.installDownloaded()
        assertTrue(manager.state.value is UpdateState.Error)
    }

    @Test
    fun installRejectsTamperedPackageBeforePackageManagerCheck() = runBlocking {
        val dir = temp.newFolder("tamper")
        val downloader = successDownloader(dir)
        val installer = FakeInstaller()
        val manager = manager(downloader = downloader, installer = installer, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        val ready = manager.state.value as UpdateState.ReadyToInstall
        val apk = File(ready.apkPath)
        apk.writeBytes("tampered".toByteArray())

        manager.installDownloaded()

        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        assertEquals(UpdateErrorKind.CHECKSUM_MISMATCH, (state as UpdateState.Error).kind)
        assertTrue(installer.verifiedFiles.isEmpty())
        assertFalse(apk.exists())
    }

    @Test
    fun installLaunchFailureKeepsPackageAndCanBeRetried() = runBlocking {
        val dir = temp.newFolder("launch-fail")
        val downloader = successDownloader(dir)
        val installer = FakeInstaller().apply {
            launchResult = InstallLaunchResult.Failed("未找到系统安装器，无法安装更新。")
        }
        val manager = manager(downloader = downloader, installer = installer, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        val ready = manager.state.value as UpdateState.ReadyToInstall
        val apk = File(ready.apkPath)

        manager.installDownloaded()

        val failed = manager.state.value
        assertTrue(failed is UpdateState.Error)
        assertEquals(UpdateErrorKind.INSTALL_FAILED, (failed as UpdateState.Error).kind)
        assertTrue(apk.isFile)

        installer.launchResult = InstallLaunchResult.Started
        manager.installDownloaded()
        assertTrue(manager.state.value is UpdateState.Installing)
        assertEquals(2, installer.launchCalls)
    }

    @Test
    fun dismissAfterInstallLaunchFailureReturnsToReadyToInstall() = runBlocking {
        val dir = temp.newFolder("dismiss-error")
        val downloader = successDownloader(dir)
        val installer = FakeInstaller().apply {
            launchResult = InstallLaunchResult.Failed("未找到系统安装器")
        }
        val manager = manager(downloader = downloader, installer = installer, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        manager.installDownloaded()
        assertTrue(manager.state.value is UpdateState.Error)

        manager.dismiss()

        assertTrue(manager.state.value is UpdateState.ReadyToInstall)
    }

    @Test
    fun startupRateLimitIsSilentAndManualShowsRateLimited() = runBlocking {
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs)
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setHeader("Retry-After", "60")
                .setHeader("X-RateLimit-Remaining", "0"),
        )

        val startup = manager.checkForUpdates(manual = false)

        assertTrue(startup is UpdateCheckResult.Failed)
        val startupFailure = startup as UpdateCheckResult.Failed
        assertTrue(startupFailure.silent)
        assertEquals(UpdateErrorKind.RATE_LIMITED, startupFailure.kind)
        assertEquals(UpdateState.Idle, manager.state.value)
        assertEquals(now + 60_000L, prefs.rateLimitedUntilMs)
        assertEquals(1, server.requestCount)

        // Manual check during backoff: visible error, no network request.
        val manual = manager.checkForUpdates(manual = true)
        assertTrue(manual is UpdateCheckResult.Failed)
        val manualFailure = manual as UpdateCheckResult.Failed
        assertFalse(manualFailure.silent)
        assertEquals(UpdateErrorKind.RATE_LIMITED, manualFailure.kind)
        assertEquals(60_000L, manualFailure.retryAfterMs ?: -1L)
        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        assertEquals(UpdateErrorKind.RATE_LIMITED, (state as UpdateState.Error).kind)
        assertEquals(1, server.requestCount)

        // After the backoff (and the manual throttle window) requests resume.
        now += 61_000L
        enqueueRelease()
        val later = manager.checkForUpdates(manual = true)
        assertTrue(later is UpdateCheckResult.UpdateAvailable)
    }

    @Test
    fun manualRateLimit429ShowsErrorWithRetryAfter() = runBlocking {
        val manager = manager()
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "120"))

        val result = manager.checkForUpdates(manual = true)

        assertTrue(result is UpdateCheckResult.Failed)
        val failure = result as UpdateCheckResult.Failed
        assertFalse(failure.silent)
        assertEquals(UpdateErrorKind.RATE_LIMITED, failure.kind)
        assertEquals(120_000L, failure.retryAfterMs ?: -1L)
        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        val error = state as UpdateState.Error
        assertTrue(error.manual)
        assertEquals(120_000L, error.retryAfterMs ?: -1L)
    }

    @Test
    fun notFoundIsSilentOnStartupAndVisibleOnManualCheck() = runBlocking {
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs)
        server.enqueue(MockResponse().setResponseCode(404))

        val startup = manager.checkForUpdates(manual = false)

        assertTrue(startup is UpdateCheckResult.Failed)
        assertTrue((startup as UpdateCheckResult.Failed).silent)
        assertEquals(UpdateErrorKind.NOT_FOUND, startup.kind)
        assertEquals(UpdateState.Idle, manager.state.value)

        now += 11_000L
        server.enqueue(MockResponse().setResponseCode(404))
        val manual = manager.checkForUpdates(manual = true)

        assertTrue(manual is UpdateCheckResult.Failed)
        assertFalse((manual as UpdateCheckResult.Failed).silent)
        assertEquals(UpdateErrorKind.NOT_FOUND, manual.kind)
        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        assertEquals(UpdateErrorKind.NOT_FOUND, (state as UpdateState.Error).kind)
        assertEquals("未找到可用发布。", (state as UpdateState.Error).message)
    }

    @Test
    fun networkFailureIsSilentOnStartupAndVisibleOnManualCheck() = runBlocking {
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs)
        server.enqueue(MockResponse().setResponseCode(500))

        val startup = manager.checkForUpdates(manual = false)

        assertTrue(startup is UpdateCheckResult.Failed)
        assertTrue((startup as UpdateCheckResult.Failed).silent)
        assertEquals(UpdateErrorKind.NETWORK, startup.kind)
        assertEquals(UpdateState.Idle, manager.state.value)

        now += 11_000L
        server.enqueue(MockResponse().setResponseCode(500))
        val manual = manager.checkForUpdates(manual = true)

        assertTrue(manual is UpdateCheckResult.Failed)
        assertFalse((manual as UpdateCheckResult.Failed).silent)
        assertEquals(UpdateErrorKind.NETWORK, manual.kind)
        val state = manager.state.value
        assertTrue(state is UpdateState.Error)
        assertEquals(UpdateErrorKind.NETWORK, (state as UpdateState.Error).kind)
        assertTrue((state as UpdateState.Error).message.contains("500"))
    }

    @Test
    fun connectionFailureDuringStartupDoesNotThrowOrShowError() = runBlocking {
        val unusedPort = ServerSocket(0).use { it.localPort }
        val cfg = UpdateConfig(
            owner = "AngelinaSLiliya",
            repo = "eh-acg",
            apiBaseUrl = "http://127.0.0.1:$unusedPort",
        )
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs, config = cfg)

        val result = manager.checkForUpdates(manual = false)

        assertTrue(result is UpdateCheckResult.Failed)
        val failure = result as UpdateCheckResult.Failed
        assertTrue(failure.silent)
        assertEquals(UpdateErrorKind.NETWORK, failure.kind)
        assertEquals(UpdateState.Idle, manager.state.value)
        assertEquals(now, prefs.lastCheckMs)
    }

    @Test
    fun skippingVersionDuringDownloadCancelsAndRemovesPackage() = runBlocking {
        val dir = temp.newFolder("skip-download")
        val gate = CompletableDeferred<Unit>()
        val downloader = FakeDownloader().apply {
            behavior = { release, onProgress ->
                onProgress(1L, apkBytes.size.toLong())
                gate.await()
                val file = File(dir, safeApkFileName(release.apkAsset))
                file.writeBytes(apkBytes)
                UpdateDownloadResult.Success(file, apkBytes.size.toLong(), apkSha)
            }
        }
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs, downloader = downloader, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        assertTrue(manager.state.value is UpdateState.Downloading)

        manager.skipVersion("v1.2.0")

        assertEquals("1.2.0", prefs.skippedVersion)
        assertTrue(manager.state.value is UpdateState.Skipped)
        gate.complete(Unit)
        assertTrue(manager.state.value is UpdateState.Skipped)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun skipVersionIsIgnoredWhileSystemInstallerIsOpen() = runBlocking {
        val dir = temp.newFolder("skip-installing")
        val downloader = successDownloader(dir)
        val installer = FakeInstaller()
        val prefs = InMemoryUpdatePreferences()
        val manager = manager(prefs = prefs, downloader = downloader, installer = installer, downloadDir = dir)
        enqueueRelease()
        manager.checkForUpdates(manual = false)
        manager.startDownload()
        val ready = manager.state.value as UpdateState.ReadyToInstall
        val apk = File(ready.apkPath)
        manager.installDownloaded()
        assertTrue(manager.state.value is UpdateState.Installing)

        manager.skipVersion("1.2.0")

        assertNull(prefs.skippedVersion)
        assertTrue(manager.state.value is UpdateState.Installing)
        assertTrue(apk.isFile)
    }

    private class FakeDownloader : UpdateDownloader {
        var calls = 0
        var lastRelease: UpdateRelease? = null
        var behavior: suspend (UpdateRelease, (Long, Long) -> Unit) -> UpdateDownloadResult =
            { _, _ ->
                UpdateDownloadResult.Failure(UpdateErrorKind.DOWNLOAD_FAILED, "not configured")
            }

        override suspend fun download(
            release: UpdateRelease,
            onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
        ): UpdateDownloadResult {
            calls++
            lastRelease = release
            return behavior(release, onProgress)
        }
    }

    private class FakeInstaller : UpdateInstaller {
        var canInstall: Boolean = true
        var verification: ApkVerification = ApkVerification.Valid
        var launchResult: InstallLaunchResult = InstallLaunchResult.Started
        var settingsOpened = 0
        var launchCalls = 0
        val verifiedFiles = mutableListOf<File>()

        override fun verifyApk(apkFile: File): ApkVerification {
            verifiedFiles += apkFile
            return verification
        }

        override fun canRequestPackageInstalls(): Boolean = canInstall

        override fun openUnknownSourcesSettings(): Boolean {
            settingsOpened++
            return true
        }

        override fun launchInstaller(apkFile: File): InstallLaunchResult {
            launchCalls++
            return launchResult
        }
    }
}
