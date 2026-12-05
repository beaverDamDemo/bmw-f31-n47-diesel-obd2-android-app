package io.github.beaverdamdemo.dieselobd.obd

/** What the app currently believes about DPF regeneration. */
data class DpfRegenStatus(
    /** A regeneration is (most likely) running. */
    val active: Boolean = false,
    /** When the running regeneration started (wall clock). */
    val startMs: Long? = null,
    /** Start and end of the last finished regeneration in this session. */
    val lastStartMs: Long? = null,
    val lastEndMs: Long? = null,
    /** Temperature the decision is based on, and where it comes from. */
    val tempC: Double? = null,
    val fromDpfSensor: Boolean = false,
)

/**
 * Detects a diesel particulate filter regeneration from exhaust-side temperature.
 *
 * During a regeneration the engine computer burns extra fuel so the exhaust gets hot enough
 * (roughly 550–650 °C) to burn the soot; this lasts ~10–20 minutes. In normal driving the
 * catalyst stays well below that (a 38-minute F31 ride with motorway full throttle peaked at
 * 450 °C). The N47 does not report the DPF temperature over standard OBD2, so the catalyst
 * temperature (PID 0x3C, right in front of the DPF) is used; a car that reports the DPF
 * temperature (PID 0x7C) uses that instead.
 *
 * Hysteresis (start above [START_C], end below [END_C]) and hold times keep a short hot
 * burst under hard load from switching the warning on and off.
 *
 * Pure logic, no Android: covered by unit tests.
 */
class DpfRegenDetector {
    companion object {
        const val START_C = 500.0
        const val END_C = 400.0
        /** Must stay above [START_C] this long before the warning shows. */
        const val START_HOLD_MS = 30_000L
        /** Must stay below [END_C] this long before the regeneration counts as finished. */
        const val END_HOLD_MS = 60_000L
    }

    var status = DpfRegenStatus()
        private set
    private var hotSinceMs: Long? = null
    private var coolSinceMs: Long? = null

    fun reset() {
        status = DpfRegenStatus()
        hotSinceMs = null
        coolSinceMs = null
    }

    /**
     * Feed a new temperature reading. [dpfTempC] wins over [catTempC] when present.
     * Returns the (possibly changed) status.
     */
    fun onReading(tMs: Long, catTempC: Double?, dpfTempC: Double?): DpfRegenStatus {
        val fromDpf = dpfTempC != null && !dpfTempC.isNaN()
        val temp = (if (fromDpf) dpfTempC else catTempC)?.takeIf { !it.isNaN() } ?: return status
        status = status.copy(tempC = temp, fromDpfSensor = fromDpf)

        if (!status.active) {
            if (temp >= START_C) {
                val since = hotSinceMs ?: tMs.also { hotSinceMs = it }
                if (tMs - since >= START_HOLD_MS) {
                    status = status.copy(active = true, startMs = since)
                    coolSinceMs = null
                }
            } else {
                hotSinceMs = null
            }
        } else {
            if (temp < END_C) {
                val since = coolSinceMs ?: tMs.also { coolSinceMs = it }
                if (tMs - since >= END_HOLD_MS) {
                    status = status.copy(active = false, startMs = null, lastStartMs = status.startMs, lastEndMs = since)
                    hotSinceMs = null
                }
            } else {
                coolSinceMs = null
            }
        }
        return status
    }
}
