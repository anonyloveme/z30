package com.z30auto.app.ptp

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Đọc little-endian từ InputStream (PTP dùng LE cho mọi số). */
class PtpReader(private val ins: InputStream) {

    private fun readN(n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = ins.read(buf, off, n - off)
            if (r < 0) throw EOFException("PTP stream closed after $off/$n bytes")
            off += r
        }
        return buf
    }

    fun u8(): Int = readN(1)[0].toInt() and 0xFF
    fun u16(): Int = ByteBuffer.wrap(readN(2)).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
    fun u32(): Long = ByteBuffer.wrap(readN(4)).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
    fun i32(): Int = ByteBuffer.wrap(readN(4)).order(ByteOrder.LITTLE_ENDIAN).int
    fun bytes(n: Int): ByteArray = readN(n)

    /** PTP string: 1 byte số ký tự (gồm null) + UTF-16LE. 0 = rỗng. */
    fun ptpString(): String {
        val n = u8()
        if (n <= 1) return ""
        val raw = readN(n * 2)
        val sb = StringBuilder()
        var i = 0
        while (i < n) {
            val c = ((raw[i * 2].toInt() and 0xFF) or ((raw[i * 2 + 1].toInt() and 0xFF) shl 8)).toChar()
            if (c == '\u0000') break
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    /** Mảng u16: u32 count + giá trị. */
    fun u16Array(): IntArray {
        val n = u32().toInt()
        val out = IntArray(n)
        for (i in 0 until n) out[i] = u16()
        return out
    }

    /** Mảng u32: u32 count + giá trị. */
    fun u32Array(): LongArray {
        val n = u32().toInt()
        val out = LongArray(n)
        for (i in 0 until n) out[i] = u32()
        return out
    }
}

/** Ghi little-endian ra OutputStream. */
class PtpWriter(private val out: OutputStream) {

    fun u8(v: Int) = out.write(v and 0xFF)
    fun u16(v: Int) = out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array())
    fun u32(v: Long) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array())
    fun u32(v: Int) = u32(v.toLong())
    fun bytes(b: ByteArray) = out.write(b)

    /** PTP string: 1 byte số ký tự (gồm null) + UTF-16LE + null. */
    fun ptpString(s: String) {
        if (s.isEmpty()) {
            u8(0)
            return
        }
        val chars = s + "\u0000"
        u8(chars.length)
        for (c in chars) {
            out.write(c.code and 0xFF)
            out.write((c.code shr 8) and 0xFF)
        }
    }
}

/** Ghép payload gói tin PTP-IP: uint32 length + uint32 type + data. */
fun buildPacket(type: Int, payload: ByteArray): ByteArray {
    val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
    header.putInt(8 + payload.size)
    header.putInt(type)
    return header.array() + payload
}
