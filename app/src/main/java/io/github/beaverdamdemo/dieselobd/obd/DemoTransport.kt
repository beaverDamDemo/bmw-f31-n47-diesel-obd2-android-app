package io.github.beaverdamdemo.dieselobd.obd

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A fake ELM327 + 320d (N47) engine computer, so the whole app can be tried without a car.
 * Speaks the same text protocol as a real adapter, so it exercises the real parsing code.
 * With [petrol] it is a VW Polo 1.2 TSI instead: lambda, fuel trims and ignition timing,
 * no rail, EGR or DPF values.
 * With [older] it is a small petrol car from ~2004: K-line instead of CAN (slow), no VIN, no turbo,
 * no pedal sensor or air flow meter.
 */
class DemoTransport(petrol: Boolean = false, private val older: Boolean = false) : ObdTransport {
    private val petrol = petrol || older
    /** K-line only answers once the adapter searches for the protocol; the app tries CAN first. */
    private var canForced = false
    override val name: String = if (older) "Demo car (simulated older petrol car)" else if (petrol) "Demo car (simulated Polo 1.2 TSI)" else "Demo car (simulated 320d)"
    private val vin = if (petrol) "WVWZZZ6RZCDEMO001" else "WBA8K1100DEMO0000"

    private val out = LinkedBlockingQueue<ByteArray>()
    private val pending = StringBuilder()
    @Volatile private var closed = false
    private val startMs = System.currentTimeMillis()
    private var codesCleared = false

    // BMW extended addressing state (module scan).
    private var headers = false
    private var spaces = false
    private var bmwTarget: Int? = null
    /** Simulated BMW modules that answer; the others stay silent like an absent module. */
    private val bmwModules = setOf(0x10, 0x12, 0x18, 0x29, 0x40, 0x60)

    // Codes the simulated car has stored, as raw DTC bytes.
    private val storedDtcs = listOf(0x04 to 0x01, 0x24 to 0x63) // P0401, P2463
    private val pendingDtcs = listOf(0x02 to 0x99)               // P0299

    private val supported = if (older) setOf(
        0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11, 0x15, 0x1C,
    ) else if (petrol) setOf(
        0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x15, 0x1C, 0x20,
        0x33, 0x34, 0x3C, 0x40, 0x44, 0x46, 0x49, 0x4A,
    ) else setOf(
        0x01, 0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0F, 0x10, 0x11, 0x1C, 0x20,
        0x23, 0x2C, 0x33, 0x40, 0x46, 0x49, 0x4A, 0x5C, 0x5D, 0x5E, 0x60,
        0x61, 0x62, 0x6D, 0x70, 0x71, 0x7C, 0x80, 0xA2,
    )

    override fun connect() {
        Thread.sleep(300)
    }

    override fun write(data: ByteArray) {
        if (closed) throw java.io.IOException("closed")
        pending.append(String(data, Charsets.US_ASCII))
        while (true) {
            val idx = pending.indexOf("\r")
            if (idx < 0) break
            val cmd = pending.substring(0, idx).trim().uppercase().replace(" ", "")
            pending.delete(0, idx + 1)
            val response = respond(cmd)
            Thread.sleep(if (cmd.startsWith("AT")) 10L else if (older) 110L else 35L)
            out.put("$response\r\r>".toByteArray(Charsets.US_ASCII))
        }
    }

    override fun read(buffer: ByteArray): Int {
        while (!closed) {
            val chunk = out.poll(200, TimeUnit.MILLISECONDS) ?: continue
            val n = min(chunk.size, buffer.size)
            System.arraycopy(chunk, 0, buffer, 0, n)
            return n
        }
        return -1
    }

    override fun close() {
        closed = true
    }

    // ---------------- simulation ----------------

    private fun t(): Double = (System.currentTimeMillis() - startMs) / 1000.0

    /** Pedal 0..1: alternates between accelerating, cruising and coasting. */
    private fun pedal(): Double {
        val x = t() % 40.0
        return when {
            x < 8 -> 0.55 + 0.25 * sin(x)
            x < 25 -> 0.22 + 0.05 * sin(x * 0.7)
            x < 32 -> 0.0
            else -> 0.4
        }.coerceIn(0.0, 1.0)
    }

    private fun speedKmh(): Double = 50.0 + 40.0 * sin(2 * PI * t() / 80.0) + 10 * sin(t() / 5)

    private fun gearRatio(speed: Double): Double = when {
        speed < 18 -> 125.0
        speed < 35 -> 70.0
        speed < 55 -> 45.0
        speed < 75 -> 34.0
        speed < 100 -> 28.0
        else -> 23.0
    }

    private fun rpm(): Double {
        val s = max(speedKmh(), 0.0)
        // The small petrol engine is geared shorter and revs higher.
        return max(if (petrol) 700.0 else 800.0, s * gearRatio(s) * (if (older) 1.7 else if (petrol) 1.25 else 1.0))
    }

    // ---- Petrol mixture: lambda 1 in closed loop, rich at full load, no fuel when coasting.
    private fun fuelCut(p: Double) = p == 0.0 && rpm() > 1300
    private fun lambdaTarget(p: Double) = if (p > 0.75) 0.88 else 1.0
    private fun lambdaMeasured(p: Double) = if (fuelCut(p)) 1.99 else lambdaTarget(p) + 0.01 * sin(t() * 3)
    private fun fuelSystem(p: Double) = if (coolant() < 40) 1 else if (fuelCut(p) || p > 0.75) 4 else 2

    /** Two-byte lambda as in PIDs 0x24/0x34/0x44 (2/65536 per bit). */
    private fun lambdaBytes(l: Double) = (l * 32768).roundToInt().coerceIn(0, 65535).let { intArrayOf(it shr 8, it and 0xFF) }

    /** Warms up to ~450 °C; minutes 3–6 of every 10 simulate a DPF regeneration (~600 °C). */
    private fun dpfTemp(p: Double): Double {
        val normal = min(450.0, 150 + t() * 2 + p * 200)
        return if ((t() % 600.0) in 180.0..360.0) 600.0 + 20 * sin(t() / 7) else normal
    }

    private fun coolant(): Double = min(90.0, 20.0 + t() * 0.8)

    private fun respond(cmd: String): String {
        if (cmd.startsWith("AT")) return when {
            cmd == "ATH1" -> { headers = true; "OK" }
            cmd == "ATH0" -> { headers = false; "OK" }
            cmd == "ATS1" -> { spaces = true; "OK" }
            cmd == "ATS0" -> { spaces = false; "OK" }
            cmd == "ATCEA" -> { bmwTarget = null; "OK" }
            cmd.startsWith("ATCEA") -> { bmwTarget = cmd.removePrefix("ATCEA").toIntOrNull(16); "OK" }
            cmd == "ATZ" -> "\r\rELM327 v1.5"
            cmd == "ATRV" -> "%.1fV".format(13.8 + 0.3 * sin(t() / 7))
            cmd == "ATSP6" -> { canForced = true; "OK" }
            cmd == "ATSP0" -> { canForced = false; "OK" }
            cmd == "ATDPN" -> if (older) "A5" else "A6"
            cmd == "ATI" -> "ELM327 v1.5"
            else -> "OK"
        }
        if (!cmd.all { it.isDigit() || it in 'A'..'F' }) return "?"
        if (older && canForced) return "CAN ERROR"
        bmwTarget?.let { return bmwRespond(it, cmd) }

        val mode = cmd.take(2)
        return when (mode) {
            "01" -> mode01(cmd)
            "02" -> mode02(cmd)
            "03" -> dtcResponse(0x43, if (codesCleared) emptyList() else storedDtcs)
            "07" -> dtcResponse(0x47, if (codesCleared) emptyList() else pendingDtcs)
            "0A" -> dtcResponse(0x4A, emptyList())
            "09" -> if (cmd == "0902" && !older) vinResponse() else "NO DATA"
            "04" -> { codesCleared = true; "44" }
            else -> "NO DATA"
        }
    }

    /** Answers like a BMW module on CAN 0x600 + address (extended address F1 = tester). */
    private fun bmwRespond(target: Int, cmd: String): String {
        if (target !in bmwModules) return "NO DATA"
        val payload: List<Int> = when (cmd) {
            "3E00" -> listOf(0x7E, 0x00)
            "22F190" -> listOf(0x62, 0xF1, 0x90) + vin.map { it.code }
            "22F187" -> if (target == 0x60) listOf(0x7F, 0x22, 0x31) else listOf(0x62, 0xF1, 0x87) + "85%05d".format(target * 131).map { it.code }
            "22F18C" -> listOf(0x62, 0xF1, 0x8C, 0x00, 0x12, 0x34, target, 0x56)
            "22F189" -> listOf(0x62, 0xF1, 0x89) + "DEMO_1.0".map { it.code }
            else -> listOf(0x7F, cmd.take(2).toInt(16), 0x11)
        }
        // ISO-TP with extended addressing: F1 + PCI + up to 6 data bytes (first frame: 5).
        val frames = ArrayList<List<Int>>()
        if (payload.size <= 6) frames += listOf(payload.size) + payload
        else {
            frames += listOf(0x10 or (payload.size shr 8), payload.size and 0xFF) + payload.take(5)
            payload.drop(5).chunked(6).forEachIndexed { i, c -> frames += listOf(0x20 or ((i + 1) and 0x0F)) + c }
        }
        val sep = if (spaces) " " else ""
        return frames.joinToString("\r") { f ->
            val bytes = (listOf(0xF1) + f).joinToString(sep) { "%02X".format(it) }
            if (headers) "%03X".format(0x600 + target) + sep + bytes else bytes
        }
    }

    private fun hex(vararg bytes: Int) = bytes.joinToString("") { "%02X".format(it and 0xFF) }

    private fun bitmap(base: Int): IntArray {
        val b = IntArray(4)
        for (pid in base + 1..base + 32) {
            if (pid in supported) {
                val i = pid - base - 1
                b[i / 8] = b[i / 8] or (0x80 shr (i % 8))
            }
        }
        return b
    }

    private fun mode01(cmd: String): String {
        if (cmd.length < 4) return "?"
        val pid = cmd.substring(2, 4).toInt(16)
        // Like a real car: only the PIDs in the supported list answer (bitmaps always do).
        if (pid % 0x20 != 0 && pid !in supported) return "NO DATA"
        val p = pedal()
        val r = rpm()
        val load = (15 + p * 80).coerceIn(0.0, 100.0)
        val mapKpa = if (older) 30 + p * 68 else (100 + p * 120 * (r / 3000.0).coerceAtMost(1.0)).coerceAtMost(255.0)
        val data: IntArray = when (pid) {
            0x00, 0x20, 0x40, 0x60, 0x80, 0xA0 -> bitmap(pid)
            // Byte B bit 3: 1 = compression ignition (diesel), 0 = spark ignition (petrol).
            0x01 -> intArrayOf(if (codesCleared) 0x00 else 0x82, if (petrol) 0x07 else 0x0F, 0xE5, 0x00)
            0x03 -> intArrayOf(fuelSystem(p), 0)
            0x06 -> intArrayOf((128 + 128 * 0.03 * sin(t() / 2)).roundToInt())
            0x07 -> intArrayOf(131)
            0x0E -> intArrayOf(((if (fuelCut(p)) 0.0 else 30 - 22 * p) + 64).times(2).roundToInt())
            0x15 -> intArrayOf(((if (fuelCut(p)) 0.08 else 0.68 + 0.04 * sin(t())) * 200).roundToInt(), 0xFF)
            0x34 -> lambdaBytes(lambdaMeasured(p)) + intArrayOf(0x80, 0x00)
            0x3C -> ((min(400.0 + t() * 3, 450.0 + 300 * p) + 40) * 10).roundToInt().let { intArrayOf(it shr 8, it and 0xFF) }
            0x44 -> lambdaBytes(lambdaTarget(p))
            0x04 -> intArrayOf((load * 255 / 100).roundToInt())
            0x05 -> intArrayOf((coolant() + 40).roundToInt())
            0x0B -> intArrayOf(mapKpa.roundToInt())
            0x0C -> (r * 4).roundToInt().let { intArrayOf(it shr 8, it and 0xFF) }
            0x0D -> intArrayOf(speedKmh().roundToInt().coerceIn(0, 255))
            0x0F -> intArrayOf((28 + 40 + 5 * p).roundToInt())
            0x10 -> (if (petrol) r / 120 * 1.2 * 1.184 * (0.2 + 1.2 * p) else 8 + r / 40 + p * 110)
                .times(100).roundToInt().let { intArrayOf(it shr 8, it and 0xFF) }
            0x11 -> intArrayOf((p * 255).roundToInt())
            0x1C -> intArrayOf(0x06)
            0x23 -> ((300 + p * 1200) * 10).roundToInt().let { intArrayOf(it shr 8, it and 0xFF) } // kPa/10
            0x2C -> intArrayOf(((1 - p) * 0.4 * 255).roundToInt())
            0x33 -> intArrayOf(98)
            0x46 -> intArrayOf(12 + 40)
            // Like the real car: raw 37 (14.5 %) released, 204 (80 %) floored.
            0x49 -> intArrayOf((37 + p * (204 - 37)).roundToInt().coerceIn(37, 204))
            0x4A -> intArrayOf((37 + p * (204 - 37)).roundToInt().coerceIn(37, 204))
            0x5C -> intArrayOf((min(95.0, 15 + t() * 0.6) + 40).roundToInt())
            0x5E -> ((0.8 + p * 14) * 20).roundToInt().let { intArrayOf(it shr 8, it and 0xFF) }
            0x5D -> ((210 + 2 + p * 18) * 128).roundToInt().let { intArrayOf(it shr 8, it and 0xFF) }
            0x61 -> intArrayOf((125 + p * 90).roundToInt())
            0x62 -> intArrayOf((125 + p * 80).roundToInt())
            0x7C -> ((dpfTemp(p) + 40) * 10).roundToInt().let { intArrayOf(0x01, it shr 8, it and 0xFF, 0, 0) }
            0x6D -> {
                val cmd = ((300 + p * 1200) * 10).roundToInt()
                val act = (cmd * 0.98).roundToInt()
                intArrayOf(0x07, cmd shr 8, cmd and 0xFF, act shr 8, act and 0xFF, 30 + 40, 0, 0, 0, 0, 0)
            }
            0x70 -> {
                val target = (mapKpa * 32).roundToInt()
                val actual = (mapKpa * 0.97 * 32).roundToInt()
                intArrayOf(0x03, target shr 8, target and 0xFF, actual shr 8, actual and 0xFF, 0, 0, 0, 0)
            }
            0x71 -> intArrayOf(0x03, ((0.3 + p * 0.6) * 255).roundToInt(), ((0.32 + p * 0.58) * 255).roundToInt(), 0, 0)
            0xA2 -> ((3 + p * 45) * 32).roundToInt().let { intArrayOf(it shr 8, it and 0xFF) }
            else -> return "NO DATA"
        }
        return hex(0x41, pid, *data)
    }

    private fun mode02(cmd: String): String {
        if (cmd.length < 4 || codesCleared) return "NO DATA"
        val pid = cmd.substring(2, 4).toInt(16)
        val data = when (pid) {
            0x02 -> intArrayOf(0x04, 0x01)
            0x0C -> intArrayOf(0x1A, 0xF8)
            0x0D -> intArrayOf(72)
            0x04 -> intArrayOf(0x80)
            0x05 -> intArrayOf(126)
            0x0B -> intArrayOf(160)
            else -> return "NO DATA"
        }
        return hex(0x42, pid, 0x00, *data)
    }

    /** Mode 09 PID 02 as a CAN multi-frame answer: 49 02 01 + 17 VIN characters. */
    private fun vinResponse(): String {
        val bytes = listOf(0x49, 0x02, 0x01) + vin.map { it.code }
        val sb = StringBuilder("%03X".format(bytes.size))
        // Like a real ELM327: frame 0 carries 6 bytes, the following frames 7 each.
        (listOf(bytes.take(6)) + bytes.drop(6).chunked(7)).forEachIndexed { i, c ->
            sb.append("\r").append(i).append(':').append(hex(*c.toIntArray()))
        }
        return sb.toString()
    }

    /** Formats a CAN DTC answer, using multi-frame output when it doesn't fit in one frame. */
    private fun dtcResponse(responseMode: Int, dtcs: List<Pair<Int, Int>>): String {
        // Before CAN there is no count, and the three code slots are filled up with zeros.
        if (older) return hex(responseMode, *(dtcs.flatMap { listOf(it.first, it.second) } + List(6) { 0 }).take(6).toIntArray())
        val bytes = mutableListOf(responseMode, dtcs.size)
        dtcs.forEach { (a, b) -> bytes += a; bytes += b }
        if (bytes.size <= 7) return hex(*bytes.toIntArray())
        // Multi-frame: byte count line, then "0:" (6 bytes) and "n:" (7 bytes each) lines.
        val sb = StringBuilder("%03X".format(bytes.size))
        var i = 0
        var frame = 0
        while (i < bytes.size) {
            val take = if (frame == 0) 6 else 7
            val chunk = bytes.subList(i, min(i + take, bytes.size)).toMutableList()
            while (chunk.size < take) chunk += 0
            sb.append("\r").append(frame % 16).append(':').append(hex(*chunk.toIntArray()))
            i += take
            frame++
        }
        return sb.toString()
    }
}
