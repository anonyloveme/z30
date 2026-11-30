package com.z30auto.app.sync

import com.z30auto.app.ptp.PtpException
import com.z30auto.app.ptp.PtpIpClient
import com.z30auto.app.ptp.PtpObjectInfo
import com.z30auto.app.ptp.PtpRc
import com.z30auto.app.store.FileLedger
import com.z30auto.app.store.ObjectSink
import java.io.File

/** Loại file muốn nhận. */
enum class FileKind { JPEG, RAW, VIDEO, OTHER }

data class SyncFilter(
    val kinds: Set<FileKind> = FileKind.values().toSet(),
    /** 0 = không giới hạn. Video/file lớn hơn mức này sẽ bị bỏ qua. */
    val maxBytes: Long = 0L,
) {
    fun accepts(info: PtpObjectInfo): Boolean = kindOf(info) in kinds && (maxBytes <= 0L || info.size <= maxBytes)

    override fun toString(): String = when {
        kinds.size == FileKind.values().size -> "tất cả"
        else -> kinds.joinToString(",") { it.name }
    } + if (maxBytes > 0) ", ≤${maxBytes / (1024 * 1024)}MB" else ""

    companion object {
        fun kindOf(info: PtpObjectInfo): FileKind = when {
            info.isJpeg -> FileKind.JPEG
            info.isRaw -> FileKind.RAW
            info.isVideo -> FileKind.VIDEO
            else -> FileKind.OTHER
        }

        /** Lưu/đọc từ 1 chuỗi ngắn trong prefs, ví dụ "JPEG,RAW" hoặc "ALL". */
        fun encode(filter: SyncFilter): String {
            val kinds = if (filter.kinds.size == FileKind.values().size) "ALL" else filter.kinds.joinToString(",") { it.name }
            return "$kinds|${filter.maxBytes}"
        }

        fun decode(value: String?): SyncFilter {
            if (value.isNullOrBlank()) return SyncFilter()
            val parts = value.split('|')
            val kinds = if (parts[0] == "ALL") {
                FileKind.values().toSet()
            } else {
                parts[0].split(',').mapNotNull { runCatching { FileKind.valueOf(it) }.getOrNull() }.toSet()
                    .ifEmpty { FileKind.values().toSet() }
            }
            val max = parts.getOrNull(1)?.toLongOrNull() ?: 0L
            return SyncFilter(kinds, max)
        }
    }
}

/**
 * Kéo object mới trên thẻ nhớ về máy, có **resume** (tải dở thì lần sau tải tiếp từ offset).
 * Không phụ thuộc Android (partDir + ObjectSink được inject) → test JVM được.
 */
class PullEngine(
    private val client: PtpIpClient,
    private val sink: ObjectSink,
    private val ledger: FileLedger,
    private val chunkSize: Int = DEFAULT_CHUNK,
    private val filter: SyncFilter = SyncFilter(),
    private val partDir: File? = null,
    private val log: (String) -> Unit = {},
    private val onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> },
    private val onSaved: (PtpObjectInfo) -> Unit = {},
) {

    data class Stats(val saved: Int, val skipped: Int, val filtered: Int, val failed: Int) {
        val empty: Boolean get() = saved == 0 && failed == 0
    }

    fun syncOnce(isCancelled: () -> Boolean = { false }): Stats {
        var saved = 0
        var skipped = 0
        var filtered = 0
        var failed = 0

        val storages = client.getStorageIds()
        if (storages.isEmpty()) {
            log("không thấy storage nào")
            return Stats(0, 0, 0, 0)
        }

        for (storage in storages) {
            val handles = client.getObjectHandles(storage)
            log("storage 0x%08X: %d object".format(storage, handles.size))
            for (handle in handles) {
                if (isCancelled()) return Stats(saved, skipped, filtered, failed)

                val info = runCatching { client.getObjectInfo(handle) }.getOrElse {
                    log("bỏ qua handle $handle (${it.message})")
                    continue
                }
                if (info.isFolder || info.size <= 0L) continue
                if (ledger.contains(info.filename, info.size)) {
                    skipped++
                    continue
                }
                if (!filter.accepts(info)) {
                    filtered++
                    continue
                }

                try {
                    if (download(handle, info, isCancelled)) {
                        ledger.add(info.filename, info.size)
                        saved++
                        onSaved(info)
                        log("xong ${info.filename}")
                    } else {
                        failed++
                    }
                } catch (c: CancelledException) {
                    log("đã huỷ khi đang tải ${info.filename} (giữ phần đã tải để lần sau tiếp)")
                    return Stats(saved, skipped, filtered, failed)
                } catch (e: PtpException) {
                    failed++
                    if (e.responseCode == PtpRc.DEVICE_BUSY) {
                        log("camera bận, để lượt sau: ${info.filename}")
                    } else {
                        log("lỗi PTP khi tải ${info.filename}: ${e.message}")
                    }
                }
            }
        }
        return Stats(saved, skipped, filtered, failed)
    }

    /** @return true nếu đã lưu xong vào máy. */
    private fun download(handle: Long, info: PtpObjectInfo, isCancelled: () -> Boolean): Boolean {
        val mime = mimeOf(info)
        val part = partDir?.let { File(it, partName(info)) }
        partDir?.mkdirs()

        var offset = part?.length() ?: 0L
        if (offset > 0L) log("tiếp tục ${info.filename} từ ${offset}/${info.size}")
        if (offset >= info.size) {
            offset = 0L
            part?.delete()
        }

        if (part != null) {
            // FileOutputStream(append=true) tự tạo file nếu chưa có, KHÔNG truncate phần đã tải
            java.io.FileOutputStream(part, true).use { out ->
                offset = pullChunks(handle, info, out, offset, isCancelled)
            }
            if (offset < info.size) return false

            val ok = sink.save(info.filename, mime, info.size) { out ->
                part.inputStream().use { it.copyTo(out) }
            }
            if (ok) part.delete()
            return ok
        }

        // Không có partDir → tải trực tiếp vào sink (không resume được)
        val written = java.io.ByteArrayOutputStream().let { buffer ->
            sink.save(info.filename, mime, info.size) { out ->
                pullChunks(handle, info, out, 0L, isCancelled)
            }
            buffer.size()
        }
        return written == 0
    }

    /** Đọc các chunk từ camera tới khi đủ size; trả về offset đã ghi. */
    private fun pullChunks(
        handle: Long,
        info: PtpObjectInfo,
        out: java.io.OutputStream,
        startOffset: Long,
        isCancelled: () -> Boolean,
    ): Long {
        var offset = startOffset
        while (offset < info.size) {
            if (isCancelled()) throw CancelledException()
            val want = minOf(chunkSize.toLong(), info.size - offset).toInt()
            val chunk = client.getPartialObject(handle, offset, want)
            if (chunk.isEmpty()) break
            out.write(chunk)
            offset += chunk.size
            onProgress(info.filename, offset, info.size)
        }
        return offset
    }

    class CancelledException : Exception("cancelled")

    companion object {
        const val DEFAULT_CHUNK = 256 * 1024

        fun partName(info: PtpObjectInfo): String =
            info.filename.replace(Regex("[^A-Za-z0-9._-]"), "_") + "." + info.size + ".part"

        fun mimeOf(info: PtpObjectInfo): String = when {
            info.ext == "HEIF" || info.ext == "HIF" -> "image/heif"
            info.isJpeg -> "image/jpeg"
            info.ext == "MOV" -> "video/quicktime"
            info.ext == "MP4" -> "video/mp4"
            info.isRaw -> "image/x-nikon-nef"
            info.ext == "TIF" || info.ext == "TIFF" -> "image/tiff"
            else -> "application/octet-stream"
        }
    }
}
