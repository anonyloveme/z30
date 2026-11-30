package com.z30auto.app.store

import java.io.File

/**
 * Sổ ghi các file đã tải (dedupe theo `tên:size`).
 * Lưu dạng text, mỗi dòng: filename|size|timestamp. Không phụ thuộc Android → test JVM được.
 */
class FileLedger(dir: File) {

    private val file = File(dir, "ledger.txt")
    private val entries = LinkedHashMap<String, Long>()
    private val lock = Any()

    init {
        dir.mkdirs()
        if (file.exists()) {
            file.forEachLine { line ->
                val parts = line.split('|')
                if (parts.size >= 2) {
                    val size = parts[1].toLongOrNull() ?: return@forEachLine
                    val at = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                    entries["${parts[0]}:$size"] = at
                }
            }
        }
    }

    fun key(filename: String, size: Long) = "$filename:$size"

    fun contains(filename: String, size: Long): Boolean = synchronized(lock) {
        entries.containsKey(key(filename, size))
    }

    fun add(filename: String, size: Long, at: Long = System.currentTimeMillis()) = synchronized(lock) {
        entries[key(filename, size)] = at
        append(filename, size, at)
    }

    fun remove(filename: String, size: Long) = synchronized(lock) {
        if (entries.remove(key(filename, size)) != null) rewrite()
    }

    fun count(): Int = synchronized(lock) { entries.size }

    fun clear() = synchronized(lock) {
        entries.clear()
        file.delete()
    }

    private fun append(filename: String, size: Long, at: Long) {
        file.appendText("$filename|$size|$at\n")
    }

    private fun rewrite() {
        file.writeText(entries.entries.joinToString("") { (k, at) ->
            val name = k.substringBeforeLast(':')
            val size = k.substringAfterLast(':')
            "$name|$size|$at\n"
        })
    }
}
