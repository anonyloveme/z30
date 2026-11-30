package com.z30auto.app.store

/** So sánh tên file trong thư viện ảnh (thuần Kotlin → test được). */
object MediaNames {

    /**
     * Android tự đổi tên khi trùng: "DSC_0001.JPG" → "DSC_0001 (1).JPG".
     * Hàm này coi hai tên đó là cùng một ảnh (để dọn bản cũ trước khi ghi bản mới).
     */
    fun isSameName(display: String?, wanted: String): Boolean {
        if (display == null) return false
        if (display == wanted) return true
        val base = wanted.substringBeforeLast('.')
        val ext = wanted.substringAfterLast('.', "")
        val gotBase = display.substringBeforeLast('.')
        val gotExt = display.substringAfterLast('.', "")
        if (!gotExt.equals(ext, ignoreCase = true)) return false
        val cleaned = gotBase.replace(Regex("""\s*\(\d+\)$"""), "")
        return cleaned.equals(base, ignoreCase = true)
    }
}
