package com.z30auto.app.store

import java.io.OutputStream

/** Đích ghi file — tách interface để test được trên JVM (không cần MediaStore). */
interface ObjectSink {
    /**
     * @param write nhận OutputStream và ghi toàn bộ nội dung file vào đó.
     * @return true nếu lưu thành công.
     */
    fun save(name: String, mime: String, expectedSize: Long, write: (OutputStream) -> Unit): Boolean
}
