package io.github.beaverdamdemo.dieselobd.obd

data class DtcReport(
    val milOn: Boolean?,
    val reportedCount: Int?,
    val stored: List<String>,
    val pending: List<String>,
    val permanent: List<String>,
    /** True if the car rejected the permanent-codes request (mode 0A is not supported by all ECUs). */
    val permanentUnsupported: Boolean,
)

data class FreezeFrameValue(val label: String, val value: String)

/** Standard OBD2 fault code reading and clearing (modes 01/01, 02, 03, 04, 07, 0A). */
class Diagnostics(private val elm: Elm327) {

    suspend fun readCodes(): DtcReport {
        val status = elm.sendOrNull("0101", 2000)?.let { ObdParser.parseMonitorStatus(it) }
        val stored = elm.sendOrNull("03", 4000)?.let { ObdParser.parseDtcs(it, 0x03, elm.isCan) } ?: emptyList()
        val pending = elm.sendOrNull("07", 4000)?.let { ObdParser.parseDtcs(it, 0x07, elm.isCan) } ?: emptyList()
        val permLines = elm.sendOrNull("0A", 4000)
        val permanentUnsupported = permLines == null || permLines.any { it.contains("?") }
        val permanent = permLines?.let { ObdParser.parseDtcs(it, 0x0A, elm.isCan) } ?: emptyList()
        return DtcReport(
            milOn = status?.milOn,
            reportedCount = status?.dtcCount,
            stored = stored,
            pending = pending,
            permanent = permanent,
            permanentUnsupported = permanentUnsupported,
        )
    }

    /** Reads freeze frame 0 – a snapshot the engine computer saved when the first fault was set. */
    suspend fun readFreezeFrame(): List<FreezeFrameValue> {
        val out = mutableListOf<FreezeFrameValue>()
        elm.sendOrNull("020200", 2000)?.let { ObdParser.parseMode02(it, 0x02) }?.let { d ->
            if (d.size >= 2 && (d[0] != 0 || d[1] != 0)) {
                out += FreezeFrameValue("Caused by", ObdParser.decodeDtc(d[0], d[1]))
            }
        }
        if (out.isEmpty()) return emptyList() // No freeze frame stored.
        val pids = listOf(Pids.RPM, Pids.SPEED, Pids.LOAD, Pids.COOLANT, Pids.MAP, Pids.IAT, Pids.PEDAL, Pids.MAF, Pids.RAIL)
        for (pid in pids) {
            if (!elm.isSupported(pid)) continue
            val lines = elm.sendOrNull("02%02X00".format(pid.code), 2000) ?: continue
            val data = ObdParser.parseMode02(lines, pid.code) ?: continue
            if (data.size < pid.bytes) continue
            val v = pid.decode(data)
            out += FreezeFrameValue(pid.label, "%.${pid.decimals}f %s".format(v, pid.unit))
        }
        return out
    }

    /** Mode 04. Clears stored codes, freeze frame and readiness monitors. Returns true on success. */
    suspend fun clearCodes(): Boolean {
        val lines = elm.sendOrNull("04", 5000) ?: return false
        return ObdParser.messages(lines).any { it.isNotEmpty() && it[0] == 0x44 }
    }
}

object DtcDescriptions {

    fun describe(code: String): String {
        KNOWN[code]?.let { return it }
        if (code.length != 5) return "Unknown code"
        val system = when (code[0]) {
            'P' -> "Powertrain"
            'C' -> "Chassis"
            'B' -> "Body"
            else -> "Network"
        }
        // P1xxx and P30xx–P33xx (and x1xxx for other systems) are manufacturer specific.
        val manufacturer = code[1] == '1' || (code[0] == 'P' && code[1] == '3' && code[2] <= '3')
        return if (manufacturer) "$system – manufacturer specific (BMW) code, look it up online"
        else "$system – generic code, no description in app yet"
    }

    private val KNOWN = mapOf(
        // Fuel system
        "P0087" to "Fuel rail / system pressure too low",
        "P0088" to "Fuel rail / system pressure too high",
        "P0093" to "Fuel system leak detected – large leak",
        "P0190" to "Fuel rail pressure sensor A – circuit",
        "P0191" to "Fuel rail pressure sensor A – range / performance",
        "P0192" to "Fuel rail pressure sensor A – circuit low",
        "P0193" to "Fuel rail pressure sensor A – circuit high",
        "P0201" to "Injector circuit / open – cylinder 1",
        "P0202" to "Injector circuit / open – cylinder 2",
        "P0203" to "Injector circuit / open – cylinder 3",
        "P0204" to "Injector circuit / open – cylinder 4",
        "P0251" to "Injection pump fuel metering control A",
        // Air / MAF / MAP
        "P0100" to "Mass air flow (MAF) sensor A – circuit",
        "P0101" to "Mass air flow (MAF) sensor A – range / performance",
        "P0102" to "Mass air flow (MAF) sensor A – circuit low",
        "P0103" to "Mass air flow (MAF) sensor A – circuit high",
        "P0106" to "Manifold pressure / baro sensor – range / performance",
        "P0107" to "Manifold pressure / baro sensor – circuit low",
        "P0108" to "Manifold pressure / baro sensor – circuit high",
        "P0110" to "Intake air temperature sensor 1 – circuit",
        "P0112" to "Intake air temperature sensor 1 – circuit low",
        "P0113" to "Intake air temperature sensor 1 – circuit high",
        // Coolant
        "P0115" to "Engine coolant temperature sensor 1 – circuit",
        "P0116" to "Engine coolant temperature sensor 1 – range / performance",
        "P0117" to "Engine coolant temperature sensor 1 – circuit low",
        "P0118" to "Engine coolant temperature sensor 1 – circuit high",
        "P0128" to "Coolant temperature below thermostat regulating temperature (thermostat stuck open?)",
        "P0217" to "Engine coolant over temperature",
        // Turbo / boost
        "P0045" to "Turbo boost control A – circuit / open",
        "P0046" to "Turbo boost control A – circuit range / performance",
        "P0047" to "Turbo boost control A – circuit low",
        "P0048" to "Turbo boost control A – circuit high",
        "P0234" to "Turbo overboost condition",
        "P0236" to "Turbo boost sensor A – range / performance",
        "P0237" to "Turbo boost sensor A – circuit low",
        "P0238" to "Turbo boost sensor A – circuit high",
        "P0299" to "Turbo underboost condition (boost leak, turbo, actuator)",
        "P2263" to "Turbo boost system performance",
        // Crank / cam
        "P0016" to "Crankshaft / camshaft position correlation (bank 1 sensor A)",
        "P0335" to "Crankshaft position sensor A – circuit",
        "P0340" to "Camshaft position sensor A – circuit",
        // Glow plugs
        "P0380" to "Glow plug / heater circuit A",
        "P0381" to "Glow plug / heater indicator circuit",
        "P0670" to "Glow plug control module – circuit",
        "P0671" to "Glow plug circuit – cylinder 1",
        "P0672" to "Glow plug circuit – cylinder 2",
        "P0673" to "Glow plug circuit – cylinder 3",
        "P0674" to "Glow plug circuit – cylinder 4",
        "P0683" to "Glow plug control module to engine computer – communication",
        // EGR
        "P0400" to "EGR flow",
        "P0401" to "EGR flow insufficient (often carbon build-up / EGR valve)",
        "P0402" to "EGR flow excessive",
        "P0403" to "EGR control circuit",
        "P0404" to "EGR control circuit – range / performance",
        "P0405" to "EGR sensor A – circuit low",
        "P0406" to "EGR sensor A – circuit high",
        // Exhaust / DPF
        "P0420" to "Catalyst system efficiency below threshold (bank 1)",
        "P0470" to "Exhaust pressure sensor A – circuit",
        "P0544" to "Exhaust gas temperature sensor circuit (bank 1 sensor 1)",
        "P0545" to "Exhaust gas temperature sensor circuit low (bank 1 sensor 1)",
        "P0546" to "Exhaust gas temperature sensor circuit high (bank 1 sensor 1)",
        "P2080" to "Exhaust gas temperature sensor – range / performance (bank 1 sensor 1)",
        "P2002" to "Diesel particulate filter efficiency below threshold (bank 1)",
        "P242F" to "Diesel particulate filter restriction – ash accumulation",
        "P2452" to "DPF differential pressure sensor A – circuit",
        "P2453" to "DPF differential pressure sensor A – range / performance",
        "P2454" to "DPF differential pressure sensor A – circuit low",
        "P2455" to "DPF differential pressure sensor A – circuit high",
        "P2459" to "DPF regeneration frequency too high",
        "P2463" to "Diesel particulate filter restriction – soot accumulation",
        // Electrical / ECU
        "P0480" to "Cooling fan 1 – control circuit",
        "P0500" to "Vehicle speed sensor A",
        "P0560" to "System voltage",
        "P0562" to "System voltage low",
        "P0563" to "System voltage high",
        "P0600" to "Serial communication link",
        "P0606" to "Engine control module processor",
        "P0700" to "Transmission control system – fault stored in gearbox module",
    )
}
