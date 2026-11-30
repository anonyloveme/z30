package com.z30auto.app.ptp

/**
 * Hằng số PTP / PTP-IP (ISO 15740, CIPA DC-005) + phần riêng Nikon.
 * Nguồn: chuẩn công khai + digiCamControl (MIT) + quan sát từ AeroCam (chỉ facts).
 * Xem handoff.md §6 để biết bảng gói tin đầy đủ.
 */
object PtpIp {
    const val DEFAULT_PORT = 15740

    // ---- Container types (uint32 type trong header mỗi gói) ----
    const val PKT_INIT_COMMAND_REQUEST = 1
    const val PKT_INIT_COMMAND_ACK = 2
    const val PKT_INIT_EVENT_REQUEST = 3
    const val PKT_INIT_EVENT_ACK = 4
    const val PKT_INIT_FAIL = 5
    const val PKT_CMD_REQUEST = 6
    const val PKT_CMD_RESPONSE = 7
    const val PKT_EVENT = 8
    const val PKT_START_DATA = 9
    const val PKT_DATA = 10
    const val PKT_CANCEL = 11
    const val PKT_END_DATA = 12
    const val PKT_PING = 13
    const val PKT_PONG = 14

    /** dataPhaseInfo = 1: không có data phase (0/2/3 dùng khi có data in/out). */
    const val DATA_PHASE_NONE = 1

    const val TXN_TIMEOUT_MS = 8_000
    const val CONNECT_TIMEOUT_MS = 6_000
}

object PtpOp {
    const val GET_DEVICE_INFO = 0x1001
    const val OPEN_SESSION = 0x1002
    const val CLOSE_SESSION = 0x1003
    const val GET_STORAGE_IDS = 0x1004
    const val GET_STORAGE_INFO = 0x1005
    const val GET_NUM_OBJECTS = 0x1006
    const val GET_OBJECT_HANDLES = 0x1007
    const val GET_OBJECT_INFO = 0x1008
    const val GET_OBJECT = 0x1009
    const val GET_THUMB = 0x100A
    const val DELETE_OBJECT = 0x100B
    const val GET_DEVICE_PROP_VALUE = 0x1015
    const val GET_PARTIAL_OBJECT = 0x101B

    // ---- Nikon private ----
    const val NIKON_GET_LARGE_THUMB = 0x90C4
    const val NIKON_GET_EVENT = 0x90C7
    const val NIKON_DEVICE_READY = 0x90C8
    const val NIKON_GET_PARTIAL_OBJECT_EX = 0x95C1 // tên theo AeroCam; cần xác nhận trên máy thật
    const val NIKON_START_LIVEVIEW = 0x9201
    const val NIKON_END_LIVEVIEW = 0x9202
    const val NIKON_GET_LIVEVIEW_IMAGE = 0x9203
    const val NIKON_MF_DRIVE = 0x9204
    const val NIKON_CHANGE_AF_AREA = 0x9205
    const val NIKON_INITIATE_CAPTURE_REC_IN_MEDIA = 0x9207
    const val NIKON_START_MOVIE_REC = 0x920A
    const val NIKON_END_MOVIE_REC = 0x920B
}

object PtpRc {
    const val OK = 0x2001
    const val GENERAL_ERROR = 0x2002
    const val SESSION_NOT_OPEN = 0x2003
    const val INVALID_TRANSACTION_ID = 0x2004
    const val OPERATION_NOT_SUPPORTED = 0x2005
    const val INVALID_PARAMETER = 0x201D
    const val DEVICE_BUSY = 0x2019
    const val STORE_NOT_AVAILABLE = 0x2013
    const val INVALID_OBJECT_HANDLE = 0x2019
    const val ACCESS_DENIED = 0x200F
    const val NO_THUMBNAIL_PRESENT = 0x2011

    fun name(code: Int): String = when (code) {
        OK -> "OK"
        GENERAL_ERROR -> "GeneralError"
        SESSION_NOT_OPEN -> "SessionNotOpen"
        INVALID_TRANSACTION_ID -> "InvalidTransactionId"
        OPERATION_NOT_SUPPORTED -> "OperationNotSupported"
        INVALID_PARAMETER -> "InvalidParameter"
        DEVICE_BUSY -> "DeviceBusy"
        STORE_NOT_AVAILABLE -> "StoreNotAvailable"
        ACCESS_DENIED -> "AccessDenied"
        NO_THUMBNAIL_PRESENT -> "NoThumbnailPresent"
        else -> "0x%04X".format(code)
    }
}

object PtpEvent {
    const val OBJECT_ADDED = 0x4002
    const val OBJECT_REMOVED = 0x4003
    const val DEVICE_PROP_CHANGED = 0x4006
    const val STORE_ADDED = 0x400C
    const val STORE_REMOVED = 0x400D
    const val CAPTURE_COMPLETE = 0x400D // không dùng; Nikon báo qua 0xC0xx/NikonGetEvent

    fun name(code: Int): String = when (code) {
        OBJECT_ADDED -> "ObjectAdded"
        OBJECT_REMOVED -> "ObjectRemoved"
        DEVICE_PROP_CHANGED -> "DevicePropChanged"
        STORE_ADDED -> "StoreAdded"
        STORE_REMOVED -> "StoreRemoved"
        else -> "0x%04X".format(code)
    }
}

object PtpProp {
    const val BATTERY_LEVEL = 0x5001
    const val IMAGE_SIZE = 0x5003
    const val FNUMBER = 0x5007
    const val EXPOSURE_INDEX = 0x500F
    const val EXPOSURE_INDEX_EX = 0xD0B4
}

object PtpFormat {
    const val UNDEFINED = 0x3000
    const val ASSOCIATION = 0x3001
    const val EXIF_JPEG = 0x3801
    const val TIFF = 0x380D
    const val HEIF = 0x3811
}
