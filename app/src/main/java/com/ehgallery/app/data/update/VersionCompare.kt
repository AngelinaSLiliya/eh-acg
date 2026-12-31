package com.ehgallery.app.data.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Parsed semantic version. Core segments are compared numerically (missing
 * segments count as 0, so `1.2` == `1.2.0`); an optional `-prerelease` suffix
 * sorts before the corresponding release (`1.2.0-beta` < `1.2.0`).
 */
data class SemanticVersion(
    val segments: List<Int>,
    val preRelease: List<String>? = null,
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        val maxSegments = maxOf(segments.size, other.segments.size)
        for (index in 0 until maxSegments) {
            val left = segments.getOrElse(index) { 0 }
            val right = other.segments.getOrElse(index) { 0 }
            if (left != right) return left.compareTo(right)
        }
        val leftPre = preRelease
        val rightPre = other.preRelease
        if (leftPre == null && rightPre == null) return 0
        if (leftPre == null) return 1 // a release outranks a prerelease
        if (rightPre == null) return -1
        val maxIds = maxOf(leftPre.size, rightPre.size)
        for (index in 0 until maxIds) {
            // A shorter prerelease list sorts before a longer one with the same prefix.
            val a = leftPre.getOrNull(index) ?: return -1
            val b = rightPre.getOrNull(index) ?: return 1
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            val cmp = when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1 // numeric identifiers sort before alphanumeric ones
                bNum != null -> 1
                else -> a.compareTo(b)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }
}

/**
 * Pure version helpers for the updater.
 *
 * `versionCode` is authoritative when a release carries one (from
 * `update.json`): the release is newer only when `release.versionCode >
 * currentVersionCode`. When no versionCode is available, version names are
 * compared semantically after stripping a leading `v` and a trailing
 * `-debug` build suffix.
 */
object VersionCompare {
    /**
     * Normalizes a version name for display/comparison: trims, strips a
     * leading `v`/`V` when followed by a digit and removes a trailing
     * `-debug` (debug builds report e.g. `1.2.0-debug`). Prerelease suffixes
     * such as `-beta` are preserved.
     */
    fun normalizeVersionName(raw: String): String {
        var value = raw.trim()
        if (value.length > 1 && (value[0] == 'v' || value[0] == 'V') && value[1].isDigit()) {
            value = value.substring(1)
        }
        if (value.endsWith("-debug", ignoreCase = true)) {
            value = value.dropLast("-debug".length)
        }
        return value.trim()
    }

    /** Parses a version name; returns null for non-numeric core segments. */
    fun parse(raw: String): SemanticVersion? {
        val normalized = normalizeVersionName(raw)
        if (normalized.isEmpty()) return null
        val withoutBuild = normalized.substringBefore('+')
        val dash = withoutBuild.indexOf('-')
        val core = if (dash >= 0) withoutBuild.substring(0, dash) else withoutBuild
        val preRelease = if (dash >= 0) withoutBuild.substring(dash + 1) else null
        if (core.isEmpty()) return null
        val parts = core.split('.')
        if (parts.size > 4) return null
        val numbers = parts.map { it.toIntOrNull() ?: return null }
        val preIds = preRelease?.takeIf { it.isNotEmpty() }?.split('.')
        return SemanticVersion(segments = numbers, preRelease = preIds)
    }

    /**
     * Compares two version names: negative when [a] is older, 0 when equal,
     * positive when [a] is newer. Unparseable names fall back to a
     * case-insensitive normalized string comparison.
     */
    fun compare(a: String, b: String): Int {
        val left = parse(a)
        val right = parse(b)
        if (left != null && right != null) return left.compareTo(right)
        return normalizeVersionName(a).compareTo(normalizeVersionName(b), ignoreCase = true)
    }

    /** True when [latest] is strictly newer than [current] by version name. */
    fun isNewer(latest: String, current: String): Boolean = compare(latest, current) > 0

    /**
     * True when [latest] should be offered as an update over the running app.
     * A release with a positive `versionCode` is compared by versionCode only
     * (the release process requires strictly increasing versionCodes); with
     * no versionCode, semantic version names decide.
     */
    fun isNewerRelease(
        latest: UpdateRelease,
        currentVersionName: String,
        currentVersionCode: Int,
    ): Boolean {
        if (latest.versionCode > 0) return latest.versionCode > currentVersionCode
        return isNewer(latest.versionName, currentVersionName)
    }
}

/**
 * Schema of the `update.json` release asset. Unknown fields are ignored and
 * every field has a default so a partial manifest is still usable.
 */
@Serializable
data class UpdateManifest(
    val versionName: String = "",
    val versionCode: Int = 0,
    val tag: String = "",
    val apkAsset: String = "",
    val sha256: String = "",
    val size: Long = 0L,
    val notes: String = "",
    /**
     * Minimum installed `versionCode` that may update directly to this
     * release. Missing in older manifests means `0` (unrestricted).
     */
    val minFromVersionCode: Int = 0,
)

/** Tolerant parser for the `update.json` release asset. */
object UpdateJsonParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /**
     * Returns null when [text] is blank, not a JSON object, malformed, or has
     * neither a versionName nor a versionCode.
     */
    fun parse(text: String): UpdateManifest? {
        val cleaned = text.trim().removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty() || !cleaned.startsWith("{")) return null
        val manifest = runCatching { json.decodeFromString<UpdateManifest>(cleaned) }
            .getOrNull() ?: return null
        return manifest.takeIf { it.versionName.isNotBlank() || it.versionCode > 0 }
    }
}

/**
 * One release asset as seen in the GitHub API (`name`, `size`,
 * `browser_download_url`). Kept separate from the HTTP DTOs so asset selection
 * can be unit-tested as a pure function.
 */
data class ReleaseAsset(
    val name: String,
    val size: Long = 0L,
    val downloadUrl: String = "",
)

/**
 * Picks the APK asset to install:
 * 1. [preferredName] from `update.json.apkAsset` when present;
 * 2. a `*-release.apk` asset;
 * 3. any `.apk` whose name contains "release";
 * 4. any `.apk` that is not obviously a debug build.
 *
 * Debug-named APKs are never picked as a fallback (different package name and
 * signing key; the installer would reject them anyway). Returns null when the
 * release has no usable APK asset.
 */
fun selectApkAsset(assets: List<ReleaseAsset>, preferredName: String? = null): ReleaseAsset? {
    val apks = assets.filter {
        it.name.endsWith(".apk", ignoreCase = true) && it.downloadUrl.isNotBlank()
    }
    if (apks.isEmpty()) return null
    val preferred = preferredName?.trim()?.takeIf { it.isNotEmpty() }
    if (preferred != null) {
        apks.firstOrNull { it.name.equals(preferred, ignoreCase = true) }?.let { return it }
    }
    apks.firstOrNull { it.name.endsWith("-release.apk", ignoreCase = true) }?.let { return it }
    apks.firstOrNull { it.name.contains("release", ignoreCase = true) }?.let { return it }
    return apks.firstOrNull { !it.name.contains("debug", ignoreCase = true) }
}

/**
 * Parses a `SHA256SUMS.txt` asset. Supports the GNU format
 * (`<64-hex>  [*]<filename>`, also with `./` prefixes) and the BSD format
 * (`SHA256 (<filename>) = <64-hex>`). Blank lines, comments and malformed
 * lines are ignored. Returns filename -> lowercase hex.
 */
fun parseSha256Sums(text: String): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    val gnu = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$")
    val bsd = Regex("^SHA256\\s*\\((.+)\\)\\s*=\\s*([0-9a-fA-F]{64})$", RegexOption.IGNORE_CASE)
    text.lineSequence().forEach { rawLine ->
        val line = rawLine.removePrefix("\uFEFF").trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEach
        val gnuMatch = gnu.matchEntire(line)
        if (gnuMatch != null) {
            val name = cleanSumsName(gnuMatch.groupValues[2])
            if (name.isNotEmpty()) result[name] = gnuMatch.groupValues[1].lowercase()
            return@forEach
        }
        val bsdMatch = bsd.matchEntire(line)
        if (bsdMatch != null) {
            val name = cleanSumsName(bsdMatch.groupValues[1])
            if (name.isNotEmpty()) result[name] = bsdMatch.groupValues[2].lowercase()
        }
    }
    return result
}

private fun cleanSumsName(raw: String): String =
    raw.trim().trimStart('*').removePrefix("./").trim()

/**
 * Looks up the checksum for [fileName] in a parsed SHA256SUMS map. Tries the
 * exact key, a case-insensitive key, then a basename match so entries like
 * `dist/EH-Acg-1.2.0-release.apk` or `./EH-Acg-1.2.0-release.apk` still match.
 */
fun lookupSha256(sums: Map<String, String>, fileName: String): String? {
    val target = fileName.trim()
    if (target.isEmpty()) return null
    Sha256.normalizeHex(sums[target] ?: "")?.let { return it }
    sums.entries.firstOrNull { it.key.equals(target, ignoreCase = true) }
        ?.let { return Sha256.normalizeHex(it.value) }
    val targetBase = target.substringAfterLast('/').substringAfterLast('\\')
    sums.entries.firstOrNull {
        val base = it.key.substringAfterLast('/').substringAfterLast('\\')
        base.equals(targetBase, ignoreCase = true)
    }?.let { return Sha256.normalizeHex(it.value) }
    return null
}

/**
 * Streaming SHA-256 helpers (lowercase hex). [hex] never loads a whole file
 * into memory; [hexOrNull] returns null on I/O errors instead of throwing.
 */
object Sha256 {
    private const val BUFFER_SIZE = 64 * 1024
    private val HEX_DIGITS = "0123456789abcdef".toCharArray()

    fun hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    /** Formats raw digest bytes (not a message) as lowercase hex. */
    fun bytesToHex(bytes: ByteArray): String = bytes.toHexString()

    fun hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        return digest.digest().toHexString()
    }

    fun hex(file: File): String = file.inputStream().buffered().use { hex(it) }

    fun hexOrNull(file: File): String? = runCatching { hex(file) }.getOrNull()

    fun isHex64(value: String): Boolean =
        value.length == 64 && value.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }

    /** Returns lowercase hex when [value] is a valid 64-char SHA-256 digest. */
    fun normalizeHex(value: String): String? {
        val trimmed = value.trim()
        return if (isHex64(trimmed)) trimmed.lowercase() else null
    }

    private fun ByteArray.toHexString(): String {
        val chars = CharArray(size * 2)
        for (index in indices) {
            val value = this[index].toInt() and 0xFF
            chars[index * 2] = HEX_DIGITS[value ushr 4]
            chars[index * 2 + 1] = HEX_DIGITS[value and 0x0F]
        }
        return String(chars)
    }
}

/**
 * Turns a release asset name into a safe, flat filename inside the download
 * directory. Path separators are stripped, only `[A-Za-z0-9._-]` survives,
 * leading dots are removed and the name is capped in length; `.apk` is always
 * appended when missing.
 */
fun safeApkFileName(raw: String): String {
    val base = raw.trim().substringAfterLast('/').substringAfterLast('\\')
    val cleaned = buildString {
        for (ch in base) {
            append(
                if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-') {
                    ch
                } else {
                    '_'
                },
            )
        }
    }.trimStart('.').take(96)
    return when {
        cleaned.isEmpty() -> "update.apk"
        cleaned.endsWith(".apk", ignoreCase = true) -> cleaned
        else -> "$cleaned.apk"
    }
}

/**
 * Backoff computation for GitHub 403/429 responses. Uses `Retry-After`
 * (seconds or an HTTP date) and, when the rate-limit remaining counter is 0
 * (or absent), `X-RateLimit-Reset` (epoch seconds). Falls back to 15 minutes
 * when neither header is usable and clamps to 1 second..24 hours.
 */
object RateLimitHeaders {
    const val DEFAULT_BACKOFF_MS = 15L * 60L * 1000L
    const val MIN_BACKOFF_MS = 1_000L
    const val MAX_BACKOFF_MS = 24L * 60L * 60L * 1000L

    fun retryAfterMs(
        retryAfter: String?,
        rateLimitResetEpochSeconds: String?,
        rateLimitRemaining: String?,
        nowMs: Long,
        defaultMs: Long = DEFAULT_BACKOFF_MS,
    ): Long {
        val fromRetryAfter = parseRetryAfterMs(retryAfter, nowMs)
        val remaining = rateLimitRemaining?.trim()?.toIntOrNull()
        // GitHub sends X-RateLimit-Reset on every response; it only means
        // "blocked until" when the remaining counter is exhausted (or missing).
        val useReset = remaining == null || remaining <= 0
        val fromReset = if (useReset) {
            rateLimitResetEpochSeconds?.trim()?.toLongOrNull()?.let { it * 1000L - nowMs }
        } else {
            null
        }
        val candidates = listOfNotNull(fromRetryAfter, fromReset)
        val chosen = candidates.filter { it > 0L }.maxOrNull()
            ?: candidates.maxOrNull()
            ?: defaultMs
        return chosen.coerceIn(MIN_BACKOFF_MS, MAX_BACKOFF_MS)
    }

    /** Parses `Retry-After` as delta-seconds or an RFC 1123 HTTP date. */
    fun parseRetryAfterMs(value: String?, nowMs: Long): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { return it * 1000L }
        return runCatching {
            ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant()
                .toEpochMilli() - nowMs
        }.getOrNull()
    }
}
