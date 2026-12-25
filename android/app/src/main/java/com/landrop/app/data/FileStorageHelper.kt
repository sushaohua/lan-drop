package com.landrop.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

data class LocalFileMeta(
    val uri: Uri,
    val name: String,
    val size: Long,
    val mimeType: String
)

interface DownloadTarget {
    val displayPath: String
    val savedUri: String
    fun openOutputStream(): OutputStream
    fun commit()
    fun abort()
}

class FileStorageHelper(private val context: Context) {

    fun queryUriMeta(uri: Uri): LocalFileMeta {
        val cr = context.contentResolver
        var displayName = "file_${System.currentTimeMillis()}"
        var size = -1L
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }
        val mimeType = cr.getType(uri) ?: "application/octet-stream"
        return LocalFileMeta(
            uri = uri,
            name = sanitizeFileName(displayName),
            size = size.coerceAtLeast(0L),
            mimeType = mimeType
        )
    }

    fun createDownloadTarget(rawName: String, mimeType: String, customTreeUriString: String?): DownloadTarget {
        val safeName = sanitizeFileName(rawName)
        val effectiveMime = mimeType.ifBlank { "application/octet-stream" }

        // 1. User-chosen custom directory via Storage Access Framework
        if (!customTreeUriString.isNullOrBlank()) {
            val treeUri = Uri.parse(customTreeUriString)
            val treeDoc = DocumentFile.fromTreeUri(context, treeUri)
            if (treeDoc != null && treeDoc.canWrite()) {
                val uniqueName = resolveUniqueDocName(treeDoc, safeName)
                val created = treeDoc.createFile(effectiveMime, uniqueName)
                    ?: throw IllegalStateException("无法在自定义目录创建文件: $uniqueName")
                return object : DownloadTarget {
                    override val displayPath: String = "自定义目录/$uniqueName"
                    override val savedUri: String = created.uri.toString()
                    override fun openOutputStream(): OutputStream {
                        return context.contentResolver.openOutputStream(created.uri)
                            ?: throw IllegalStateException("无法写入自定义目录文件")
                    }

                    override fun commit() = Unit
                    override fun abort() {
                        created.delete()
                    }
                }
            }
        }

        // 2. Android 10+ (API 29+): MediaStore.Downloads -> Downloads/LanDrop (no legacy storage permission required)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, effectiveMime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/LanDrop")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法在 Downloads/LanDrop 创建文件")

            return object : DownloadTarget {
                override val displayPath: String = "Downloads/LanDrop/$safeName"
                override val savedUri: String = uri.toString()
                override fun openOutputStream(): OutputStream {
                    return resolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法打开下载输出流")
                }

                override fun commit() {
                    val done = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(uri, done, null, null)
                }

                override fun abort() {
                    resolver.delete(uri, null, null)
                }
            }
        }

        // 3. API 26-28 fallback: app-specific Downloads/LanDrop directory
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val targetDir = File(baseDir, "LanDrop").apply { mkdirs() }
        val finalFile = resolveUniqueFile(targetDir, safeName)
        return object : DownloadTarget {
            override val displayPath: String = finalFile.absolutePath
            override val savedUri: String = ""
            override fun openOutputStream(): OutputStream = FileOutputStream(finalFile)
            override fun commit() = Unit
            override fun abort() {
                if (finalFile.exists()) finalFile.delete()
            }
        }
    }

    private fun resolveUniqueDocName(parent: DocumentFile, name: String): String {
        if (parent.findFile(name) == null) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$stem ($i)$ext"
            if (parent.findFile(candidate) == null) return candidate
            i += 1
        }
    }

    private fun resolveUniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($i)$ext")
            i += 1
        }
        return candidate
    }

    companion object {
        fun sanitizeFileName(raw: String): String {
            var name = raw.replace('\\', '/').substringAfterLast('/')
            name = name.replace(Regex("[\\x00-\\x1f<>:\"/\\\\|?*]"), "_")
            name = name.trimStart('.').trimEnd('.', ' ').trim()
            if (name.isEmpty() || name == "." || name == "..") {
                name = "file_${System.currentTimeMillis()}"
            }
            return name.take(200)
        }
    }
}
