package com.z30auto.app.ptp

/** Dataset DeviceInfo (PTP §13.1). */
data class PtpDeviceInfo(
    val standardVersion: Int,
    val vendorExtensionId: Long,
    val vendorExtensionVersion: Int,
    val vendorExtensionDesc: String,
    val functionalMode: Int,
    val operationsSupported: Set<Int>,
    val eventsSupported: Set<Int>,
    val devicePropertiesSupported: Set<Int>,
    val captureFormats: Set<Int>,
    val imageFormats: Set<Int>,
    val manufacturer: String,
    val model: String,
    val deviceVersion: String,
    val serialNumber: String,
) {
    fun supports(op: Int) = operationsSupported.contains(op)

    companion object {
        fun parse(data: ByteArray): PtpDeviceInfo {
            val r = PtpReader(data.inputStream())
            val std = r.u16()
            val vendorId = r.u32()
            val vendorVer = r.u16()
            val vendorDesc = r.ptpString()
            val funcMode = r.u16()
            val ops = r.u16Array().map { it }.toSet()
            val events = r.u16Array().toSet()
            val props = r.u16Array().toSet()
            val capture = r.u16Array().toSet()
            val image = r.u16Array().toSet()
            val manuf = r.ptpString()
            val model = r.ptpString()
            val devVer = r.ptpString()
            val serial = r.ptpString()
            return PtpDeviceInfo(
                std, vendorId, vendorVer, vendorDesc, funcMode,
                ops, events, props, capture, image,
                manuf, model, devVer, serial,
            )
        }
    }
}

/** Dataset ObjectInfo (PTP §13.4). */
data class PtpObjectInfo(
    val storageId: Long,
    val format: Int,
    val protectionStatus: Int,
    val size: Long,
    val thumbFormat: Int,
    val thumbSize: Long,
    val thumbWidth: Long,
    val thumbHeight: Long,
    val imageWidth: Long,
    val imageHeight: Long,
    val bitDepth: Long,
    val parentObject: Long,
    val associationType: Int,
    val sequenceNumber: Long,
    val filename: String,
    val captureDate: String,
    val modificationDate: String,
) {
    val isFolder: Boolean get() = associationType == 0x0001

    val ext: String
        get() = filename.substringAfterLast('.', "").uppercase()

    val isVideo: Boolean get() = ext in setOf("MOV", "MP4")

    val isRaw: Boolean get() = ext in setOf("NEF", "NRW")

    val isJpeg: Boolean get() = ext in setOf("JPG", "JPEG", "HEIF", "HIF")

    companion object {
        fun parse(data: ByteArray): PtpObjectInfo {
            val r = PtpReader(data.inputStream())
            val storageId = r.u32()
            val format = r.u16()
            val protection = r.u16()
            val size = r.u32()
            val thumbFormat = r.u16()
            val thumbSize = r.u32()
            val thumbW = r.u32()
            val thumbH = r.u32()
            val imgW = r.u32()
            val imgH = r.u32()
            val bitDepth = r.u32()
            val parent = r.u32()
            val assocType = r.u16()
            r.u32() // associationDesc
            val seq = r.u32()
            val filename = r.ptpString()
            val captureDate = r.ptpString()
            val modDate = r.ptpString()
            r.ptpString() // keywords
            return PtpObjectInfo(
                storageId, format, protection, size,
                thumbFormat, thumbSize, thumbW, thumbH, imgW, imgH, bitDepth,
                parent, assocType, seq, filename, captureDate, modDate,
            )
        }
    }
}
