package com.z30auto.app.sync

import com.z30auto.app.ptp.FakeCameraServer
import com.z30auto.app.ptp.PtpIpClient
import com.z30auto.app.store.FileLedger
import com.z30auto.app.store.ObjectSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

/** Resume khi tải dở, lọc loại file, và event Nikon (0x90C7). */
class ResumeAndFilterTest {

    private val guid = ByteArray(16) { 0x42 }

    private class TempDirSink(private val dir: File) : ObjectSink {
        override fun save(name: String, mime: String, expectedSize: Long, write: (OutputStream) -> Unit): Boolean {
            dir.mkdirs()
            val target = File(dir, name)
            target.outputStream().use { write(it) }
            return target.length() == expectedSize
        }
    }

    private fun connected(fake: FakeCameraServer): PtpIpClient {
        val client = PtpIpClient("127.0.0.1", fake.port)
        client.connect(guid)
        client.openSession()
        client.readDeviceInfo()
        return client
    }

    @Test
    fun `huy giua duong thi giu part file va lan sau chi tai phan con lai`() {
        val dir = Files.createTempDirectory("z30").toFile()
        val partDir = File(dir, "parts")
        val data = ByteArray(400_000) { (it % 251).toByte() }
        val files = listOf(FakeCameraServer.FakeFile("DSC_0100.JPG", 0x3801, data))

        FakeCameraServer(files = files).use { fake ->
            fake.start()
            connected(fake).use { client ->
                val ledger = FileLedger(dir)
                val sink = TempDirSink(dir)

                // lượt 1: huỷ sau khi tải được ~120 KB
                var cancelled = false
                val engine1 = PullEngine(
                    client = client, sink = sink, ledger = ledger, chunkSize = 40_000,
                    partDir = partDir,
                    onProgress = { _, done, _ -> if (done >= 120_000) cancelled = true },
                )
                engine1.syncOnce { cancelled }
                assertFalse("chưa xong thì chưa được ghi ledger", ledger.contains("DSC_0100.JPG", data.size.toLong()))
                val part = File(partDir, PullEngine.partName(files[0].let {
                    com.z30auto.app.ptp.PtpObjectInfo(
                        0x00010001, 0x3801, 0, it.size, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                        it.name, "", "",
                    )
                }))
                assertTrue("phải có part file", part.exists() && part.length() > 0)

                // lượt 2: chạy tiếp, không huỷ
                val servedBefore = fake.bytesServed["DSC_0100.JPG"] ?: 0
                val engine2 = PullEngine(
                    client = client, sink = sink, ledger = ledger, chunkSize = 40_000, partDir = partDir,
                )
                val stats = engine2.syncOnce()
                assertEquals(1, stats.saved)
                assertTrue("nội dung phải khớp gốc", data.contentEquals(File(dir, "DSC_0100.JPG").readBytes()))
                val servedAfter = fake.bytesServed["DSC_0100.JPG"] ?: 0
                assertTrue(
                    "lần 2 phải tải ít hơn tổng (resume), trước=$servedBefore sau=$servedAfter",
                    servedAfter - servedBefore < data.size,
                )
                assertFalse("part file phải bị xoá sau khi xong", part.exists())
            }
        }
    }

    @Test
    fun `loc chi JPG thi bo qua NEF`() {
        val dir = Files.createTempDirectory("z30").toFile()
        FakeCameraServer().use { fake ->
            fake.start()
            connected(fake).use { client ->
                val engine = PullEngine(
                    client = client,
                    sink = TempDirSink(dir),
                    ledger = FileLedger(dir),
                    chunkSize = 64 * 1024,
                    filter = SyncFilter(setOf(FileKind.JPEG)),
                )
                val stats = engine.syncOnce()
                assertEquals(1, stats.saved)
                assertEquals(1, stats.filtered)
                assertTrue(File(dir, "DSC_0001.JPG").exists())
                assertFalse(File(dir, "DSC_0002.NEF").exists())
            }
        }
    }

    @Test
    fun `gioi han dung luong thi bo qua file lon`() {
        val dir = Files.createTempDirectory("z30").toFile()
        FakeCameraServer().use { fake ->
            fake.start()
            connected(fake).use { client ->
                val engine = PullEngine(
                    client = client,
                    sink = TempDirSink(dir),
                    ledger = FileLedger(dir),
                    filter = SyncFilter(maxBytes = 200_000),
                )
                val stats = engine.syncOnce()
                assertEquals(1, stats.saved) // NEF 150 KB lọt, JPG 300 KB bị loại
                assertEquals(1, stats.filtered)
            }
        }
    }

    @Test
    fun `doc event Nikon qua op 0x90C7`() {
        FakeCameraServer().use { fake ->
            fake.queueEvent(0x4002, 42)
            fake.queueEvent(0x400C, 0)
            fake.start()
            connected(fake).use { client ->
                val events = client.nikonGetEvents()
                assertEquals(2, events.size)
                assertEquals(0x4002, events[0].first)
                assertEquals(42L, events[0].second)
                assertEquals(0x400C, events[1].first)
                assertTrue("hàng đợi phải rỗng ở lần sau", client.nikonGetEvents().isEmpty())
            }
        }
    }

    @Test
    fun `filter encode-decode giu nguyen cau hinh`() {
        val f = SyncFilter(setOf(FileKind.JPEG, FileKind.RAW), 5_000_000)
        val back = SyncFilter.decode(SyncFilter.encode(f))
        assertEquals(f, back)
        assertEquals(SyncFilter(), SyncFilter.decode(SyncFilter.encode(SyncFilter())))
        assertEquals(SyncFilter(), SyncFilter.decode(null))
    }
}
