package io.github.beaverdamdemo.dieselobd.obd

import kotlin.math.abs

/**
 * A detected gear change. [startMs]..[endMs] is the time the drivetrain was between two steady
 * gears (clutch pressed / gearbox shifting). [direction] is +1 for an upshift, -1 for a downshift.
 */
data class GearShift(
    val startMs: Long,
    val endMs: Long,
    val direction: Int,
    val fromRatio: Double,
    val toRatio: Double,
)

/**
 * Finds gear changes from engine RPM and vehicle speed alone (standard OBD2 has no gear PID).
 *
 * In any gear, RPM / speed is a fixed number (e.g. ~45 rpm per km/h in 3rd, ~28 in 5th).
 * The detector waits until that ratio is steady ("locked" to a gear), notices when it leaves
 * that level, and reports a shift once it settles at a clearly different level. If it comes
 * back to the old level (clutch slip, wheel spin, converter slip, noise) nothing is reported.
 *
 * A shift is only known once the new gear has settled, so events arrive about one second after
 * the shift; [GearShift.startMs] / [GearShift.endMs] say when it really happened.
 *
 * Pure logic, no Android: covered by unit tests.
 */
class GearShiftDetector {
    companion object {
        /** Below this the 1 km/h speed resolution makes the ratio too noisy. */
        const val MIN_SPEED_KMH = 10.0
        /** Readings within this fraction of each other count as the same gear. */
        const val SAME_GEAR_TOL = 0.05
        /** Neighbouring gears differ by ~19 % or more (8-speed auto top gears); less is not a shift. */
        const val MIN_STEP = 0.10
        /** Consecutive steady readings needed to call a ratio a gear. */
        const val LOCK_READINGS = 3
        /** Longest gap between steady gears that still counts as one shift (coasting in neutral does not). */
        const val MAX_SHIFT_MS = 6_000L
        /** N47 idles at ~750–850 rpm; in gear and moving it is above this (lugging below is rare). */
        const val IDLE_RPM_MAX = 950.0
        /** Readings further apart than this don't belong together (pause in polling). */
        const val MAX_GAP_MS = 2_500L
    }

    private data class Reading(val tMs: Long, val ratio: Double)

    /** Ratio of the gear we are steadily in, or null when not known. */
    var lockedRatio: Double? = null
        private set
    /** Time of the last reading that still matched [lockedRatio]. */
    private var lastInGearMs = 0L
    /** True after leaving the locked gear, until a new gear is found or the attempt is abandoned. */
    private var leaving = false
    private val recent = ArrayDeque<Reading>()

    fun reset() {
        lockedRatio = null
        leaving = false
        recent.clear()
    }

    /**
     * Feed one RPM + speed pair (both read in the same polling cycle).
     * Returns a [GearShift] when this reading confirms one, otherwise null.
     */
    fun onReading(tMs: Long, rpm: Double, speedKmh: Double): GearShift? {
        if (speedKmh < MIN_SPEED_KMH || rpm <= 0.0) {
            // Too slow to tell (or stopped): start over, no shift across a stop.
            reset()
            return null
        }
        if (rpm < IDLE_RPM_MAX) {
            // Engine at idle while rolling = clutch pressed or neutral. Its rpm/speed can look
            // steady for a few readings but is not a gear: count it as "between gears".
            recent.clear()
            if (lockedRatio != null) {
                leaving = true
                if (tMs - lastInGearMs > MAX_SHIFT_MS) reset()
            }
            return null
        }
        val ratio = rpm / speedKmh
        recent.lastOrNull()?.let { if (tMs - it.tMs > MAX_GAP_MS) reset() }
        recent.addLast(Reading(tMs, ratio))
        while (recent.size > LOCK_READINGS) recent.removeFirst()

        val locked = lockedRatio
        if (locked != null && !leaving) {
            if (close(ratio, locked)) {
                lastInGearMs = tMs
                return null
            }
            leaving = true
        }

        if (leaving && tMs - lastInGearMs > MAX_SHIFT_MS) {
            // Too long between gears (neutral, clutch held): forget the old gear.
            lockedRatio = null
            leaving = false
        }

        val steady = steadyRatio() ?: return null
        val old = lockedRatio
        if (old == null) {
            lockedRatio = steady
            lastInGearMs = tMs
            return null
        }
        if (abs(steady - old) / old < MIN_STEP) {
            // Back in the same gear: it was not a shift.
            leaving = false
            lastInGearMs = tMs
            return null
        }
        // Settled in a different gear. The shift ran from the last in-gear reading to the first
        // reading of the new gear.
        val firstNew = recent.first().tMs
        val shift = GearShift(
            startMs = lastInGearMs,
            endMs = maxOf(firstNew, lastInGearMs),
            direction = if (steady < old) 1 else -1, // Fewer rpm per km/h = higher gear.
            fromRatio = old,
            toRatio = steady,
        )
        lockedRatio = steady
        leaving = false
        lastInGearMs = tMs
        return shift
    }

    /** Mean ratio when the last [LOCK_READINGS] readings agree, else null. */
    private fun steadyRatio(): Double? {
        if (recent.size < LOCK_READINGS) return null
        val mean = recent.sumOf { it.ratio } / recent.size
        return if (recent.all { close(it.ratio, mean) }) mean else null
    }

    private fun close(a: Double, b: Double) = abs(a - b) / b <= SAME_GEAR_TOL
}
