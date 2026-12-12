package io.github.beaverdamdemo.dieselobd.obd

/**
 * Diesel or petrol, as the engine computer reports it in PID 0x01 (byte B bit 3: 1 = compression
 * ignition). Every OBD2 car answers 0101, so this works on any car the app can talk to.
 */
enum class EngineType(val label: String) {
    DIESEL("Diesel"),
    PETROL("Petrol"),
    UNKNOWN("Unknown"),
}

/**
 * Petrol fuel flow from air flow and lambda: the engine burns one gram of fuel per
 * [STOICH_AFR] grams of air at lambda 1, so fuel = air ÷ (STOICH_AFR × lambda).
 *
 * Does not work for a diesel: it always runs lean with a constantly changing lambda that
 * standard OBD2 does not report.
 *
 * Pure logic, no Android: covered by unit tests.
 */
object FuelCalc {
    /** Air-fuel ratio of petrol at lambda 1. E5/E10 pump fuel is ~14.5/14.1, so expect ±3 %. */
    const val STOICH_AFR = 14.7
    /** Petrol density, g per litre. */
    const val DENSITY_G_PER_L = 745.0
    /** A wide-band sensor reads above this only when no fuel is injected (fuel cut). */
    const val FUEL_CUT_LAMBDA = 1.6
    /** Below this speed L/100 km is meaningless (it heads for infinity at standstill). */
    const val MIN_SPEED_FOR_L100 = 5.0
    /** [Pids.FUEL_SYS] value for "open loop because of engine load or fuel cut". */
    const val FUEL_SYS_OPEN_LOOP_LOAD = 4

    /**
     * Fuel flow in L/h, or null when air flow is unknown.
     * @param mafGs air flow (PID 0x10)
     * @param lambdaMeasured wide-band O2 sensor 1 (PID 0x34 / 0x24), if fresh
     * @param lambdaCommanded target lambda (PID 0x44), if fresh
     * @param fuelSys fuel system status (PID 0x03), if fresh
     * @param pedalPct accelerator pedal 0–100 %, if fresh
     * @param rpm engine speed, if fresh
     */
    fun litresPerHour(
        mafGs: Double?,
        lambdaMeasured: Double?,
        lambdaCommanded: Double?,
        fuelSys: Int?,
        pedalPct: Double?,
        rpm: Double?,
    ): Double? {
        if (mafGs == null || mafGs < 0) return null
        if (isFuelCut(lambdaMeasured, fuelSys, pedalPct, rpm)) return 0.0
        // The measured value already includes the fuel trims; the target is the next best guess.
        val lambda = lambdaMeasured?.takeIf { it in 0.6..FUEL_CUT_LAMBDA }
            ?: lambdaCommanded?.takeIf { it in 0.6..FUEL_CUT_LAMBDA }
            ?: 1.0
        return mafGs / (STOICH_AFR * lambda) * 3600.0 / DENSITY_G_PER_L
    }

    /** True while coasting in gear with the injectors switched off. */
    fun isFuelCut(lambdaMeasured: Double?, fuelSys: Int?, pedalPct: Double?, rpm: Double?): Boolean {
        if (lambdaMeasured != null) return lambdaMeasured > FUEL_CUT_LAMBDA
        // No lambda sensor value: open loop + foot off the pedal above idle = fuel cut.
        return fuelSys == FUEL_SYS_OPEN_LOOP_LOAD && pedalPct != null && pedalPct < 1.0 && rpm != null && rpm > 1200
    }

    /** L/100 km from a fuel flow in L/h at [speedKmh]; null when (nearly) standing. */
    fun litresPer100Km(litresPerHour: Double, speedKmh: Double?): Double? =
        speedKmh?.takeIf { it >= MIN_SPEED_FOR_L100 }?.let { litresPerHour / it * 100.0 }
}
