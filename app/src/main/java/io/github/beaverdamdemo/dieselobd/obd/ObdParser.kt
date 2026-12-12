package io.github.beaverdamdemo.dieselobd.obd

/**
 * Pure functions that turn ELM327 text responses into values.
 * No Android dependencies, so this is covered by JVM unit tests.
 */
object ObdParser {

    private val ERROR_MARKERS = listOf(
        "NO DATA", "UNABLE TO CONNECT", "CAN ERROR", "BUS ERROR", "BUS INIT", "BUFFER FULL",
        "STOPPED", "ERROR", "FB ERROR", "DATA ERROR", "LV RESET", "?",
    )

    /**
     * Splits a raw response (everything before the '>' prompt) into trimmed, non-empty lines,
     * dropping the echoed command and "SEARCHING..." noise.
     */
    fun cleanLines(raw: String, command: String): List<String> =
        raw.replace("\u0000", "")
            .split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.equals(command, ignoreCase = true) }
            .filterNot { it.startsWith("SEARCHING", ignoreCase = true) }

    /** True if the response contains no usable data (NO DATA, ?, errors...). */
    fun isError(lines: List<String>): Boolean =
        lines.isEmpty() || lines.all { line -> ERROR_MARKERS.any { line.uppercase().contains(it) } }

    fun isHex(s: String): Boolean = s.isNotEmpty() && s.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }

    fun hexToBytes(hex: String): IntArray? {
        val h = hex.filterNot { it.isWhitespace() }
        if (h.length % 2 != 0 || !isHex(h)) return null
        return IntArray(h.length / 2) { i -> h.substring(i * 2, i * 2 + 2).toInt(16) }
    }

    /**
     * Groups response lines into messages (one per ECU answer), handling ISO 15765 multi-frame
     * output where the ELM prints a byte-count line followed by "0:", "1:", ... lines.
     */
    fun messages(lines: List<String>): List<IntArray> {
        val result = mutableListOf<IntArray>()
        var frameData: StringBuilder? = null
        var expectedLen = -1
        fun flushFrames() {
            val fd = frameData ?: return
            hexToBytes(fd.toString())?.let { bytes ->
                result += if (expectedLen in 1..bytes.size) bytes.copyOf(expectedLen) else bytes
            }
            frameData = null
            expectedLen = -1
        }
        for (raw in lines) {
            val line = raw.replace(" ", "")
            val colon = line.indexOf(':')
            when {
                colon in 1..2 && isHex(line.substring(0, colon)) -> {
                    if (frameData == null) frameData = StringBuilder()
                    frameData!!.append(line.substring(colon + 1))
                }
                // Byte-count line that precedes a multi-frame message, e.g. "00E" or "014".
                line.length == 3 && isHex(line) -> {
                    flushFrames()
                    expectedLen = line.toInt(16)
                    frameData = StringBuilder()
                }
                else -> {
                    flushFrames()
                    hexToBytes(line)?.let { result += it }
                }
            }
        }
        flushFrames()
        return result
    }

    /** Returns the data bytes (A, B, ...) of a mode-01 answer for [pid], or null. */
    fun parseMode01(lines: List<String>, pid: Int): IntArray? {
        for (msg in messages(lines)) {
            if (msg.size >= 3 && msg[0] == 0x41 && msg[1] == pid) {
                return msg.copyOfRange(2, msg.size)
            }
        }
        return null
    }

    fun decodePid(lines: List<String>, pid: Pid): Double? {
        val data = parseMode01(lines, pid.code) ?: return null
        if (data.size < pid.bytes) return null
        // Multi-sensor PIDs decode to NaN when the sensor isn't fitted.
        return pid.decode(data).takeUnless { it.isNaN() || it.isInfinite() }
    }

    /**
     * Parses a "supported PIDs" bitmap (answer to 0100, 0120, 0140, ...).
     * Bit 7 of byte A is PID base+1, bit 0 of byte D is PID base+32.
     */
    fun parseSupported(lines: List<String>, base: Int): Set<Int> {
        val data = parseMode01(lines, base) ?: return emptySet()
        if (data.size < 4) return emptySet()
        val set = mutableSetOf<Int>()
        for (byteIdx in 0 until 4) {
            for (bit in 0 until 8) {
                if (data[byteIdx] and (0x80 shr bit) != 0) set += base + byteIdx * 8 + bit + 1
            }
        }
        return set
    }

    /** "12.6V" -> 12.6 */
    fun parseVoltage(lines: List<String>): Double? =
        lines.firstNotNullOfOrNull { it.uppercase().removeSuffix("V").trim().toDoubleOrNull() }

    /** Decodes the two DTC bytes into the usual text form, e.g. 0x04, 0x01 -> "P0401". */
    fun decodeDtc(b1: Int, b2: Int): String {
        val letter = "PCBU"[(b1 shr 6) and 0x03]
        val d1 = (b1 shr 4) and 0x03
        val d2 = b1 and 0x0F
        return "%c%d%X%02X".format(letter, d1, d2, b2)
    }

    /**
     * Parses the answer to mode 03 (stored), 07 (pending) or 0A (permanent) DTC requests.
     * On CAN the first byte after the mode is the number of codes; on older protocols it isn't.
     */
    fun parseDtcs(lines: List<String>, mode: Int, isCan: Boolean): List<String> {
        if (isError(lines)) return emptyList()
        val responseMode = 0x40 + mode
        val codes = linkedSetOf<String>()
        for (msg in messages(lines)) {
            if (msg.isEmpty() || msg[0] != responseMode) continue
            var i = if (isCan) 2 else 1
            val count = if (isCan && msg.size >= 2) msg[1] else Int.MAX_VALUE
            var found = 0
            while (i + 1 < msg.size && found < count) {
                val b1 = msg[i]
                val b2 = msg[i + 1]
                if (b1 != 0 || b2 != 0) {
                    codes += decodeDtc(b1, b2)
                    found++
                } else if (isCan) {
                    // Padding
                    break
                }
                i += 2
            }
        }
        return codes.toList()
    }

    /** Mode 01 PID 01: check-engine light (MIL) status and number of stored codes. */
    data class MonitorStatus(val milOn: Boolean, val dtcCount: Int)

    fun parseMonitorStatus(lines: List<String>): MonitorStatus? {
        val data = parseMode01(lines, 0x01) ?: return null
        return MonitorStatus(milOn = data[0] and 0x80 != 0, dtcCount = data[0] and 0x7F)
    }

    /** Diesel or petrol from the answer to 0101 (byte B bit 3 = compression ignition). */
    fun parseEngineType(lines: List<String>): EngineType {
        val data = parseMode01(lines, 0x01) ?: return EngineType.UNKNOWN
        if (data.size < 2) return EngineType.UNKNOWN
        return if (data[1] and 0x08 != 0) EngineType.DIESEL else EngineType.PETROL
    }

    /**
     * VIN from the answer to 0902: "49 02 <count>" then 17 ASCII characters, either as one
     * multi-frame CAN message or (older protocols) as several "49 02 <n> ..." lines.
     */
    fun parseVin(lines: List<String>): String? {
        val chars = StringBuilder()
        for (msg in messages(lines)) {
            if (msg.size < 4 || msg[0] != 0x49 || msg[1] != 0x02) continue
            for (b in msg.copyOfRange(3, msg.size)) {
                val c = b.toChar()
                if (c in '0'..'9' || c in 'A'..'Z') chars.append(c)
            }
        }
        return chars.toString().takeLast(17).takeIf { it.length == 17 }
    }

    /** Mode 02 (freeze frame) answer: 42 <pid> <frame> <data...>. Returns data bytes. */
    fun parseMode02(lines: List<String>, pid: Int): IntArray? {
        for (msg in messages(lines)) {
            if (msg.size >= 4 && msg[0] == 0x42 && msg[1] == pid) {
                return msg.copyOfRange(3, msg.size)
            }
        }
        return null
    }
}
