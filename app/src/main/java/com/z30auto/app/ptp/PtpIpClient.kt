package com.z30auto.app.ptp

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class PtpException(message: String, val responseCode: Int = 0) : Exception(message)

data class PtpResult(
    val code: Int,
    val transactionId: Long,
    val params: LongArray,
    val data: ByteArray,
) {
    val ok: Boolean get() = code == PtpRc.OK
    fun requireOk(what: String): PtpResult {
        if (!ok) throw PtpException("$what: ${PtpRc.name(code)}", code)
        return this
    }
}

/**
 * Client PTP/IP tối giản: mở command channel + event channel tới camera:15740.
 * Không phụ thuộc Android → test được trên JVM.
 */
class PtpIpClient(
    private val host: String,
    private val port: Int = PtpIp.DEFAULT_PORT,
    private val computerName: String = "Z30Auto",
    private val log: (String) -> Unit = {},
    /** Log chi tiết từng gói (chỉ dùng khi chạy trên máy; unit test để mặc định = null). */
    private val debugLog: ((String) -> Unit)? = null,
) : Closeable {

    private var cmdSocket: Socket? = null
    private var evtSocket: Socket? = null
    private lateinit var cmdIn: InputStream
    private lateinit var cmdOut: OutputStream
    private lateinit var evtIn: InputStream
    private lateinit var evtOut: OutputStream

    private var connectionNumber = 0
    private val txnCounter = AtomicInteger(1)
    private val cmdLock = Any()
    private var eventThread: Thread? = null

    @Volatile
    private var closed = false

    @Volatile
    var eventHandler: ((code: Int, params: LongArray) -> Unit)? = null

    @Volatile
    var cameraName: String = ""
        private set

    @Volatile
    var sessionOpen: Boolean = false
        private set

    lateinit var deviceInfo: PtpDeviceInfo
        private set

    val isConnected: Boolean get() = !closed && cmdSocket?.isConnected == true

    // ---------------------------------------------------------------- connect

    fun connect(guid: ByteArray) {
        require(guid.size == 16) { "GUID phải 16 byte" }
        log("kết nối tới $host:$port …")

        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(host, port), PtpIp.CONNECT_TIMEOUT_MS)
        s.soTimeout = PtpIp.TXN_TIMEOUT_MS
        cmdSocket = s
        cmdIn = s.getInputStream()
        cmdOut = s.getOutputStream()

        // --- Init_Command_Request: 16B GUID + WCHAR computername ---
        writePacket(
            PtpIp.PKT_INIT_COMMAND_REQUEST,
            payload {
                bytes(guid)
                ptpString(computerName)
            },
        )

        val (type, body) = readPacket(cmdIn)
        when (type) {
            PtpIp.PKT_INIT_COMMAND_ACK -> {
                val r = PtpReader(body.inputStream())
                connectionNumber = r.u32().toInt()
                val camGuid = r.bytes(16)
                cameraName = r.ptpString()
                log("Init_Command OK · connection=$connectionNumber · camera=\"$cameraName\" · guid=${camGuid.joinToString("") { b -> "%02x".format(b) }}")
            }

            PtpIp.PKT_INIT_FAIL -> {
                val reason = if (body.size >= 4) {
                    ByteBuffer.wrap(body, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                } else -1L
                throw PtpException("Camera từ chối Init (Init_Fail reason=0x%08X)".format(reason))
            }

            else -> throw PtpException("Gói không mong đợi khi Init_Command: type=$type")
        }

        // --- Event channel: mở socket thứ hai, Init_Event_Request ---
        val es = Socket()
        es.tcpNoDelay = true
        es.connect(InetSocketAddress(host, port), PtpIp.CONNECT_TIMEOUT_MS)
        es.soTimeout = 0 // chặn chờ event
        evtSocket = es
        evtIn = es.getInputStream()
        evtOut = es.getOutputStream()
        PtpWriter(evtOut).apply {
            flushPacket(
                buildPacket(
                    PtpIp.PKT_INIT_EVENT_REQUEST,
                    payload { u32(connectionNumber) },
                ),
                evtOut,
            )
        }
        val (etype, _) = readPacket(evtIn)
        if (etype != PtpIp.PKT_INIT_EVENT_ACK) {
            throw PtpException("Event channel thất bại (type=$etype)")
        }
        log("Init_Event OK")
        startEventLoop()
    }

    private fun startEventLoop() {
        eventThread = thread(isDaemon = true, name = "ptp-events") {
            try {
                while (!closed) {
                    val (type, body) = readPacket(evtIn)
                    when (type) {
                        PtpIp.PKT_EVENT -> {
                            val r = PtpReader(body.inputStream())
                            if (body.isEmpty()) continue
                            val code = r.u16()
                            val params = ArrayList<Long>()
                            while (body.size > 2 + params.size * 4) params.add(r.u32())
                            log("event ${PtpEvent.name(code)} ${params.joinToString()}")
                            eventHandler?.invoke(code, params.toLongArray())
                        }

                        PtpIp.PKT_PING -> flushPacket(buildPacket(PtpIp.PKT_PONG, ByteArray(0)), evtOut)
                        else -> log("event-channel: bỏ qua type=$type")
                    }
                }
            } catch (e: Exception) {
                if (!closed) log("event loop kết thúc: ${e.message}")
            }
        }
    }

    // ------------------------------------------------------------ transaction

    fun openSession(sessionId: Int = 1) {
        val res = transaction(PtpOp.OPEN_SESSION, longArrayOf(sessionId.toLong()))
        res.requireOk("OpenSession")
        sessionOpen = true
        log("OpenSession OK (id=$sessionId)")
    }

    fun closeSession() {
        if (!isConnected) return
        runCatching { transaction(PtpOp.CLOSE_SESSION, longArrayOf()).requireOk("CloseSession") }
        sessionOpen = false
    }

    fun readDeviceInfo(): PtpDeviceInfo {
        val data = transaction(PtpOp.GET_DEVICE_INFO, longArrayOf()).requireOk("GetDeviceInfo").data
        deviceInfo = PtpDeviceInfo.parse(data)
        return deviceInfo
    }

    fun getStorageIds(): IntArray {
        val res = transaction(PtpOp.GET_STORAGE_IDS, longArrayOf()).requireOk("GetStorageIDs")
        if (res.data.isNotEmpty()) return PtpReader(res.data.inputStream()).u32Array().map { it.toInt() }.toIntArray()
        return res.params.map { it.toInt() }.toIntArray()
    }

    fun getObjectHandles(storageId: Int, format: Int = 0, parent: Int = 0): LongArray {
        val res = transaction(
            PtpOp.GET_OBJECT_HANDLES,
            longArrayOf(storageId.toLong(), format.toLong(), parent.toLong()),
        ).requireOk("GetObjectHandles")
        if (res.data.isNotEmpty()) return PtpReader(res.data.inputStream()).u32Array()
        return res.params
    }

    fun getObjectInfo(handle: Long): PtpObjectInfo =
        PtpObjectInfo.parse(transaction(PtpOp.GET_OBJECT_INFO, longArrayOf(handle)).requireOk("GetObjectInfo").data)

    /**
     * Đọc một khối dữ liệu của object. Ưu tiên op mở rộng của Nikon (offset 64-bit),
     * fallback GetPartialObject chuẩn (offset 32-bit) nếu camera không hỗ trợ.
     */
    fun getPartialObject(handle: Long, offset: Long, maxBytes: Int): ByteArray {
        val ex = transaction(
            PtpOp.NIKON_GET_PARTIAL_OBJECT_EX,
            longArrayOf(handle, offset and 0xFFFFFFFFL, offset ushr 32, maxBytes.toLong(), 0L),
        )
        if (ex.ok) return ex.data
        if (ex.code != PtpRc.OPERATION_NOT_SUPPORTED && ex.code != PtpRc.INVALID_PARAMETER) {
            ex.requireOk("GetPartialObjectEx")
        }
        val std = transaction(
            PtpOp.GET_PARTIAL_OBJECT,
            longArrayOf(handle, offset and 0xFFFFFFFFL, maxBytes.toLong()),
        ).requireOk("GetPartialObject")
        return std.data
    }

    /**
     * Hỏi sự kiện bằng op riêng của Nikon (0x90C7). Trả về danh sách (eventCode, param)
     * hoặc rỗng nếu camera không hỗ trợ.
     */
    fun nikonGetEvents(): List<Pair<Int, Long>> {
        val res = runCatching { transaction(PtpOp.NIKON_GET_EVENT, longArrayOf()) }.getOrNull() ?: return emptyList()
        if (!res.ok) return emptyList()
        val data = res.data
        val events = ArrayList<Pair<Int, Long>>()
        val r = PtpReader(data.inputStream())
        var consumed = 0
        while (data.size - consumed >= 6) {
            val code = r.u16()
            val param = r.u32()
            consumed += 6
            if (code != 0) events.add(code to param)
        }
        return events
    }

    fun getDeviceProp(prop: Int): ByteArray =
        transaction(PtpOp.GET_DEVICE_PROP_VALUE, longArrayOf(prop.toLong())).requireOk("GetDeviceProp(0x%04X)".format(prop)).data

    fun transaction(op: Int, params: LongArray = longArrayOf(), dataOut: ByteArray? = null): PtpResult =
        synchronized(cmdLock) {
            if (closed) throw PtpException("Đã đóng kết nối")
            val txn = txnCounter.getAndIncrement().toLong()
            writePacket(
                PtpIp.PKT_CMD_REQUEST,
                payload {
                    u32(PtpIp.DATA_PHASE_NONE)
                    u16(op)
                    u32(txn)
                    params.forEach { u32(it) }
                },
            )
            if (dataOut != null) writeDataPhase(txn, dataOut)

            val collected = ByteArrayOutputStream()
            while (true) {
                val (type, body) = readPacket(cmdIn)
                when (type) {
                    PtpIp.PKT_CMD_RESPONSE -> {
                        val r = PtpReader(body.inputStream())
                        val code = r.u16()
                        val respTxn = r.u32()
                        val respParams = ArrayList<Long>()
                        while (body.size > 6 + respParams.size * 4) respParams.add(r.u32())
                        if (code != PtpRc.OK) log("op 0x%04X -> %s".format(op, PtpRc.name(code)))
                        return PtpResult(code, respTxn, respParams.toLongArray(), collected.toByteArray())
                    }

                    PtpIp.PKT_START_DATA -> {
                        val r = PtpReader(body.inputStream())
                        val dataTxn = r.u32()
                        val total = r.u32()
                        debugLog?.invoke("data-in txn=$dataTxn total=$total")
                    }

                    PtpIp.PKT_DATA, PtpIp.PKT_END_DATA -> {
                        val r = PtpReader(body.inputStream())
                        r.u32() // txn
                        val chunk = r.bytes(body.size - 4)
                        collected.write(chunk)
                    }

                    PtpIp.PKT_EVENT -> {
                        if (body.size >= 2) {
                            val r = PtpReader(body.inputStream())
                            val code = r.u16()
                            log("event (cmd channel) ${PtpEvent.name(code)}")
                            eventHandler?.invoke(code, longArrayOf())
                        }
                    }

                    PtpIp.PKT_PING -> flushPacket(buildPacket(PtpIp.PKT_PONG, ByteArray(0)), cmdOut)

                    else -> log("bỏ qua gói type=$type (len=${body.size + 8})")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw IllegalStateException()
        }

    private fun writeDataPhase(txn: Long, data: ByteArray) {
        val chunk = 256 * 1024
        val startPayload = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(txn.toInt()).putInt(data.size).array()
        writePacket(PtpIp.PKT_START_DATA, startPayload)
        var off = 0
        while (off < data.size) {
            val n = minOf(chunk, data.size - off)
            val last = off + n >= data.size
            val body = ByteBuffer.allocate(4 + n).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(txn.toInt()).put(data, off, n).array()
            writePacket(if (last) PtpIp.PKT_END_DATA else PtpIp.PKT_DATA, body)
            off += n
        }
    }

    // ------------------------------------------------------------------- io

    private fun payload(block: PtpWriter.() -> Unit): ByteArray {
        val bos = ByteArrayOutputStream()
        PtpWriter(bos).block()
        return bos.toByteArray()
    }

    private fun writePacket(type: Int, body: ByteArray) = flushPacket(buildPacket(type, body), cmdOut)

    private fun flushPacket(pkt: ByteArray, out: OutputStream) {
        synchronized(out) {
            out.write(pkt)
            out.flush()
        }
    }

    private fun readPacket(ins: InputStream): Pair<Int, ByteArray> {
        val r = PtpReader(ins)
        val len = r.u32()
        if (len < 8 || len > 64L * 1024 * 1024) throw EOFException("độ dài gói vô lý: $len")
        val type = r.u32().toInt()
        val body = r.bytes((len - 8).toInt())
        return type to body
    }

    override fun close() {
        closed = true
        runCatching { closeSession() }
        runCatching { evtSocket?.close() }
        runCatching { cmdSocket?.close() }
        eventThread = null
        log("đã đóng kết nối")
    }
}
