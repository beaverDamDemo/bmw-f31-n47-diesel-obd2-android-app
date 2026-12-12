package io.github.beaverdamdemo.dieselobd.data

/** One attempt on a hill, with the numbers used to compare it with the others. */
data class Attempt(
    val climb: StoredClimb,
    /** Fuel corrected for speed in/out and height (see [HillComparison]); null without fuel data. */
    val adjustedFuelMl: Double?,
    /** Which gear group the attempt mostly used (0 = lowest gear = highest RPM per km/h); null if unknown. */
    val gearGroup: Int?,
    /** False when it stood still too long (traffic) to compare fairly. */
    val comparable: Boolean,
) {
    val stats: ClimbStats get() = climb.stats
}

/**
 * Compares the attempts on one hill.
 *
 * Raw fuel is not fair between attempts: entering the hill at 90 km/h and leaving at 60 gets
 * kinetic energy for free, and the detected start/end (so the height) shifts by a few metres.
 * The adjusted fuel is what the attempt would have used with the same speed at both ends and
 * the hill's typical height gain:
 *
 *   adjusted = fuel + (½·m·(v_in² − v_out²) + m·g·(h_ref − h)) ÷ (η · E_fuel)
 *
 * with η = [ENGINE_EFFICIENCY] (how much of the fuel's energy reaches the wheels on a climb)
 * and E_fuel = [PETROL_J_PER_L]. Rough, but the same for every attempt, so the ranking holds.
 *
 * Pure logic, no Android: covered by unit tests.
 */
class HillComparison(climbs: List<StoredClimb>, val massKg: Double) {
    companion object {
        const val ENGINE_EFFICIENCY = 0.25
        const val PETROL_J_PER_L = 32.0e6
        const val G = 9.81
        /** More standing still than this and the attempt is left out of the ranking. */
        const val MAX_STOPPED_S = 5.0
        /** Attempts whose RPM per km/h differ by less than this share are in the same gear. */
        const val GEAR_TOLERANCE = 0.12
        const val DEFAULT_MASS_KG = 1250.0

        /** Litres of fuel that [joules] of work at the wheels cost. */
        fun joulesToMl(joules: Double): Double = joules / (ENGINE_EFFICIENCY * PETROL_J_PER_L) * 1000.0

        /**
         * Groups RPM-per-km/h values into gears: sorted from high (low gear) to low, a new group
         * starts when a value is more than [GEAR_TOLERANCE] below the group's first value.
         * Returns the group index per input value (null stays null).
         */
        fun gearGroups(ratios: List<Double?>): List<Int?> {
            val sorted = ratios.filterNotNull().distinct().sortedDescending()
            val groupOf = HashMap<Double, Int>()
            var group = -1
            var first = Double.NaN
            for (r in sorted) {
                if (group < 0 || r < first * (1 - GEAR_TOLERANCE)) { group++; first = r }
                groupOf[r] = group
            }
            return ratios.map { it?.let { r -> groupOf[r] } }
        }
    }

    /** Typical height gain and length of this hill (median over the attempts). */
    val refGainM: Double = median(climbs.map { it.stats.gainM })
    val refLengthM: Double = median(climbs.map { it.stats.lengthM })

    /** Typical RPM per km/h of each gear group, for the legend. */
    val gearRatios: List<Double>

    val attempts: List<Attempt>

    init {
        val groups = gearGroups(climbs.map { it.stats.rpmPerKmh })
        gearRatios = groups.filterNotNull().distinct().sorted().map { g ->
            median(climbs.indices.filter { groups[it] == g }.mapNotNull { climbs[it].stats.rpmPerKmh })
        }
        attempts = climbs.mapIndexed { i, c ->
            Attempt(c, adjustedFuel(c.stats), groups[i], c.stats.stoppedS <= MAX_STOPPED_S)
        }
    }

    /** True when every comparable attempt has fuel data: rank by fuel, else by time. */
    val byFuel: Boolean = attempts.filter { it.comparable }.let { it.isNotEmpty() && it.all { a -> a.adjustedFuelMl != null } }

    /** Comparable attempts, best first (least adjusted fuel, or quickest without fuel data). */
    val ranked: List<Attempt> = attempts.filter { it.comparable }.sortedBy { if (byFuel) it.adjustedFuelMl!! else it.stats.durationS }

    val best: Attempt? = ranked.firstOrNull()

    fun adjustedFuel(c: ClimbStats): Double? {
        val fuel = c.fuelMl ?: return null
        val vIn = (c.entryKmh ?: return fuel) / 3.6
        val vOut = (c.exitKmh ?: return fuel) / 3.6
        val kinetic = 0.5 * massKg * (vIn * vIn - vOut * vOut)
        val potential = massKg * G * (refGainM - c.gainM)
        // Never below zero: a huge speed loss can't mean the climb produced fuel.
        return (fuel + joulesToMl(kinetic + potential)).coerceAtLeast(0.0)
    }

    /** How the adjustment changed this attempt, in mL (for display). */
    fun adjustmentMl(a: Attempt): Double? = a.adjustedFuelMl?.let { adj -> a.stats.fuelMl?.let { adj - it } }

    private fun median(v: List<Double>): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
