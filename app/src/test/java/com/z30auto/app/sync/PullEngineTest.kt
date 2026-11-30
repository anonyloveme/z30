package com.z30auto.app.sync

import com.z30auto.app.ptp.FakeCameraServer
import com.z30auto.app.ptp.PtpIpClient
import com.z30auto.app.store.FileLedger
import com.z30auto.app.store.ObjectSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

class PullEngineTest {

    private val guid = ByteArray(16) { 0x42 }

    /** Ghi xuống thư mục tạm — thay cho MediaStore trên JVM. */
    private class TempDirSink(private val dir: File) : ObjectSink {
        override fun save(name: String, mime: String, expectedSize: Long, write: (OutputStream) -> Unit): Boolean {
            dir.mkdirs()
            val target = File(dir, name)
            target.outputStream().use { write(it) }
            return target.length() == expectedSize
        }
    }

    @Test
    fun `tải toàn bộ file mới và ghi đủ số byte`() {
        val dir = Files.createTempDirectory("z30auto").toFile()
        val files = FakeCameraServer.defaultFiles()

        FakeCameraServer(files = files).use { fake ->
            fake.start()
            PtpIpClient("127.0.0.1", fake.port).use { client ->
                client.connect(guid)
                client.openSession()
                client.readDeviceInfo()

                val engine = PullEngine(
                    client = client,
                    sink = TempDirSink(dir),
                    ledger = FileLedger(dir),
                    chunkSize = 64 * 1024,
                )
                val stats = engine.syncOnce()
                assertEquals(2, stats.saved)
                assertEquals(0, stats.failed)

                files.forEach { f ->
                    val out = File(dir, f.name)
                    assertTrue("thiếu ${f.name}", out.exists())
                    assertEquals("sai kích thước ${f.name}", f.content.size.toLong(), out.length())
                    assertTrue("nội dung sai ${f.name}", f.content.contentEquals(out.readBytes()))
                }
            }
        }
    }

    @Test
    fun `lượt thứ hai không tải lại file đã có`() {
        val dir = Files.createTempDirectory("z30auto").toFile()
        FakeCameraServer().use { fake ->
            fake.start()
            PtpIpClient("127.0.0.1", fake.port).use { client ->
                client.connect(guid)
                client.openSession()
                client.readDeviceInfo()

                val ledger = FileLedger(dir)
                val sink = TempDirSink(dir)
                PullEngine(client, sink, ledger, 32 * 1024).syncOnce()
                assertEquals(2, ledger.count())

                val second = PullEngine(client, sink, ledger, 32 * 1024).syncOnce()
                assertEquals(0, second.saved)
                assertEquals(2, second.skipped)
            }
        }
    }

    @Test
    fun `chunk nhỏ vẫn ghép đúng nội dung`() {
        val dir = Files.createTempDirectory("z30auto").toFile()
        val data = ByteArray(5_000) { (it % 251).toByte() }
        val files = listOf(FakeCameraServer.FakeFile("DSC_9999.JPG", 0x3801, data))
        FakeCameraServer(files = files).use { fake ->
            fake.start()
            PtpIpClient("127.0.0.1", fake.port).use { client ->
                client.connect(guid)
                client.openSession()
                client.readDeviceInfo()
                val engine = PullEngine(client, TempDirSink(dir), FileLedger(dir), chunkSize = 1000)
                val stats = engine.syncOnce()
                assertEquals(1, stats.saved)
                assertTrue(data.contentEquals(File(dir, "DSC_9999.JPG").readBytes()))
            }
        }
    }
}
