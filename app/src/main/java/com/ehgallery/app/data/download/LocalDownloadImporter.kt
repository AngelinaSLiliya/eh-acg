package com.ehgallery.app.data.download

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/**
 * Imports downloads from user-selected Storage Access Framework (SAF) folders,
 * loose images or ZIP/CBZ archives. Everything is copied into the app-private
 * [DownloadStore]; nothing under `/Android/data` or the source folder is modified.
 */
class LocalDownloadImporter(
    context: Context,
    store: DownloadStore,
    onImported: (DownloadMeta) -> Unit = {},
) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val runner = LocalImportRunner(store, onImported)

    suspend fun importFolder(
        treeUri: Uri,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary = withContext(Dispatchers.IO) {
        onProgress(ImportProgress(currentTitle = "正在扫描所选文件夹…"))
        val tree = SafImportTree(resolver, treeUri)
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val candidates = scanTreeCandidates(tree, rootId)
        runner.importAll(candidates, onProgress)
    }

    suspend fun importImages(
        uris: List<Uri>,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext ImportSummary()
        val specs = uris.mapIndexed { index, uri ->
            val (name, size) = queryFileInfo(uri)
            val label = name.ifBlank { "image-${index + 1}.img" }
            ImportPageSpec(id = uri.toString(), name = label, size = size) {
                resolver.openInputStream(uri)
            }
        }.sortedWith { left, right -> LocalImportRules.naturalCompare(left.name, right.name) }
        val names = specs.map { it.name }
        val sizes = specs.map { it.size }
        val title = LocalImportRules.deriveLooseTitle(names)
        val candidate = ListImportCandidate(
            title = title,
            importKey = LocalImportRules.buildImportKey(null, null, title, names, sizes),
            pages = specs,
        )
        runner.importAll(listOf(candidate), onProgress)
    }

    suspend fun importArchives(
        uris: List<Uri>,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext ImportSummary()
        val candidates = ArrayList<ImportCandidate>()
        val invalidTitles = ArrayList<String>()
        var invalidFailed = 0
        for ((index, uri) in uris.withIndex()) {
            currentCoroutineContext().ensureActive()
            val (queriedName, _) = queryFileInfo(uri)
            val name = queriedName.ifBlank {
                uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "archive-${index + 1}.zip" }
            }
            onProgress(
                ImportProgress(
                    processed = index,
                    failed = invalidFailed,
                    currentTitle = "正在检查 $name…",
                ),
            )
            try {
                candidates += buildZipCandidate(
                    openArchive = {
                        resolver.openInputStream(uri) ?: throw FileNotFoundException(name)
                    },
                    fallbackFileName = name,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                invalidFailed++
                if (invalidTitles.size < 10) invalidTitles += name
            }
        }
        val summary = runner.importAll(candidates, onProgress)
        summary.copy(
            failed = summary.failed + invalidFailed,
            failedTitles = (invalidTitles + summary.failedTitles).take(10),
        )
    }

    private fun queryFileInfo(uri: Uri): Pair<String, Long> {
        val fallback = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        return runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use fallback to -1L
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) cursor.getString(nameIndex) else fallback
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1L
                name.orEmpty() to size
            } ?: (fallback to -1L)
        }.getOrDefault(fallback to -1L)
    }
}

private class SafImportTree(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) : ImportTree {
    private val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
    )

    override fun children(directoryId: String): List<ImportEntry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directoryId)
        val result = ArrayList<ImportEntry>()
        val cursor = resolver.query(uri, projection, null, null, null)
            ?: throw IOException("无法读取所选文件夹")
        cursor.use {
            val idIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            if (idIndex < 0) throw IOException("文件提供方不支持读取目录")
            while (it.moveToNext()) {
                val id = it.getString(idIndex) ?: continue
                val name = if (nameIndex >= 0) it.getString(nameIndex).orEmpty() else ""
                val mime = if (mimeIndex >= 0) it.getString(mimeIndex).orEmpty() else ""
                val size = if (sizeIndex >= 0 && !it.isNull(sizeIndex)) it.getLong(sizeIndex) else -1L
                result += ImportEntry(
                    id = id,
                    name = name,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = size,
                    mime = mime,
                )
            }
        }
        return result
    }

    override fun open(documentId: String): InputStream {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        return resolver.openInputStream(uri) ?: throw IOException("无法读取所选文件")
    }

    override fun displayName(documentId: String): String {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        return runCatching {
            resolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use ""
                val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (index >= 0) cursor.getString(index).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }
}
