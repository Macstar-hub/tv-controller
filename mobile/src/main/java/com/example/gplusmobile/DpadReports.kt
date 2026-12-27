package com.example.gplusmobile

internal enum class DpadKey(val keyboardUsage: Int) {
    UP(0x52), DOWN(0x51), LEFT(0x50), RIGHT(0x4f), OK(0x28),
}

internal object DpadReports {
    const val KEYBOARD = 1
    const val SYSTEM_CONTROL = 2
    const val MOUSE = 3
    private const val BOOT_MOUSE = 2

    // Boot Protocol has fixed IDs. ID 2 is System Control in Report Protocol.
    fun mouseReportId(bootMode: Boolean) = if (bootMode) BOOT_MOUSE else MOUSE

    // Keyboard, System Menu Select, and a relative mouse in separate report collections.
    val descriptor: ByteArray
        get() = intArrayOf(
            0x05, 0x01, 0x09, 0x06, 0xa1, 0x01, 0x85, KEYBOARD,
            0x05, 0x07, 0x19, 0xe0, 0x29, 0xe7, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x75, 0x08, 0x95, 0x01, 0x81, 0x01,
            0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x75, 0x01, 0x95, 0x05, 0x91, 0x02,
            0x75, 0x03, 0x95, 0x01, 0x91, 0x01,
            0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x15, 0x00, 0x25, 0x65,
            0x75, 0x08, 0x95, 0x06, 0x81, 0x00, 0xc0,
            0x05, 0x01, 0x09, 0x80, 0xa1, 0x01, 0x85, SYSTEM_CONTROL,
            0x09, 0x89, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x01, 0x81, 0x02,
            0x75, 0x07, 0x95, 0x01, 0x81, 0x01, 0xc0,
            // Generic Desktop Mouse, with a byte for buttons and signed relative X/Y.
            0x05, 0x01, 0x09, 0x02, 0xa1, 0x01, 0x85, MOUSE,
            0x09, 0x01, 0xa1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x03, 0x81, 0x02,
            0x75, 0x05, 0x95, 0x01, 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x15, 0x81, 0x25, 0x7f,
            0x75, 0x08, 0x95, 0x02, 0x81, 0x06, 0xc0, 0xc0,
        ).map(Int::toByte).toByteArray()

    data class Press(val reportId: Int, val down: ByteArray, val up: ByteArray)

    fun press(key: DpadKey, bootMode: Boolean): Press {
        val reportId = when {
            key == DpadKey.OK && !bootMode -> SYSTEM_CONTROL
            else -> KEYBOARD
        }
        val release = neutral(reportId)
        val press = release.copyOf()
        if (reportId == SYSTEM_CONTROL) press[0] = 1
        else press[2] = key.keyboardUsage.toByte()
        return Press(reportId, press, release)
    }

    fun keyboard(usage: Int, modifiers: Int = 0): Press {
        val release = neutral(KEYBOARD)
        val press = release.copyOf()
        press[0] = modifiers.toByte()
        press[2] = usage.toByte()
        return Press(KEYBOARD, press, release)
    }

    fun mouse(x: Int, y: Int, primaryDown: Boolean = false) = byteArrayOf(
        if (primaryDown) 1 else 0,
        x.coerceIn(-127, 127).toByte(),
        y.coerceIn(-127, 127).toByte(),
    )

    fun neutralInput(reportId: Int, bootMode: Boolean): ByteArray? = when {
        reportId == KEYBOARD -> neutral(KEYBOARD)
        reportId == mouseReportId(bootMode) -> mouse(0, 0)
        !bootMode && reportId == SYSTEM_CONTROL -> neutral(SYSTEM_CONTROL)
        else -> null
    }

    private fun neutral(reportId: Int): ByteArray = when (reportId) {
        SYSTEM_CONTROL -> ByteArray(1)
        else -> ByteArray(8)
    }
}
