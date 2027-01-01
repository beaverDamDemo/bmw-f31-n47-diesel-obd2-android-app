package io.github.beaverdamdemo.dieselobd.obd

/**
 * How often a PID is polled relative to the main polling cycle.
 * FAST = every cycle, MEDIUM = every 2nd cycle, SLOW = every 10th cycle.
 */
enum class PollRate(val every: Int) { FAST(1), MEDIUM(2), SLOW(10), RARE(50) }

/**
 * One standard OBD2 mode-01 parameter.
 *
 * @param key stable id, also used as the database column name and CSV header
 * @param code the mode-01 PID number
 * @param bytes number of data bytes the ECU returns
 * @param decode converts the data bytes (A, B, ...) to a value in [unit]
 */
class Pid(
    val key: String,
    val code: Int,
    val label: String,
    val unit: String,
    val bytes: Int,
    val decimals: Int,
    val rate: PollRate,
    val decode: (IntArray) -> Double,
) {
    /** Request string, e.g. "010C". */
    val request: String = "01%02X".format(code)
}

object Pids {
    /**
     * The pedal sensors report a raw position of ~14.5 % when released and ~80 % when floored
     * (measured on the F31: exactly 14.51 and 80.00). Shown and recorded as 0–100 % of pedal travel.
     */
    const val PEDAL_RAW_RELEASED = 14.5
    const val PEDAL_RAW_FLOORED = 80.0

    fun pedalTravel(raw: Double): Double =
        ((raw - PEDAL_RAW_RELEASED) / (PEDAL_RAW_FLOORED - PEDAL_RAW_RELEASED) * 100.0).coerceIn(0.0, 100.0)

    // Fast: what you need to see how the car is being driven right now.
    val RPM = Pid("rpm", 0x0C, "RPM", "rpm", 2, 0, PollRate.FAST) { (it[0] * 256 + it[1]) / 4.0 }
    val SPEED = Pid("speed", 0x0D, "Speed", "km/h", 1, 0, PollRate.FAST) { it[0].toDouble() }
    /** Accelerator pedal position D. On a diesel this is the "throttle" that reflects your foot. */
    val PEDAL = Pid("pedal", 0x49, "Pedal", "%", 1, 0, PollRate.FAST) { pedalTravel(it[0] * 100.0 / 255.0) }
    val LOAD = Pid("load", 0x04, "Load", "%", 1, 0, PollRate.FAST) { it[0] * 100.0 / 255.0 }
    /** Intake manifold absolute pressure (bar, absolute). Boost = MAP - BARO. */
    val MAP = Pid("map", 0x0B, "MAP", "bar", 1, 2, PollRate.FAST) { it[0] / 100.0 }

    // Medium
    val MAF = Pid("maf", 0x10, "MAF", "g/s", 2, 1, PollRate.MEDIUM) { (it[0] * 256 + it[1]) / 100.0 }
    val FUEL_RATE = Pid("fuel_rate", 0x5E, "Fuel", "L/h", 2, 1, PollRate.MEDIUM) { (it[0] * 256 + it[1]) / 20.0 }
    /** Diesel common-rail pressure (gauge). Converted from kPa to bar. */
    val RAIL = Pid("rail", 0x23, "Rail", "bar", 2, 0, PollRate.MEDIUM) { (it[0] * 256 + it[1]) * 10.0 / 100.0 }
    val EGR_CMD = Pid("egr_cmd", 0x2C, "EGR cmd", "%", 1, 0, PollRate.MEDIUM) { it[0] * 100.0 / 255.0 }
    val THROTTLE = Pid("throttle", 0x11, "Throttle", "%", 1, 0, PollRate.MEDIUM) { it[0] * 100.0 / 255.0 }

    // Slow: temperatures and pressures that change slowly.
    val COOLANT = Pid("coolant", 0x05, "Coolant", "°C", 1, 0, PollRate.SLOW) { it[0] - 40.0 }
    val IAT = Pid("iat", 0x0F, "Intake air", "°C", 1, 0, PollRate.SLOW) { it[0] - 40.0 }
    val BARO = Pid("baro", 0x33, "Baro", "bar", 1, 2, PollRate.SLOW) { it[0] / 100.0 }
    val OIL = Pid("oil", 0x5C, "Oil", "°C", 1, 0, PollRate.SLOW) { it[0] - 40.0 }
    val AMBIENT = Pid("ambient", 0x46, "Ambient", "°C", 1, 0, PollRate.SLOW) { it[0] - 40.0 }

    // ---- Extended catalog: probed on connect, only the ones the car answers are polled.
    val INJ_TIMING = Pid("inj_timing", 0x5D, "Injection timing", "°", 2, 1, PollRate.MEDIUM) { (it[0] * 256 + it[1]) / 128.0 - 210.0 }
    val TORQUE_ACT = Pid("torque_act", 0x62, "Torque actual", "%", 1, 0, PollRate.MEDIUM) { it[0] - 125.0 }
    val TORQUE_DEMAND = Pid("torque_demand", 0x61, "Torque demand", "%", 1, 0, PollRate.MEDIUM) { it[0] - 125.0 }
    val TORQUE_REF = Pid("torque_ref", 0x63, "Reference torque", "Nm", 2, 0, PollRate.RARE) { (it[0] * 256 + it[1]).toDouble() }
    val ABS_LOAD = Pid("abs_load", 0x43, "Absolute load", "%", 2, 0, PollRate.MEDIUM) { (it[0] * 256 + it[1]) * 100.0 / 255.0 }
    val TIMING_ADV = Pid("timing_adv", 0x0E, "Timing advance", "°", 1, 1, PollRate.MEDIUM) { it[0] / 2.0 - 64.0 }
    val LAMBDA_CMD = Pid("lambda_cmd", 0x44, "Lambda cmd", "λ", 2, 2, PollRate.MEDIUM) { (it[0] * 256 + it[1]) * 2.0 / 65536.0 }
    val REL_THROTTLE = Pid("rel_throttle", 0x45, "Rel. throttle", "%", 1, 0, PollRate.MEDIUM) { it[0] * 100.0 / 255.0 }
    val THROTTLE_B = Pid("throttle_b", 0x47, "Throttle B", "%", 1, 0, PollRate.MEDIUM) { it[0] * 100.0 / 255.0 }
    val PEDAL_E = Pid("pedal_e", 0x4A, "Pedal E", "%", 1, 0, PollRate.MEDIUM) { pedalTravel(it[0] * 100.0 / 255.0) }
    val THROTTLE_CMD = Pid("throttle_cmd", 0x4C, "Throttle cmd", "%", 1, 0, PollRate.MEDIUM) { it[0] * 100.0 / 255.0 }
    val EGR_ERR = Pid("egr_err", 0x2D, "EGR error", "%", 1, 0, PollRate.MEDIUM) { it[0] * 100.0 / 128.0 - 100.0 }
    /** Multi-sensor PID: A = sensors present, D-E = actual boost pressure A. */
    val BOOST_ACT = Pid("boost_act", 0x70, "Boost actual (abs)", "bar", 5, 2, PollRate.FAST) {
        if (it[0] and 0x02 == 0) Double.NaN else (it[3] * 256 + it[4]) / 32.0 / 100.0
    }
    val MAP_HIRES = Pid("map_hires", 0x87, "MAP (hi-res)", "bar", 3, 3, PollRate.FAST) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) / 32.0 / 100.0
    }
    val CAC_TEMP = Pid("cac_temp", 0x77, "Charge air temp", "°C", 2, 0, PollRate.SLOW) {
        if (it[0] and 0x01 == 0) Double.NaN else it[1] - 40.0
    }
    val EGT = Pid("egt", 0x78, "Exhaust gas temp", "°C", 3, 0, PollRate.SLOW) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) / 10.0 - 40.0
    }
    val DPF_DP = Pid("dpf_dp", 0x7A, "DPF Δ pressure", "bar", 3, 3, PollRate.SLOW) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) / 100.0 / 100.0
    }
    val DPF_TEMP = Pid("dpf_temp", 0x7C, "DPF temp", "°C", 3, 0, PollRate.SLOW) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) / 10.0 - 40.0
    }
    // ---- Fuel rail, injection and turbo (diesel). Several values can come from one PID;
    // the poll loop sends each request only once per cycle.
    /** 0x6D fuel pressure control: A = present bits, B-C = commanded rail pressure (10 kPa/bit). */
    val RAIL_CMD = Pid("rail_cmd", 0x6D, "Rail target", "bar", 3, 0, PollRate.MEDIUM) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) / 10.0
    }
    /** 0x6D D-E = actual rail pressure A. */
    val RAIL_ACT = Pid("rail_act", 0x6D, "Rail actual (6D)", "bar", 5, 0, PollRate.MEDIUM) {
        if (it[0] and 0x02 == 0) Double.NaN else (it[3] * 256 + it[4]) / 10.0
    }
    /** 0x6D F = fuel rail temperature A. */
    val FUEL_TEMP = Pid("fuel_temp", 0x6D, "Fuel temp", "°C", 6, 0, PollRate.SLOW) {
        if (it[0] and 0x04 == 0) Double.NaN else it[5] - 40.0
    }
    /** 0xA2 cylinder fuel rate: injected quantity per stroke. */
    val INJ_QTY = Pid("inj_qty", 0xA2, "Injection qty", "mg/st", 2, 1, PollRate.FAST) { (it[0] * 256 + it[1]) / 32.0 }
    /** 0x70 B-C = commanded boost pressure A (absolute). */
    val BOOST_CMD = Pid("boost_cmd", 0x70, "Boost target (abs)", "bar", 3, 2, PollRate.FAST) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) / 32.0 / 100.0
    }
    /** 0x71 variable-geometry turbo: B = commanded vane position, C = actual. */
    val VGT_CMD = Pid("vgt_cmd", 0x71, "Turbo vanes target", "%", 2, 0, PollRate.MEDIUM) {
        if (it[0] and 0x01 == 0) Double.NaN else it[1] * 100.0 / 255.0
    }
    val VGT_ACT = Pid("vgt_act", 0x71, "Turbo vanes actual", "%", 3, 0, PollRate.MEDIUM) {
        if (it[0] and 0x02 == 0) Double.NaN else it[2] * 100.0 / 255.0
    }
    /** 0x74 turbocharger A speed. */
    val TURBO_RPM = Pid("turbo_rpm", 0x74, "Turbo speed", "rpm", 3, 0, PollRate.MEDIUM) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) * 10.0
    }
    /** 0x73 exhaust pressure bank 1 (0.01 kPa/bit). */
    val EXH_PRESS = Pid("exh_press", 0x73, "Exhaust pressure", "bar", 3, 3, PollRate.SLOW) {
        if (it[0] and 0x01 == 0) Double.NaN else (it[1] * 256 + it[2]) / 10000.0
    }

    val CAT_TEMP = Pid("cat_temp", 0x3C, "Catalyst temp", "°C", 2, 0, PollRate.SLOW) { (it[0] * 256 + it[1]) / 10.0 - 40.0 }
    val ECU_VOLTAGE = Pid("ecu_voltage", 0x42, "ECU voltage", "V", 2, 2, PollRate.SLOW) { (it[0] * 256 + it[1]) / 1000.0 }
    val FUEL_LEVEL = Pid("fuel_level", 0x2F, "Fuel level", "%", 1, 0, PollRate.RARE) { it[0] * 100.0 / 255.0 }
    val RUN_TIME = Pid("run_time", 0x1F, "Engine run time", "s", 2, 0, PollRate.SLOW) { (it[0] * 256 + it[1]).toDouble() }
    val DIST_MIL = Pid("dist_mil", 0x21, "Distance with MIL on", "km", 2, 0, PollRate.RARE) { (it[0] * 256 + it[1]).toDouble() }
    val DIST_CLEARED = Pid("dist_cleared", 0x31, "Distance since codes cleared", "km", 2, 0, PollRate.RARE) { (it[0] * 256 + it[1]).toDouble() }
    val WARMUPS = Pid("warmups", 0x30, "Warm-ups since cleared", "", 1, 0, PollRate.RARE) { it[0].toDouble() }
    val TIME_MIL = Pid("time_mil", 0x4D, "Time with MIL on", "min", 2, 0, PollRate.RARE) { (it[0] * 256 + it[1]).toDouble() }
    val TIME_CLEARED = Pid("time_cleared", 0x4E, "Time since codes cleared", "min", 2, 0, PollRate.RARE) { (it[0] * 256 + it[1]).toDouble() }
    // ---- Petrol (spark ignition): mixture control. A diesel normally answers none of these.
    /** 0x03 fuel system 1 status: 1 open loop (cold), 2 closed loop, 4 open loop (full load or fuel cut), 8 open loop (fault), 16 closed loop (sensor fault). */
    val FUEL_SYS = Pid("fuel_sys", 0x03, "Fuel system", "", 1, 0, PollRate.MEDIUM) { it[0].toDouble() }
    val STFT = Pid("stft", 0x06, "Short fuel trim", "%", 1, 1, PollRate.MEDIUM) { (it[0] - 128) * 100.0 / 128.0 }
    val LTFT = Pid("ltft", 0x07, "Long fuel trim", "%", 1, 1, PollRate.SLOW) { (it[0] - 128) * 100.0 / 128.0 }
    /** 0x34 wide-range O2 sensor 1 (current type): A-B = measured lambda. */
    val LAMBDA = Pid("lambda", 0x34, "Lambda", "λ", 4, 3, PollRate.FAST) { (it[0] * 256 + it[1]) * 2.0 / 65536.0 }
    /** 0x24 wide-range O2 sensor 1 (voltage type): A-B = measured lambda. Older cars report this instead of 0x34. */
    val LAMBDA_V = Pid("lambda_v", 0x24, "Lambda (V)", "λ", 4, 3, PollRate.FAST) { (it[0] * 256 + it[1]) * 2.0 / 65536.0 }
    /** 0x15 O2 sensor 2 (after the catalyst), narrow band: A = voltage. */
    val O2_S2 = Pid("o2_s2", 0x15, "O2 after cat", "V", 2, 2, PollRate.MEDIUM) { it[0] / 200.0 }

    val ODOMETER = Pid("odometer", 0xA6, "Odometer", "km", 4, 0, PollRate.RARE) {
        ((it[0].toLong() shl 24) or (it[1].toLong() shl 16) or (it[2].toLong() shl 8) or it[3].toLong()) / 10.0
    }

    /** Every PID, in the logical display order of [ValueOrder] (RPM first). */
    val ALL: List<Pid> = listOf(
        RPM, SPEED, PEDAL, LOAD, MAP,
        MAF, FUEL_RATE, RAIL, EGR_CMD, THROTTLE,
        COOLANT, IAT, BARO, OIL, AMBIENT,
        INJ_TIMING, TORQUE_ACT, TORQUE_DEMAND, TORQUE_REF, ABS_LOAD, TIMING_ADV, LAMBDA_CMD,
        REL_THROTTLE, THROTTLE_B, PEDAL_E, THROTTLE_CMD, EGR_ERR, BOOST_ACT, MAP_HIRES,
        CAC_TEMP, EGT, DPF_DP, DPF_TEMP, CAT_TEMP, ECU_VOLTAGE, FUEL_LEVEL, RUN_TIME,
        DIST_MIL, DIST_CLEARED, WARMUPS, TIME_MIL, TIME_CLEARED, ODOMETER,
        RAIL_CMD, RAIL_ACT, FUEL_TEMP, INJ_QTY, BOOST_CMD, VGT_CMD, VGT_ACT, TURBO_RPM, EXH_PRESS,
        FUEL_SYS, STFT, LTFT, LAMBDA, LAMBDA_V, O2_S2,
    ).sortedBy { ValueOrder.index(it.key) }

    fun byKey(key: String): Pid? = ALL.firstOrNull { it.key == key }

    /**
     * How old a value may be before it counts as stale. Slow PIDs (temperatures, counters) are
     * only read every 10th/50th cycle, so they need a much longer allowance than RPM or speed.
     */
    fun maxAgeMs(key: String, slowLink: Boolean = false): Long {
        // On a slow connection everything but RPM and speed comes round less often (see SlowPoller).
        val slower = if (slowLink && key != RPM.key && key != SPEED.key) 3 else 1
        return slower * normalMaxAgeMs(key)
    }

    private fun normalMaxAgeMs(key: String): Long = if (key == DerivedKeys.VOLTAGE) 20_000L else when (byKey(key)?.rate) {
        // Battery voltage (ATRV) is read every 10th cycle like the SLOW PIDs.
        PollRate.SLOW -> 20_000L
        PollRate.RARE -> 120_000L
        else -> 3_000L
    }
}

/** Values that are not PIDs but are computed or come from the adapter itself. */
object DerivedKeys {
    /** Boost in bar above atmosphere = MAP - BARO. */
    const val BOOST = "boost"
    /** Target boost in bar above atmosphere = commanded boost (absolute, PID 0x70) - BARO. Compares directly with [BOOST]. */
    const val BOOST_TARGET = "boost_target"
    /** Battery voltage measured by the ELM327 adapter (ATRV). */
    const val VOLTAGE = "voltage"
    /** Speed at 1000 rpm in the current gear: constant within a gear, so each gear is a flat step (higher = higher gear). */
    const val KMH_PER_1000 = "kmh_per_1000"
    /** Gear change in progress: 1 = upshift, -1 = downshift, 0 = none. See [GearShiftDetector]. */
    const val GEAR_SHIFT = "gear_shift"
    /** Petrol: measured air-fuel ratio = measured lambda × [FuelCalc.STOICH_AFR]. */
    const val AFR = "afr"
    /** Petrol: fuel flow in L/h calculated from air flow and lambda (see [FuelCalc]). */
    const val FUEL_CALC = "fuel_calc"
    /** Fuel use right now in L/100 km, from the car's fuel rate (PID 0x5E) or else [FUEL_CALC]. */
    const val FUEL_L100 = "fuel_l100"
    /**
     * Altitude from the phone's barometer (m). The absolute value can be tens of metres off
     * (weather), but changes are precise to well under a metre – much better than GPS altitude
     * for finding climbs. Missing on phones without a pressure sensor.
     */
    const val PHONE_ALT = "phone_alt"

    /** Values stored as whole numbers (flags); exported without decimals. */
    val INTEGER_KEYS = setOf(GEAR_SHIFT, "fuel_sys")
}

/** Topic groups used to order and label values everywhere (Live, Data, ride charts, CSV, report). */
enum class ValueGroup(val label: String) {
    ENGINE("Engine & driving"),
    AIR("Air & turbo"),
    FUEL("Fuel & injection"),
    TEMPS("Temperatures"),
    EXHAUST("Exhaust, EGR & DPF"),
    ELECTRICAL("Electrical"),
    COUNTERS("Counters & status"),
    PHONE("Phone sensors"),
}

/**
 * The one logical order of all values (PIDs + derived), RPM first. Within a group the most
 * useful value comes first and related values sit together (e.g. rail actual / target).
 * Plain string keys on purpose: this object must not depend on [Pids] being initialised.
 */
object ValueOrder {
    val GROUPS: List<Pair<ValueGroup, List<String>>> = listOf(
        ValueGroup.ENGINE to listOf(
            "rpm", "speed", "gear_shift", "kmh_per_1000", "pedal", "load", "torque_act", "torque_demand", "abs_load", "pedal_e",
        ),
        ValueGroup.AIR to listOf(
            "boost", "boost_target", "boost_cmd", "boost_act", "map", "map_hires", "baro", "maf",
            "vgt_cmd", "vgt_act", "turbo_rpm", "iat", "cac_temp",
            "throttle", "throttle_cmd", "rel_throttle", "throttle_b",
        ),
        ValueGroup.FUEL to listOf(
            "fuel_l100", "fuel_rate", "fuel_calc",
            "rail", "rail_cmd", "rail_act", "inj_qty", "inj_timing", "fuel_temp", "fuel_level",
            "lambda", "lambda_v", "lambda_cmd", "afr", "stft", "ltft", "fuel_sys", "timing_adv",
        ),
        ValueGroup.TEMPS to listOf("coolant", "oil", "ambient"),
        ValueGroup.EXHAUST to listOf("egr_cmd", "egr_err", "egt", "exh_press", "dpf_temp", "dpf_dp", "cat_temp", "o2_s2"),
        ValueGroup.ELECTRICAL to listOf("voltage", "ecu_voltage"),
        ValueGroup.COUNTERS to listOf(
            "run_time", "odometer", "dist_cleared", "time_cleared", "warmups", "dist_mil", "time_mil", "torque_ref",
        ),
        ValueGroup.PHONE to listOf("phone_alt"),
    )

    /** All keys in display order. */
    val KEYS: List<String> = GROUPS.flatMap { it.second }

    private val indexByKey: Map<String, Int> = KEYS.withIndex().associate { it.value to it.index }
    private val groupByKey: Map<String, ValueGroup> = GROUPS.flatMap { (g, keys) -> keys.map { it to g } }.toMap()

    /** Position in the display order; unknown keys go last. */
    fun index(key: String): Int = indexByKey[key] ?: Int.MAX_VALUE

    fun group(key: String): ValueGroup = groupByKey[key] ?: ValueGroup.COUNTERS
}

/** All value columns stored per sample (PIDs + derived), in display order. */
val SAMPLE_VALUE_KEYS: List<String> = ValueOrder.KEYS
