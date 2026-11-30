package com.z30auto.app.store

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.OutputStream

/**
 * Ghi file vào thư viện media của Android (scoped storage, API 29+).
 *  - JPEG/HEIF → Pictures/Z30Auto
 *  - MOV/MP4   → Movies/Z30Auto
 *  - còn lại (NEF…) → Pictures/Z30Auto
 *
 * Vì sao không chỉ `insert` rồi ghi:
 *  - Từ Android 11, `delete()` chỉ **đưa file vào thùng rác** (giữ nguyên đường dẫn trong bảng `files`),
 *    nên insert lại cùng tên sẽ ném `SQLiteConstraintException: UNIQUE constraint failed: files._data`
 *    → app tải lại file đó mãi mà không ghi được vào sổ.
 *  - Cách đúng: nếu đã có dòng cùng tên (kể cả đang ở thùng rác) thì **dùng lại dòng đó**
 *    (bỏ thùng rác + ghi đè nội dung), nếu chưa có mới insert.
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

        // Xoá hẳn mọi dòng cũ cùng tên (kể cả đang ở thùng rác) để đường dẫn không bị chiếm.
        purgeOldCopies(collection, relativePath, name)
        if (collection != MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)) {
            purgeOldCopies(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), relativePath, name)
        }

        val uri = insertNew(resolver, collection, relativePath, name, mime) ?: return false

        return try {
            val out = resolver.openOutputStream(uri, "wt") ?: run {
                resolver.delete(uri, null, null)
                return false
            }
            out.use { write(it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            true
        } catch (e: Exception) {
            Log.w("Z30Auto", "ghi $name thất bại: ${e.javaClass.simpleName}: ${e.message}")
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    private fun insertNew(resolver: ContentResolver, collection: Uri, relativePath: String, name: String, mime: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return runCatching { resolver.insert(collection, values) }
            .onFailure { Log.w("Z30Auto", "insert $name lỗi: ${it.javaClass.simpleName}: ${it.message}") }
            .getOrNull()
    }

    /**
     * Xoá sạch các dòng cùng tên. `delete()` trên Android 11+ chỉ đưa vào thùng rác
     * (vẫn giữ đường dẫn), nên phải xoá 2 lượt: lượt 2 xoá vĩnh viễn dòng đang ở thùng rác.
     */
    private fun purgeOldCopies(collection: Uri, relativePath: String, name: String) {
        repeat(2) {
            val rows = findRows(collection, relativePath, name)
            if (rows.isEmpty()) return
            rows.forEach { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
        }
    }

    /** Tìm dòng đã có cho file này, **kể cả** dòng đang ở thùng rác. */
    private fun findRows(collection: Uri, relativePath: String, name: String): List<Uri> {
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? OR ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
        val selectionArgs = arrayOf("$relativePath/", relativePath)

        val bundle = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // lấy cả dòng đang chờ ghi và dòng đã bị đưa vào thùng rác
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
        }

        val found = mutableListOf<Uri>()
        // Lượt 1: query thường (chỉ thấy dòng đang hiển thị) — API cũ, chắc chắn chạy
        runCatching {
            resolver.query(collection, projection, selection, selectionArgs, null)?.use { c ->
                while (c.moveToNext()) {
                    val display = c.getString(1) ?: continue
                    if (!MediaNames.isSameName(display, name)) continue
                    found.add(ContentUris.withAppendedId(collection, c.getLong(0)))
                }
            }
        }.onFailure { Log.w("Z30Auto", "query thường lỗi: ${it.message}") }

        // Lượt 2: gồm cả dòng đang chờ/đã vào thùng rác (Bundle, API 30+)
        runCatching {
            resolver.query(collection, projection, bundle, null)?.use { c ->
                while (c.moveToNext()) {
                    val display = c.getString(1) ?: continue
                    if (!MediaNames.isSameName(display, name)) continue
                    found.add(ContentUris.withAppendedId(collection, c.getLong(0)))
                }
            }
        }.onFailure { Log.w("Z30Auto", "query MediaStore lỗi: ${it.message}") }
        Log.i("Z30Auto", "quét dòng cũ cho $name: ${found.size} dòng")
        return found
    }
}
