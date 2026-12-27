package com.example.gplusmobile

/** USB HID keyboard usages for text committed by the phone's software keyboard. */
internal object KeyboardStrokes {
    private const val SHIFT = 0x02
    private const val CONTROL = 0x01

    fun forText(text: String): List<DpadReports.Press>? = text.map { forChar(it) ?: return null }

    fun backspaces(count: Int): List<DpadReports.Press> =
        List(count.coerceAtLeast(0)) { DpadReports.keyboard(0x2a) }

    fun selectAll(): DpadReports.Press = DpadReports.keyboard(0x04, CONTROL)

    fun enter(): DpadReports.Press = DpadReports.keyboard(0x28)

    private fun forChar(char: Char): DpadReports.Press? {
        val stroke = when (char) {
            in 'a'..'z' -> (0x04 + char.code - 'a'.code) to 0
            in 'A'..'Z' -> (0x04 + char.code - 'A'.code) to SHIFT
            in '1'..'9' -> (0x1e + char.code - '1'.code) to 0
            '0' -> 0x27 to 0
            '!' -> 0x1e to SHIFT
            '@' -> 0x1f to SHIFT
            '#' -> 0x20 to SHIFT
            '$' -> 0x21 to SHIFT
            '%' -> 0x22 to SHIFT
            '^' -> 0x23 to SHIFT
            '&' -> 0x24 to SHIFT
            '*' -> 0x25 to SHIFT
            '(' -> 0x26 to SHIFT
            ')' -> 0x27 to SHIFT
            ' ' -> 0x2c to 0
            '-' -> 0x2d to 0
            '_' -> 0x2d to SHIFT
            '=' -> 0x2e to 0
            '+' -> 0x2e to SHIFT
            '[' -> 0x2f to 0
            '{' -> 0x2f to SHIFT
            ']' -> 0x30 to 0
            '}' -> 0x30 to SHIFT
            '\\' -> 0x31 to 0
            '|' -> 0x31 to SHIFT
            ';' -> 0x33 to 0
            ':' -> 0x33 to SHIFT
            '\'' -> 0x34 to 0
            '"' -> 0x34 to SHIFT
            '`' -> 0x35 to 0
            '~' -> 0x35 to SHIFT
            ',' -> 0x36 to 0
            '<' -> 0x36 to SHIFT
            '.' -> 0x37 to 0
            '>' -> 0x37 to SHIFT
            '/' -> 0x38 to 0
            '?' -> 0x38 to SHIFT
            '\n' -> 0x28 to 0
            '\t' -> 0x2b to 0
            else -> return null
        }
        return DpadReports.keyboard(stroke.first, stroke.second)
    }
}
