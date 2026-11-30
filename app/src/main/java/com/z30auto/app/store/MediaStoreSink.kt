package com.z30auto.app.store

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream

/**
 * Ghi file vào thư viện media của Android (scoped storage, API 29+).
 *  - JPEG/HEIF → Pictures/Z30Auto
 *  - MOV/MP4   → Movies/Z30Auto
 *  - còn lại (NEF…) → Pictures/Z30Auto qua MediaStore.Files
 */
class MediaStoreSink(private val context: Context) : ObjectSink {

    override fun save(name: String, mime: String, expectedSize: Long, write: (OutputStream) -> Unit): Boolean {
        val resolver = context.contentResolver
        val collection: Uri = when {
            mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else -> MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relativePath = if (mime.startsWith("video/")) {
            "${Environment.DIRECTORY_MOVIES}/Z30Auto"
        } else {
            "${Environment.DIRECTORY_PICTURES}/Z30Auto"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collection, values) ?: return false
        return try {
            val out = resolver.openOutputStream(uri) ?: run {
                resolver.delete(uri, null, null)
                return false
            }
            out.use { write(it) }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            true
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }
}
