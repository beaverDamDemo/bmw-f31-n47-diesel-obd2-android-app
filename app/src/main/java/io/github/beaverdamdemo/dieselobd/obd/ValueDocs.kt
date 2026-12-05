package io.github.beaverdamdemo.dieselobd.obd

/** Human explanation of one value the app shows, records or exports. */
data class ValueDoc(
    val key: String,
    val name: String,
    val unit: String,
    val description: String,
    /** Where the number comes from, e.g. "Standard OBD2 PID 0x0C, read every cycle". */
    val source: String,
)

/**
 * Plain-language explanations for every value: shown when a value is tapped in the app and
 * written as a legend at the top of every CSV export.
 *
 * Note: all of these are standard (generic) OBD2 values. BMW's engine computer decides which
 * ones it answers and how exactly it calculates them, so treat them as "what the ECU reports".
 */
object ValueDocs {
    /** Live-screen warm-up timer (not a recorded column). */
    const val WARMUP_KEY = "warmup"

    private val pidText: Map<String, String> = mapOf(
        Pids.RPM.key to "Engine speed: how many times the crankshaft turns per minute. The N47 idles at roughly 750–850 rpm.",
        Pids.SPEED.key to "Vehicle speed as measured by the car (wheel speed sensors). The dashboard speedometer usually reads a few km/h higher than this.",
        Pids.PEDAL.key to "Accelerator pedal position (sensor D) – how far your foot presses the pedal: 0 % = released, 100 % = floored. The car reports a raw sensor value (about 14.5 % released, 80 % floored); the app rescales it to pedal travel.",
        Pids.LOAD.key to "Calculated engine load: the engine computer's estimate of how hard the engine is working compared to the most it could do at this rpm. High at full throttle; low when cruising or coasting.",
        Pids.MAP.key to "Intake manifold absolute pressure – air pressure after the turbo and intercooler. Includes atmospheric pressure (~1 bar), so 1.0 = no boost. This PID cannot report above 2.55 bar.",
        Pids.MAF.key to "Mass air flow: grams of air per second entering the engine, measured by the air mass sensor. Rises with rpm and boost.",
        Pids.FUEL_RATE.key to "Engine fuel rate: how many litres of diesel the engine burns per hour right now, as calculated by the engine computer.",
        Pids.RAIL.key to "Fuel rail pressure (above atmosphere) in the common-rail injection system – the pressure diesel is injected at. Low at idle (a few hundred bar), up to roughly 1800–2000 bar at full load.",
        Pids.EGR_CMD.key to "Commanded EGR: how far the engine computer wants the exhaust gas recirculation valve open. EGR feeds some exhaust back into the intake to lower NOx emissions. 0 % = closed.",
        Pids.THROTTLE.key to "Throttle position. On this diesel it is the intake throttle flap, not your pedal: it stays mostly open and closes for EGR control, DPF regeneration and when the engine stops.",
        Pids.COOLANT.key to "Engine coolant temperature. Normal operating temperature is around 85–105 °C. The app counts warm-up time until 87 °C.",
        Pids.IAT.key to "Intake air temperature measured at the engine's intake.",
        Pids.BARO.key to "Barometric (atmospheric) pressure measured by the engine computer. About 1.0 bar at sea level; lower at altitude. Used to compute Boost.",
        Pids.OIL.key to "Engine oil temperature. Oil warms up slower than coolant – avoid high rpm/full load until it is warm.",
        Pids.AMBIENT.key to "Outside air temperature as known to the engine computer.",
        Pids.INJ_TIMING.key to "Fuel injection timing: when the main injection happens, in crankshaft degrees relative to top dead centre.",
        Pids.TORQUE_ACT.key to "Actual engine torque as a percentage of the reference torque (see Reference torque). Can be negative when the engine is braking (coasting).",
        Pids.TORQUE_DEMAND.key to "Torque the driver (pedal) is asking for, as a percentage of the reference torque.",
        Pids.TORQUE_REF.key to "Reference torque in Nm: the value that 100 % means in the torque percentages. Constant for a given engine.",
        Pids.ABS_LOAD.key to "Absolute load value: air mass per stroke relative to the engine's displacement. Can go above 100 % with boost.",
        Pids.TIMING_ADV.key to "Ignition timing advance. Meant for petrol engines – on a diesel it is usually missing or not meaningful.",
        Pids.LAMBDA_CMD.key to "Commanded air–fuel equivalence ratio (lambda). 1.0 = chemically exact mix. Diesels run lean (>1); many diesel ECUs do not report a useful value here.",
        Pids.REL_THROTTLE.key to "Relative throttle position: throttle flap position relative to its learned closed position.",
        Pids.THROTTLE_B.key to "Absolute throttle position from a second throttle sensor (B).",
        Pids.PEDAL_E.key to "Accelerator pedal position from the second pedal sensor (E), rescaled like Pedal: 0 % = released, 100 % = floored. The two pedal sensors are compared for safety, so this should match Pedal.",
        Pids.THROTTLE_CMD.key to "Commanded throttle actuator: where the engine computer wants the intake throttle flap.",
        Pids.EGR_ERR.key to "EGR error: difference between actual and commanded EGR, in percent of commanded. 0 % = the valve is exactly where it should be.",
        Pids.BOOST_ACT.key to "Actual boost pressure measured by the turbo control, as the car reports it: ABSOLUTE, includes atmospheric pressure (~1 bar), so 2.2 here ≈ 1.2 bar of boost. For the usual \"above atmosphere\" value see Boost.",
        Pids.MAP_HIRES.key to "Intake manifold absolute pressure from the extended-range PID 0x87 – same idea as MAP but can go above 2.55 bar. Includes atmospheric pressure (~1 bar).",
        Pids.CAC_TEMP.key to "Charge air cooler temperature: temperature of the compressed air from the turbo (around the intercooler).",
        Pids.EGT.key to "Exhaust gas temperature (bank 1, sensor 1). Rises strongly under load and during DPF regeneration.",
        Pids.DPF_DP.key to "Diesel particulate filter differential pressure: pressure drop across the DPF. It grows as the filter fills with soot and drops after a regeneration. Compare at similar rpm/load.",
        Pids.DPF_TEMP.key to "Diesel particulate filter inlet temperature. Goes to roughly 550–650 °C during an active regeneration (the Live tab then shows a warning).",
        Pids.CAT_TEMP.key to "Catalyst temperature (bank 1, sensor 1), usually calculated by the engine computer. The catalyst sits right before the DPF: above ~500 °C for half a minute or more usually means a DPF regeneration, and the Live tab shows a warning.",
        Pids.ECU_VOLTAGE.key to "Supply voltage measured by the engine computer itself. About 12–12.8 V with the engine off, 13.5–14.8 V when running.",
        Pids.FUEL_LEVEL.key to "Fuel tank level in percent. Many BMWs do not report this over standard OBD2.",
        Pids.RUN_TIME.key to "Seconds since the engine was started.",
        Pids.DIST_MIL.key to "Distance driven with the check engine light (MIL) on.",
        Pids.DIST_CLEARED.key to "Distance driven since fault codes were last cleared (or the battery was disconnected).",
        Pids.WARMUPS.key to "Number of engine warm-ups since fault codes were last cleared.",
        Pids.TIME_MIL.key to "Engine running time with the check engine light (MIL) on.",
        Pids.TIME_CLEARED.key to "Engine running time since fault codes were last cleared.",
        Pids.ODOMETER.key to "Total distance as reported by the engine computer (newer cars only).",
        Pids.RAIL_CMD.key to "Target fuel rail pressure: what the engine computer wants the common-rail pressure to be. Compare with the actual value – a big gap under load can point to fuel supply problems.",
        Pids.RAIL_ACT.key to "Actual fuel rail pressure from PID 0x6D (same idea as Rail, from the newer fuel-pressure-control PID). Should follow Rail target closely.",
        Pids.FUEL_TEMP.key to "Fuel temperature in the rail.",
        Pids.INJ_QTY.key to "Injected fuel quantity: milligrams of diesel injected per cylinder per stroke. Near 0 when coasting in gear (fuel cut); highest at full load.",
        Pids.BOOST_CMD.key to "Target boost pressure as the car reports it: ABSOLUTE, includes atmospheric pressure (~1 bar). The app also shows it above atmosphere as Boost target, which compares directly with Boost.",
        Pids.VGT_CMD.key to "Commanded vane position of the variable-geometry turbo. The vanes change how hard the exhaust drives the turbine. Whether 100 % means open or closed depends on the ECU.",
        Pids.VGT_ACT.key to "Actual vane position of the variable-geometry turbo. Should follow Turbo vanes target.",
        Pids.TURBO_RPM.key to "Turbocharger shaft speed.",
        Pids.EXH_PRESS.key to "Exhaust pressure (bank 1), absolute – the back-pressure before the turbo/DPF.",
    )

    private val derived: Map<String, ValueDoc> = mapOf(
        DerivedKeys.BOOST to ValueDoc(
            DerivedKeys.BOOST, "Boost", "bar",
            "Boost pressure above atmosphere = MAP − Baro. 0 = no boost, 1.0 = one bar more than outside. This is the number people usually mean by \"boost\".",
            "Calculated by this app from PIDs 0x0B (MAP) and 0x33 (Baro)",
        ),
        DerivedKeys.BOOST_TARGET to ValueDoc(
            DerivedKeys.BOOST_TARGET, "Boost target", "bar",
            "Boost pressure the engine computer is asking for, above atmosphere – same scale as Boost, so the two can be compared directly. If Boost stays well below this under load, the turbo is not delivering (boost leak, sticking vanes…).",
            "Calculated by this app: PID 0x70 commanded boost (absolute) − Baro (PID 0x33)",
        ),
        DerivedKeys.VOLTAGE to ValueDoc(
            DerivedKeys.VOLTAGE, "Battery", "V",
            "Battery voltage measured by the ELM327 adapter on the OBD socket. About 12–12.8 V with the engine off, 13.5–14.8 V when the alternator charges.",
            "ELM327 adapter command ATRV (not from the car's computers)",
        ),
        DerivedKeys.RPM_PER_KMH to ValueDoc(
            DerivedKeys.RPM_PER_KMH, "RPM per km/h", "rpm/(km/h)",
            "Engine rpm divided by speed. In a given gear this is a fixed number (higher = lower gear); so on a chart every gear is a flat step and a gear change is a jump between steps. Empty below 10 km/h and while the clutch is pressed it shows nonsense values.",
            "Calculated by this app from PIDs 0x0C (RPM) and 0x0D (Speed)",
        ),
        DerivedKeys.GEAR_SHIFT to ValueDoc(
            DerivedKeys.GEAR_SHIFT, "Gear shift", "",
            "Flag for a gear change in progress: 1 = shifting up, -1 = shifting down, 0 = no shift. Detected when RPM per km/h leaves one steady gear level and settles at a clearly different one (works for manual and automatic). Not detected below 10 km/h; a quick shift may flag only one row.",
            "Calculated by this app from RPM and Speed (no gear PID in standard OBD2)",
        ),
        WARMUP_KEY to ValueDoc(
            WARMUP_KEY, "Warm-up", "min:s",
            "Time since the engine was started until coolant reached 87 °C. Counting uses the engine run time (PID 0x1F) if the car reports it. \"Warm at connect\" = the engine was already warm when the adapter connected.",
            "Calculated by this app from coolant temperature (PID 0x05) – shown live, not stored in rides",
        ),
    )

    /** Columns at the start of every CSV export (not OBD values). */
    val CSV_BASE_COLUMNS: List<ValueDoc> = listOf(
        ValueDoc("time_iso", "Time", "", "Local date and time of the sample.", "Phone clock"),
        ValueDoc("t_ms", "Timestamp", "ms", "Milliseconds since 1 Jan 1970 UTC (Unix time).", "Phone clock"),
        ValueDoc("t_s", "Ride time", "s", "Seconds since the start of the ride.", "Phone clock"),
        ValueDoc("lat", "Latitude", "°", "GPS latitude (WGS84). Empty when the phone had no GPS fix.", "Phone GPS"),
        ValueDoc("lon", "Longitude", "°", "GPS longitude (WGS84). Empty when the phone had no GPS fix.", "Phone GPS"),
        ValueDoc("alt_m", "Altitude", "m", "GPS altitude above the WGS84 ellipsoid (can differ from sea level by tens of metres).", "Phone GPS"),
        ValueDoc("gps_speed_kmh", "GPS speed", "km/h", "Speed measured by GPS – usually the most accurate speed.", "Phone GPS"),
        ValueDoc("gps_acc_m", "GPS accuracy", "m", "Estimated GPS position error radius; smaller is better.", "Phone GPS"),
    )

    private fun rateText(rate: PollRate) = when (rate) {
        PollRate.FAST -> "read every cycle"
        PollRate.MEDIUM -> "read every 2nd cycle"
        PollRate.SLOW -> "read every 10th cycle"
        PollRate.RARE -> "read every 50th cycle"
    }

    fun forKey(key: String): ValueDoc? {
        derived[key]?.let { return it }
        CSV_BASE_COLUMNS.firstOrNull { it.key == key }?.let { return it }
        val pid = Pids.byKey(key) ?: return null
        return ValueDoc(
            key = pid.key,
            name = pid.label,
            unit = pid.unit,
            description = pidText[key] ?: "",
            source = "Standard OBD2 PID 0x%02X (request %s), %s".format(pid.code, pid.request, rateText(pid.rate)),
        )
    }

    /** True when [key] is a column in the CSV export. */
    fun isCsvColumn(key: String) = key in SAMPLE_VALUE_KEYS || CSV_BASE_COLUMNS.any { it.key == key }

    /** Keys of OBD values that have no explanation yet (should be empty; checked by a unit test). */
    fun missing(): List<String> = SAMPLE_VALUE_KEYS.filter { forKey(it)?.description.isNullOrBlank() }
}
