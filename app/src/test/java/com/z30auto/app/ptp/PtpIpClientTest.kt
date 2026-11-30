package com.z30auto.app.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PtpIpClientTest {

    private val guid = ByteArray(16) { 0x42 }

    @Test
    fun `kết nối, mở session và đọc DeviceInfo từ camera giả`() {
        FakeCameraServer().use { fake ->
            fake.start()
            val logs = mutableListOf<String>()
            PtpIpClient(host = "127.0.0.1", port = fake.port, log = { logs += it }).use { client ->
                client.connect(guid)
                assertEquals("FAKE Z30", client.cameraName)

                client.openSession()
                assertTrue(client.sessionOpen)

                val info = client.readDeviceInfo()
                assertEquals("Z30", info.model)
                assertEquals("6001234", info.serialNumber)
                assertEquals("Nikon Corporation", info.manufacturer)
                assertTrue("phải báo hỗ trợ GetObjectHandles", info.supports(PtpOp.GET_OBJECT_HANDLES))
                assertTrue("phải báo hỗ trợ GetPartialObject", info.supports(PtpOp.GET_PARTIAL_OBJECT))
            }
            assertTrue(logs.any { it.contains("Init_Command OK") })
        }
    }

    @Test
    fun `đọc danh sách storage, handle và ObjectInfo`() {
        FakeCameraServer().use { fake ->
            fake.start()
            PtpIpClient(host = "127.0.0.1", port = fake.port).use { client ->
                client.connect(guid)
                client.openSession()
                client.readDeviceInfo()

                val storages = client.getStorageIds()
                assertEquals(1, storages.size)
                assertEquals(0x00010001, storages[0])

                val handles = client.getObjectHandles(storages[0])
                assertEquals(2, handles.size)

                val info = client.getObjectInfo(handles[1])
                assertEquals("DSC_0002.NEF", info.filename)
                assertTrue(info.isRaw)
                assertEquals(150_000L, info.size)
                assertEquals(6000L, info.imageWidth)
            }
        }
    }

    @Test
    fun `gói tin được mã hoá đúng little-endian và có length chính xác`() {
        val pkt = buildPacket(PtpIp.PKT_PING, ByteArray(0))
        assertEquals(8, pkt.size)
        assertEquals(8, pkt[0].toInt())
        assertEquals(13, pkt[4].toInt())

        val payload = PTPTestPayload.u16(0x2001) + PTPTestPayload.u32(7)
        val pkt2 = buildPacket(PtpIp.PKT_CMD_RESPONSE, payload)
        assertEquals(8 + 6, pkt2.size)
        assertEquals(0x01, pkt2[8].toInt()) // 0x2001 LE
        assertEquals(0x20, pkt2[9].toInt())
    }

    @Test
    fun `ptp string round-trip với UTF-16`() {
        val bos = java.io.ByteArrayOutputStream()
        PtpWriter(bos).ptpString("Z30")
        val read = PtpReader(bos.toByteArray().inputStream()).ptpString()
        assertEquals("Z30", read)
    }
}

private object PTPTestPayload {
    fun u16(v: Int) = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
    fun u32(v: Long) = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()
}
