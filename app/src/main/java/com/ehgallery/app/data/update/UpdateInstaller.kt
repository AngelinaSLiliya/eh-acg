package com.ehgallery.app.data.update

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ehgallery.app.BuildConfig
import java.io.File

/** Outcome of verifying a downloaded APK before handing it to the system installer. */
sealed interface ApkVerification {
    data object Valid : ApkVerification

    data class Invalid(
        val reason: String,
        val code: ApkRejectReason,
    ) : ApkVerification
}

/** Why a downloaded APK was rejected. */
enum class ApkRejectReason {
    FILE_MISSING,
    UNREADABLE,
    PACKAGE_MISMATCH,
    VERSION_NOT_NEWER,
    SIGNATURE_MISMATCH,
    SIGNATURE_UNAVAILABLE,
}

/** Result of launching the system package installer. */
sealed interface InstallLaunchResult {
    /** The system installer activity was started; the user still must confirm. */
    data object Started : InstallLaunchResult

    data class Failed(val message: String) : InstallLaunchResult
}

/**
 * Install-side operations used by [UpdateManager]. Abstracted as an interface
 * so the manager's state machine can be unit-tested on the JVM without
 * Android; production uses [AndroidUpdateInstaller].
 */
interface UpdateInstaller {
    /**
     * Verifies [apkFile] against the running app: package name must match,
     * versionCode must be strictly greater, and the signing certificate
     * SHA-256 set must equal the installed app's. Blocking (PackageManager);
     * the manager calls it on an I/O dispatcher.
     */
    fun verifyApk(apkFile: File): ApkVerification

    /** True when this app may request installation of unknown packages. */
    fun canRequestPackageInstalls(): Boolean

    /**
     * Opens the system "install unknown apps" screen for this app. Returns
     * false when no such settings activity could be launched.
     */
    fun openUnknownSourcesSettings(): Boolean

    /**
     * Launches the system package installer for [apkFile] via a FileProvider
     * URI. Never installs silently; the user confirms in the system UI.
     */
    fun launchInstaller(apkFile: File): InstallLaunchResult
}

/**
 * Android implementation of [UpdateInstaller].
 *
 * Security checks performed in [verifyApk]:
 * 1. the APK exists and `PackageManager.getPackageArchiveInfo` can parse it;
 * 2. archive packageName == `context.packageName` (release: `com.ehgallery.app`);
 * 3. archive versionCode > the running app's versionCode;
 * 4. archive signing certificate SHA-256 set == the installed app's signing
 *    certificate SHA-256 set. API 28+ uses `GET_SIGNING_CERTIFICATES` /
 *    `signingInfo.apkContentsSigners`; API 26-27 falls back to
 *    `GET_SIGNATURES` / `signatures`.
 *
 * The installer is launched with `Intent.ACTION_VIEW`, MIME type
 * `application/vnd.android.package-archive`, `FLAG_GRANT_READ_URI_PERMISSION`
 * and `FLAG_ACTIVITY_NEW_TASK` (application context). The URI comes from
 * `FileProvider.getUriForFile(context, "${context.packageName}.fileprovider",
 * file)`; the manifest authority uses `${applicationId}.fileprovider`, which
 * equals `context.packageName` at runtime. `REQUEST_INSTALL_PACKAGES` is
 * declared in the manifest; when unknown-sources access is missing the
 * manager opens `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` for this package.
 */
class AndroidUpdateInstaller(
    context: Context,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
) : UpdateInstaller {
    private val appContext: Context = context.applicationContext
    private val packageManager: PackageManager
        get() = appContext.packageManager
    private val expectedPackageName: String = appContext.packageName

    override fun verifyApk(apkFile: File): ApkVerification {
        if (!apkFile.isFile) {
            return ApkVerification.Invalid(
                "安装包不存在或已被清理，请重新下载。",
                ApkRejectReason.FILE_MISSING,
            )
        }
        val archiveInfo = archivePackageInfo(apkFile.absolutePath)
            ?: return ApkVerification.Invalid(
                "无法解析安装包，文件可能已损坏，已拒绝安装。",
                ApkRejectReason.UNREADABLE,
            )
        if (archiveInfo.packageName != expectedPackageName) {
            return ApkVerification.Invalid(
                "安装包包名与当前应用不一致，已拒绝安装。",
                ApkRejectReason.PACKAGE_MISMATCH,
            )
        }
        val archiveVersionCode = versionCodeOf(archiveInfo)
        if (archiveVersionCode <= currentVersionCode.toLong()) {
            return ApkVerification.Invalid(
                "安装包版本（versionCode $archiveVersionCode）不高于当前版本" +
                    "（v${VersionCompare.normalizeVersionName(currentVersionName)}，versionCode $currentVersionCode），已拒绝安装。",
                ApkRejectReason.VERSION_NOT_NEWER,
            )
        }
        val archiveSigners = signerDigests(archiveInfo)
        if (archiveSigners.isEmpty()) {
            return ApkVerification.Invalid(
                "安装包未包含有效签名，已拒绝安装。",
                ApkRejectReason.SIGNATURE_UNAVAILABLE,
            )
        }
        val currentSigners = currentSignerDigests()
        if (currentSigners.isEmpty()) {
            return ApkVerification.Invalid(
                "无法读取当前应用签名，已拒绝安装。",
                ApkRejectReason.SIGNATURE_UNAVAILABLE,
            )
        }
        if (archiveSigners != currentSigners) {
            return ApkVerification.Invalid(
                "安装包签名与当前应用不一致，已拒绝安装。",
                ApkRejectReason.SIGNATURE_MISMATCH,
            )
        }
        return ApkVerification.Valid
    }

    override fun canRequestPackageInstalls(): Boolean =
        packageManager.canRequestPackageInstalls()

    override fun openUnknownSourcesSettings(): Boolean {
        val packageUri = Uri.parse("package:$expectedPackageName")
        val primary = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (tryStartActivity(primary)) return true
        // Some ROMs do not expose the per-app unknown-sources screen; fall back
        // to the app's details page where the permission toggle also lives.
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return tryStartActivity(fallback)
    }

    override fun launchInstaller(apkFile: File): InstallLaunchResult {
        if (!apkFile.isFile) {
            return InstallLaunchResult.Failed("安装包不存在或已被清理，请重新下载。")
        }
        val uri = try {
            FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile,
            )
        } catch (e: IllegalArgumentException) {
            return InstallLaunchResult.Failed("无法生成安装包 URI：安装包不在可共享的更新目录中。")
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Intent.setClipData returns void (not the Intent), so it cannot be chained.
        intent.clipData = ClipData.newRawUri("apk", uri)
        return try {
            appContext.startActivity(intent)
            InstallLaunchResult.Started
        } catch (e: ActivityNotFoundException) {
            InstallLaunchResult.Failed("未找到系统安装器，无法安装更新。")
        } catch (e: Throwable) {
            InstallLaunchResult.Failed("无法启动系统安装器：${e.message ?: "未知错误"}")
        }
    }

    private fun tryStartActivity(intent: Intent): Boolean = try {
        appContext.startActivity(intent)
        true
    } catch (e: Throwable) {
        false
    }

    @Suppress("DEPRECATION")
    private fun archivePackageInfo(path: String): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
        }
    } catch (e: Throwable) {
        null
    }

    @Suppress("DEPRECATION")
    private fun installedPackageInfo(): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageManager.getPackageInfo(
                expectedPackageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            packageManager.getPackageInfo(expectedPackageName, PackageManager.GET_SIGNATURES)
        }
    } catch (e: Throwable) {
        null
    }

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }

    /**
     * SHA-256 digests of the signers' DER certificates. API 28+ reads
     * `signingInfo.apkContentsSigners`; API 26-27 falls back to
     * `PackageInfo.signatures`.
     */
    @Suppress("DEPRECATION")
    private fun signerDigests(info: PackageInfo): Set<String> {
        val signatures: List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            signingInfo.apkContentsSigners?.toList().orEmpty()
        } else {
            info.signatures?.toList().orEmpty()
        }
        if (signatures.isEmpty()) return emptySet()
        return signatures.map { Sha256.hex(it.toByteArray()) }.toSet()
    }

    private fun currentSignerDigests(): Set<String> {
        val info = installedPackageInfo() ?: return emptySet()
        return signerDigests(info)
    }

    companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
