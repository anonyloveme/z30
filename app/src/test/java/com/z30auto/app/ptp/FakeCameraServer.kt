package com.z30auto.app.ptp

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Camera PTP/IP giả để test tầng transport + tải file trên JVM (không cần máy ảnh thật).
 * Hỗ trợ: OpenSession/CloseSession, GetDeviceInfo, GetStorageIDs, GetObjectInfo,
 * GetObjectHandles, GetPartialObject (chuẩn), NIKON_GET_PARTIAL_OBJECT_EX.
 */
class FakeCameraServer(
    private val model: String = "Z30",
    private val serial: String = "6001234",
    private val cameraName: String = "FAKE Z30",
    private val files: List<FakeFile> = defaultFiles(),
) : AutoCloseable {

    data class FakeFile(val name: String, val format: Int, val content: ByteArray) {
        val size: Long get() = content.size.toLong()
    }

    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    private var cmd: Socket? = null
    private var evt: Socket? = null
    private var worker: Thread? = null

    @Volatile
    var requestCount: Int = 0
        private set

    /** Số byte đã trả cho từng file (để test resume không tải lại từ đầu). */
    val bytesServed = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Hàng đợi event Nikon (0x90C7), trả hết rồi rỗng. */
    private val pendingEvents = java.util.concurrent.ConcurrentLinkedQueue<Pair<Int, Long>>()

    fun queueEvent(code: Int, param: Long) = pendingEvents.add(code to param)

    fun start() {
        worker = thread(isDaemon = true, name = "fake-camera") {
            try {
                cmd = server.accept().also { it.tcpNoDelay = true }
                val (cType, _) = readPacket(cmd!!.getInputStream())
                require(cType == PtpIp.PKT_INIT_COMMAND_REQUEST) { "expected Init_Command, got $cType" }
                writeInitCommandAck(cmd!!.getOutputStream())

                evt = server.accept().also { it.tcpNoDelay = true }
                val (eType, _) = readPacket(evt!!.getInputStream())
                require(eType == PtpIp.PKT_INIT_EVENT_REQUEST) { "expected Init_Event, got $eType" }
                writePacket(evt!!.getOutputStream(), PtpIp.PKT_INIT_EVENT_ACK, ByteArray(0))

                serveCommands(cmd!!.getInputStream(), cmd!!.getOutputStream())
            } catch (e: Exception) {
                System.err.println("[fake-camera] " + e)
            }
        }
    }

    private fun writeInitCommandAck(out: OutputStream) {
        val bos = ByteArrayOutputStream()
        PtpWriter(bos).apply {
            u32(1)
            bytes(ByteArray(16) { 0x11 })
            ptpString(cameraName)
        }
        writePacket(out, PtpIp.PKT_INIT_COMMAND_ACK, bos.toByteArray())
    }

    private fun serveCommands(ins: InputStream, out: OutputStream) {
        while (true) {
            val (type, body) = readPacket(ins)
            if (type != PtpIp.PKT_CMD_REQUEST) continue
            requestCount++
            val r = PtpReader(body.inputStream())
            r.u32()
            val op = r.u16()
            val txn = r.u32()
            val params = ArrayList<Long>()
            while (body.size > 10 + params.size * 4) params.add(r.u32())

            when (op) {
                PtpOp.OPEN_SESSION, PtpOp.CLOSE_SESSION -> respondOk(out, txn)
                PtpOp.GET_DEVICE_INFO -> { sendData(out, txn, deviceInfoBytes()); respondOk(out, txn) }
                PtpOp.GET_STORAGE_IDS -> { sendData(out, txn, u32Array(longArrayOf(0x00010001L))); respondOk(out, txn) }
                PtpOp.GET_OBJECT_HANDLES -> {
                    val handles = LongArray(files.size) { (it + 1).toLong() }
                    sendData(out, txn, u32Array(handles))
                    respondOk(out, txn)
                }
                PtpOp.GET_OBJECT_INFO -> {
                    val handle = (params.firstOrNull() ?: 1L).toInt()
                    val file = files.getOrNull(handle - 1)
                    if (file == null) {
                        respond(out, txn, PtpRc.INVALID_OBJECT_HANDLE)
                    } else {
                        sendData(out, txn, objectInfoBytes(handle.toLong(), file))
                        respondOk(out, txn)
                    }
                }
                PtpOp.NIKON_GET_EVENT -> {
                    val out2 = java.io.ByteArrayOutputStream()
                    var n = 0
                    while (true) {
                        val e = pendingEvents.poll() ?: break
                        out2.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(e.first.toShort()).array())
                        out2.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(e.second.toInt()).array())
                        n++
                    }
                    sendData(out, txn, out2.toByteArray())
                    respondOk(out, txn)
                }
                PtpOp.GET_PARTIAL_OBJECT, PtpOp.NIKON_GET_PARTIAL_OBJECT_EX -> {
                    val handle = (params.getOrNull(0) ?: 1L).toInt()
                    val offset = if (op == PtpOp.GET_PARTIAL_OBJECT) {
                        params.getOrElse(1) { 0L }
                    } else {
                        params.getOrElse(1) { 0L } or (params.getOrElse(2) { 0L } shl 32)
                    }
                    val max = params.getOrElse(if (op == PtpOp.GET_PARTIAL_OBJECT) 2 else 3) { 0L }.toInt()
                    val file = files.getOrNull(handle - 1)
                    if (file == null) {
                        respond(out, txn, PtpRc.INVALID_OBJECT_HANDLE)
                    } else {
                        val from = offset.toInt().coerceIn(0, file.content.size)
                        val to = (from + max).coerceAtMost(file.content.size)
                        val slice = file.content.copyOfRange(from, to)
                        bytesServed.merge(file.name, slice.size.toLong(), Long::plus)
                        sendData(out, txn, slice)
                        respondOk(out, txn)
                    }
                }
                else -> respond(out, txn, PtpRc.OPERATION_NOT_SUPPORTED)
            }
        }
    }

    private fun deviceInfoBytes(): ByteArray {
        val bos = ByteArrayOutputStream()
        PtpWriter(bos).apply {
            u16(100)
            u32(0x0000000AL)
            u16(100)
            ptpString("")
            u16(0)
            writeU16Array(intArrayOf(0x1001, 0x1002, 0x1003, 0x1004, 0x1007, 0x1008, 0x101B))
            writeU16Array(intArrayOf(0x4002, 0x4003))
            writeU16Array(intArrayOf(0x5001, 0x5003))
            writeU16Array(intArrayOf(0x3801))
            writeU16Array(intArrayOf(0x3801, 0x3000))
            ptpString("Nikon Corporation")
            ptpString(model)
            ptpString("C 1.00")
            ptpString(serial)
        }
        return bos.toByteArray()
    }

    private fun objectInfoBytes(handle: Long, file: FakeFile): ByteArray {
        val bos = ByteArrayOutputStream()
        PtpWriter(bos).apply {
            u32(0x00010001L)
            u16(file.format)
            u16(0)
            u32(file.size)
            u16(0x3801)
            u32(160_000L)
            u32(160)
            u32(120)
            u32(6000)
            u32(4000)
            u32(24)
            u32(0)
            u16(0)
            u32(0)
            u32(handle)
            ptpString(file.name)
            ptpString("20261130T120000")
            ptpString("20261130T120000")
            ptpString("")
        }
        return bos.toByteArray()
    }

    private fun PtpWriter.writeU16Array(values: IntArray) {
        u32(values.size)
        values.forEach { u16(it) }
    }

    private fun u32Array(values: LongArray): ByteArray {
        val bos = ByteArrayOutputStream()
        PtpWriter(bos).apply {
            u32(values.size)
            values.forEach { u32(it) }
        }
        return bos.toByteArray()
    }

    private fun sendData(out: OutputStream, txn: Long, data: ByteArray) {
        val start = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(txn.toInt()).putInt(data.size).array()
        writePacket(out, PtpIp.PKT_START_DATA, start)
        val end = ByteBuffer.allocate(4 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(txn.toInt()).put(data).array()
        writePacket(out, PtpIp.PKT_END_DATA, end)
    }

    private fun respondOk(out: OutputStream, txn: Long) = respond(out, txn, PtpRc.OK)

    private fun respond(out: OutputStream, txn: Long, code: Int) {
        val body = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(code.toShort()).putInt(txn.toInt()).array()
        writePacket(out, PtpIp.PKT_CMD_RESPONSE, body)
    }

    private fun writePacket(out: OutputStream, type: Int, body: ByteArray) {
        synchronized(out) {
            out.write(buildPacket(type, body))
            out.flush()
        }
    }

    private fun readPacket(ins: InputStream): Pair<Int, ByteArray> {
        val r = PtpReader(ins)
        val len = r.u32()
        val type = r.u32().toInt()
        return type to r.bytes((len - 8).toInt())
    }

    override fun close() {
        runCatching { cmd?.close() }
        runCatching { evt?.close() }
        runCatching { server.close() }
        worker?.join(1000)
    }

    companion object {
        fun defaultFiles() = listOf(
            FakeFile("DSC_0001.JPG", 0x3801, ByteArray(300_000) { (it % 251).toByte() }),
            FakeFile("DSC_0002.NEF", 0x3000, ByteArray(150_000) { (it % 97).toByte() }),
        )
    }
}
