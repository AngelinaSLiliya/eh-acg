package com.ehgallery.app.data.dedupe

import com.ehgallery.app.data.model.GalleryTag
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException

/** Thrown when a gdata response body is not usable JSON / has an unexpected shape. */
class GdataParseException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Detailed result of parsing a gdata body. [metas] contains only usable
 * entries; [errors] lists skipped entries (per-entry `error`, missing gid,
 * empty token, ...); [rootError] is a top-level `"error"` field if present.
 *
 * [GdataParser.parse] is the lenient helper and simply returns [metas].
 */
data class GdataParseResult(
    val metas: List<DedupeGalleryMeta> = emptyList(),
    val errors: List<String> = emptyList(),
    val rootError: String? = null,
    val rawEntryCount: Int = 0,
)

/**
 * Parses the `gdata` JSON response.
 *
 * Notes:
 * - The response is served with `Content-Type: text/html; charset=UTF-8` but
 *   the body is JSON, so it is parsed as JSON regardless of content type.
 * - `gmetadata` may contain entries with an `"error"` field (e.g. an invalid
 *   token); those are skipped, never fatal.
 * - Fields may be missing, `null`, numbers or numeric strings; all are
 *   tolerated. `title`/`title_jpn` keep HTML entities verbatim (`&#039;` is
 *   decoded later by [DedupeTitleParser]).
 * - `tags` accepts both `"namespace:name"` strings and objects
 *   (`{"namespace":"artist","name":"asanagi"}`; `ns`/`type` and `tag`/`value`
 *   are accepted as aliases).
 * - `expunged` entries are returned with `expunged = true` (so the store can
 *   remember them); the matcher refuses to merge them.
 * - `parent_gid` / `first_gid` / `current_gid` and their keys are all
 *   optional; non-positive gids are treated as absent.
 */
object GdataParser {
    private val json = Json

    /** Lenient parse: skipped error entries are dropped; a root error yields an empty list. */
    fun parse(body: String, fetchedAt: Long = 0L): List<DedupeGalleryMeta> =
        parseResult(body, fetchedAt).metas

    fun parseResult(body: String, fetchedAt: Long = 0L): GdataParseResult {
        val root: JsonElement = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw GdataParseException("gdata response is not valid JSON", e)
        }
        return parseElement(root, fetchedAt)
    }

    fun parseElement(root: JsonElement, fetchedAt: Long = 0L): GdataParseResult {
        return when (root) {
            is JsonObject -> {
                val rootError = root.stringOrNull("error")
                val entries: List<JsonElement> = when (val gm = root["gmetadata"]) {
                    is JsonArray -> gm.toList()
                    is JsonObject -> listOf(gm)
                    else -> emptyList()
                }
                parseEntries(entries, fetchedAt, rootError)
            }

            is JsonArray -> parseEntries(root.toList(), fetchedAt, null)

            else -> throw GdataParseException("gdata response root is neither an object nor an array")
        }
    }

    private fun parseEntries(
        entries: List<JsonElement>,
        fetchedAt: Long,
        rootError: String?,
    ): GdataParseResult {
        val metas = ArrayList<DedupeGalleryMeta>(entries.size)
        val errors = ArrayList<String>()
        for (element in entries) {
            val obj = element as? JsonObject
            if (obj == null) {
                errors += "gmetadata entry is not an object"
                continue
            }
            val entryError = obj.stringOrNull("error")
            if (!entryError.isNullOrBlank()) {
                errors += "gid ${obj.longOrNull("gid") ?: "?"}: $entryError"
                continue
            }
            val gid = obj.longOrNull("gid")
            if (gid == null || gid <= 0L) {
                errors += "missing or invalid gid"
                continue
            }
            val token = obj.stringOrNull("token")?.trim().orEmpty()
            if (token.isEmpty()) {
                errors += "gid $gid: empty token"
                continue
            }
            metas += obj.toMeta(gid, token, fetchedAt)
        }
        return GdataParseResult(
            metas = metas,
            errors = errors,
            rootError = rootError,
            rawEntryCount = entries.size,
        )
    }

    private fun JsonObject.toMeta(gid: Long, token: String, fetchedAt: Long): DedupeGalleryMeta =
        DedupeGalleryMeta(
            gid = gid,
            token = token,
            title = stringOrNull("title").orEmpty(),
            titleJpn = stringOrNull("title_jpn").orEmpty(),
            category = stringOrNull("category").orEmpty(),
            uploader = stringOrNull("uploader").orEmpty(),
            posted = longOrNull("posted") ?: 0L,
            pages = longOrNull("filecount")
                ?.coerceIn(0L, Int.MAX_VALUE.toLong())
                ?.toInt() ?: 0,
            rating = doubleOrNull("rating") ?: 0.0,
            tags = parseTags(this["tags"]),
            thumb = stringOrNull("thumb").orEmpty(),
            expunged = parseExpunged(this["expunged"]),
            parentGid = positiveLong("parent_gid"),
            parentKey = stringOrNull("parent_key")?.trim()?.takeIf { it.isNotEmpty() },
            firstGid = positiveLong("first_gid"),
            firstKey = stringOrNull("first_key")?.trim()?.takeIf { it.isNotEmpty() },
            currentGid = positiveLong("current_gid"),
            currentKey = stringOrNull("current_key")?.trim()?.takeIf { it.isNotEmpty() },
            fetchedAt = fetchedAt,
        )

    private fun parseTags(element: JsonElement?): List<GalleryTag> {
        val array = element as? JsonArray ?: return emptyList()
        val out = ArrayList<GalleryTag>(array.size)
        for (item in array) {
            when (item) {
                is JsonPrimitive -> {
                    if (item is JsonNull) continue
                    val raw = item.content.trim()
                    if (raw.isEmpty()) continue
                    val colon = raw.indexOf(':')
                    val namespace: String
                    val name: String
                    if (colon < 0) {
                        namespace = ""
                        name = raw
                    } else {
                        namespace = raw.substring(0, colon).trim().lowercase()
                        name = raw.substring(colon + 1).trim()
                    }
                    if (name.isEmpty()) continue
                    out += GalleryTag(namespace = namespace, name = name)
                }

                is JsonObject -> {
                    val namespace = (
                        item.stringOrNull("namespace")
                            ?: item.stringOrNull("ns")
                            ?: item.stringOrNull("type")
                            ?: ""
                        ).trim().lowercase()
                    val name = (
                        item.stringOrNull("name")
                            ?: item.stringOrNull("tag")
                            ?: item.stringOrNull("value")
                            ?: ""
                        ).trim()
                    if (name.isEmpty()) continue
                    out += GalleryTag(namespace = namespace, name = name)
                }

                else -> Unit
            }
        }
        return out
    }

    private fun parseExpunged(element: JsonElement?): Boolean {
        if (element == null || element is JsonNull) return false
        if (element !is JsonPrimitive) return false
        element.booleanOrNull?.let { return it }
        return when (element.content.trim().lowercase()) {
            "1", "true", "yes" -> true
            else -> false
        }
    }

    private fun JsonObject.stringOrNull(name: String): String? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.content
    }

    private fun JsonObject.longOrNull(name: String): Long? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: return null
        primitive.longOrNull?.let { return it }
        return primitive.content.trim().toLongOrNull()
    }

    private fun JsonObject.doubleOrNull(name: String): Double? {
        val element = this[name] ?: return null
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: return null
        primitive.doubleOrNull?.let { return it }
        return primitive.content.trim().toDoubleOrNull()
    }

    private fun JsonObject.positiveLong(name: String): Long? =
        longOrNull(name)?.takeIf { it > 0L }
}
