package io.github.beaverdamdemo.dieselobd.obd

/** A BMW control unit and its diagnostic address on F-series cars (F30/F31). */
data class BmwModule(val address: Int, val short: String, val name: String) {
    val hex: String get() = "%02X".format(address)
}

/** What one module answered. [answered] = it replied at all (even "not supported" counts). */
data class BmwModuleResult(
    val module: BmwModule,
    val answered: Boolean,
    /** Decoded identification, e.g. "VIN" to "WBA…", "Part number" to "8 512 345". */
    val info: List<Pair<String, String>>,
)

/**
 * Asks the main BMW control units to identify themselves, through BMW's diagnostic addressing
 * (CAN 0x6F1 + target address, answers on 0x600 + address).
 *
 * READ-ONLY BY CONSTRUCTION: every message to the car goes through [BmwReadOnly.require], which
 * only lets through "are you there" (3E 00) and "read data by identifier" (22 xx xx). No session
 * changes, no security access, no writing, no routines, no resets, no clearing.
 *
 * Results only say which modules are reachable with this adapter; they change nothing in the car.
 */
class BmwModuleScanner(
    private val elm: Elm327,
    /** Every command and its answer, for the terminal and the diagnostic report. */
    private val log: (String, List<String>) -> Unit = { _, _ -> },
) {
    companion object {
        /** Usual F30/F31 addresses. A module that doesn't answer may be absent or unreachable. */
        val MODULES = listOf(
            BmwModule(0x12, "DDE", "Engine (diesel electronics)"),
            BmwModule(0x18, "EGS", "Automatic gearbox"),
            BmwModule(0x10, "ZGW", "Central gateway"),
            BmwModule(0x40, "FEM", "Front electronics (body, keys, lights)"),
            BmwModule(0x60, "KOMBI", "Instrument cluster"),
            BmwModule(0x29, "DSC", "Stability control / ABS"),
            BmwModule(0x30, "EPS", "Electric power steering"),
            BmwModule(0x01, "ACSM", "Airbag / crash safety"),
            BmwModule(0x78, "IHKA", "Climate control"),
            BmwModule(0x63, "HU", "Head unit (radio / navigation)"),
        )

        /** Identification reads (UDS standard data identifiers). */
        val IDS = listOf(
            0xF190 to "VIN",
            0xF187 to "Part number",
            0xF18C to "Serial number",
            0xF189 to "Software version",
        )

        private val SETUP = listOf("ATH1", "ATS1", "ATSH6F1", "ATFCSH6F1", "ATFCSM1")
        /** Puts the adapter back the way the normal polling expects it. */
        private val RESTORE = listOf("ATFCSM0", "ATCRA", "ATCEA", "ATSH7DF", "ATS0", "ATH0")
    }

    /** Thrown when the adapter can't do BMW's extended addressing (the scan is then pointless). */
    class NotSupportedException(message: String) : ObdException(message)

    suspend fun scan(progress: (String) -> Unit = {}): List<BmwModuleResult> {
        val results = ArrayList<BmwModuleResult>()
        try {
            for (cmd in SETUP) adapter(cmd)
            if (adapter("ATCEA12").any { it.trim() == "?" }) {
                throw NotSupportedException("This adapter does not support BMW extended addressing (ATCEA).")
            }
            MODULES.forEachIndexed { i, m ->
                progress("Asking ${m.short} (${i + 1}/${MODULES.size})…")
                results += scanOne(m)
            }
        } finally {
            for (cmd in RESTORE) runCatching { adapter(cmd) }
        }
        return results
    }

    private suspend fun scanOne(m: BmwModule): BmwModuleResult {
        adapter("ATCEA${m.hex}")
        adapter("ATCRA6${m.hex}")
        adapter("ATFCSD${m.hex}300000") // flow control for long answers, with the extended address
        val ping = car(m, "3E00")
        var answered = ping != null
        val info = ArrayList<Pair<String, String>>()
        for ((id, label) in IDS) {
            // A silent module gets one more try with the VIN read, then we move on.
            if (!answered && id != 0xF190) break
            val reply = car(m, "22%04X".format(id)) ?: continue
            answered = true
            BmwUds.decodeRead(reply, id)?.let { info += label to it }
        }
        return BmwModuleResult(m, answered, info)
    }

    /** Adapter setting (AT command: talks only to the ELM327 itself). */
    private suspend fun adapter(cmd: String): List<String> {
        require(cmd.startsWith("AT")) { "not an adapter command: $cmd" }
        val r = elm.sendOrNull(cmd, 1500) ?: listOf("<timeout>")
        log("> $cmd", r)
        return r
    }

    /** Message to a car module: guarded, then decoded. Null = no (usable) answer. */
    private suspend fun car(m: BmwModule, request: String): IntArray? {
        BmwReadOnly.require(request)
        val r = elm.sendOrNull(request, 1200) ?: listOf("<timeout>")
        log("> [${m.short} ${m.hex}] $request", r)
        return BmwUds.reassemble(r, m.address)
    }
}

/** The read-only guard. Kept separate (and unit-tested) so it can't be bypassed by accident. */
object BmwReadOnly {
    /** UDS services the app may send to BMW modules: Read Data By Identifier, Tester Present. */
    private val ALLOWED = setOf(0x22, 0x3E)

    fun isAllowed(request: String): Boolean {
        val b = ObdParser.hexToBytes(request) ?: return false
        if (b.isEmpty() || b[0] !in ALLOWED) return false
        return when (b[0]) {
            0x3E -> b.size == 2 && (b[1] == 0x00 || b[1] == 0x80)
            0x22 -> b.size >= 3 && (b.size - 1) % 2 == 0 // one or more 2-byte identifiers, nothing else
            else -> false
        }
    }

    fun require(request: String) {
        check(isAllowed(request)) { "Refused to send '$request' to a BMW module: only read-only requests are allowed." }
    }
}

/** ISO-TP reassembly and decoding for BMW extended-address answers (headers + spaces on). */
object BmwUds {
    /**
     * Joins the frames from module [address] ("6xx F1 PCI data…") into one UDS payload.
     * Returns null for no answer, a timeout or a broken multi-frame answer.
     */
    fun reassemble(lines: List<String>, address: Int): IntArray? {
        val header = "%03X".format(0x600 + address)
        val frames = lines.mapNotNull { line ->
            val tokens = line.trim().split(Regex("\\s+"))
            if (tokens.size < 3 || !tokens[0].equals(header, ignoreCase = true)) return@mapNotNull null
            // Some adapters print the frame length (one digit) after the header (ATD1).
            val rest = tokens.drop(1).let { if (it.first().length == 1) it.drop(1) else it }
            val bytes = rest.map { if (it.length == 2) it.toIntOrNull(16) ?: return@mapNotNull null else return@mapNotNull null }
            // Usually bytes[0] = extended address F1 (= us), then PCI and data. Some adapters drop
            // the address byte; a PCI byte is never F1 (its high nibble is 0–3), so both are safe.
            when {
                bytes.isEmpty() -> null
                bytes[0] == 0xF1 -> bytes.drop(1).takeIf { it.isNotEmpty() }
                else -> bytes
            }
        }
        if (frames.isEmpty()) return null
        val first = frames[0]
        return when (first[0] shr 4) {
            0 -> { // single frame
                val len = first[0] and 0x0F
                if (len == 0 || first.size - 1 < len) null else first.subList(1, 1 + len).toIntArray()
            }
            1 -> { // first frame + consecutive frames
                if (first.size < 2) return null
                val len = ((first[0] and 0x0F) shl 8) or first[1]
                val data = ArrayList(first.drop(2))
                var expected = 1
                for (f in frames.drop(1)) {
                    if (f[0] shr 4 != 2 || (f[0] and 0x0F) != expected) return null
                    data += f.drop(1)
                    expected = (expected + 1) and 0x0F
                }
                if (data.size < len) null else data.subList(0, len).toIntArray()
            }
            else -> null
        }
    }

    /** "62 F1 90 …" → the value as text; "7F 22 31" → "not available (…)"; else null. */
    fun decodeRead(payload: IntArray, id: Int): String? {
        if (payload.size >= 3 && payload[0] == 0x7F) return "not available (${nrc(payload[2])})"
        if (payload.size < 4 || payload[0] != 0x62 || ((payload[1] shl 8) or payload[2]) != id) return null
        val data = payload.drop(3)
        val printable = data.all { it in 0x20..0x7E || it == 0 }
        return if (printable) data.filter { it != 0 }.joinToString("") { it.toChar().toString() }.trim()
        else data.joinToString(" ") { "%02X".format(it) }
    }

    private fun nrc(code: Int) = when (code) {
        0x11 -> "service not supported"
        0x12 -> "sub-function not supported"
        0x13 -> "wrong length"
        0x22 -> "conditions not correct"
        0x31 -> "identifier not supported"
        0x33 -> "security access needed"
        0x78 -> "busy"
        0x7F -> "not in this session"
        else -> "code %02X".format(code)
    }

    /** Text for the report / UI: one block per module. */
    fun summary(results: List<BmwModuleResult>): String = buildString {
        val n = results.count { it.answered }
        appendLine("$n of ${results.size} modules answered.")
        for (r in results) {
            appendLine("%-6s %s  %-38s %s".format(r.module.short, r.module.hex, r.module.name, if (r.answered) "answers" else "no answer"))
            for ((k, v) in r.info) appendLine("         $k: $v")
        }
    }.trimEnd()
}
