package com.z30auto.app.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tên file trong thư viện ảnh: nhận ra bản Android tự đổi tên "(1)", "(2)". */
class MediaNamesTest {

    @Test
    fun `trùng tên chính xác`() {
        assertTrue(MediaNames.isSameName("DSC_0001.JPG", "DSC_0001.JPG"))
    }

    @Test
    fun `nhận ra bản tự đổi tên của Android`() {
        assertTrue(MediaNames.isSameName("DSC_0001 (1).JPG", "DSC_0001.JPG"))
        assertTrue(MediaNames.isSameName("DSC_0001 (12).JPG", "DSC_0001.JPG"))
        assertTrue(MediaNames.isSameName("DSC_0001(2).JPG", "DSC_0001.JPG"))
        assertTrue(MediaNames.isSameName("dsc_0001 (1).jpg", "DSC_0001.JPG"))
    }

    @Test
    fun `không nhầm file khác`() {
        assertFalse(MediaNames.isSameName("DSC_0002.JPG", "DSC_0001.JPG"))
        assertFalse(MediaNames.isSameName("DSC_0001.NEF", "DSC_0001.JPG"))
        assertFalse(MediaNames.isSameName("DSC_0001 (1)", "DSC_0001.JPG"))
        assertFalse(MediaNames.isSameName(null, "DSC_0001.JPG"))
        assertFalse(MediaNames.isSameName("X (1).JPG", "DSC_0001.JPG"))
    }
}
