package io.github.beaverdamdemo.dieselobd.data

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * The gears of one car, learned from its rides: in a gear, rpm ÷ speed is a fixed number, so the
 * readings of many kilometres pile up at one value per gear. Standard OBD2 has no gear value.
 *
 * @param ratios rpm per km/h of each gear found, lowest gear first
 * @param first number of the first one (1st is often too short to be seen: then it starts at 2)
 *
 * Pure logic, no Android: covered by unit tests.
 */
class GearTable(val ratios: List<Double>, val first: Int) {

    /** The gear being driven in, or null between gears, in neutral or with the clutch pressed. */
    fun gear(rpm: Double?, speedKmh: Double?): Int? {
        if (rpm == null || speedKmh == null || speedKmh < MIN_KMH || rpm < MIN_RPM) return null
        val r = rpm / speedKmh
        val i = ratios.indices.minByOrNull { abs(ln(r / ratios[it])) } ?: return null
        return (first + i).takeIf { abs(ln(r / ratios[i])) <= TOLERANCE }
    }

    companion object {
        const val MIN_KMH = 8.0
        const val MIN_RPM = 1000.0
        private const val TOLERANCE = 0.07
        private const val BIN = 0.025
        private const val MIN_READINGS = 600 // 5 minutes of driving in gear
        /** Neighbouring gears are at least ~15 % apart. */
        private const val MIN_APART = 0.13

        /** @param readings (rpm, km/h) in the order they were recorded; null while there is too little to tell. */
        fun learn(readings: Sequence<Pair<Double, Double>>): GearTable? {
            val bins = HashMap<Int, Int>()
            var n = 0
            var last: Double? = null
            for ((rpm, v) in readings) {
                val r = if (v >= MIN_KMH && rpm >= MIN_RPM) rpm / v else null
                val l = last
                if (r != null && l != null && abs(r / l - 1) < 0.04) {
                    bins.merge((ln(r) / BIN).roundToInt(), 1, Int::plus)
                    n++
                }
                last = r
            }
            if (n < MIN_READINGS) return null
            fun smooth(k: Int) = ((bins[k - 1] ?: 0) + 2 * (bins[k] ?: 0) + (bins[k + 1] ?: 0)) / 4.0
            val peaks = ArrayList<Int>()
            for (k in bins.keys.sortedByDescending { smooth(it) }) {
                if (smooth(k) < maxOf(4.0, n * 0.002)) break
                if (smooth(k) >= smooth(k - 1) && smooth(k) >= smooth(k + 1) && peaks.all { abs(k - it) * BIN > MIN_APART }) peaks += k
            }
            val ratios = peaks.sortedDescending().map { exp(it * BIN) }
            // 1st gear is about 105–145 rpm per km/h in nearly every car, 2nd about 60–85.
            val first = when (ratios.firstOrNull() ?: return null) {
                in 95.0..200.0 -> 1
                in 55.0..95.0 -> 2
                else -> return null
            }
            return GearTable(ratios, first).takeIf { ratios.size in 3..10 }
        }
    }
}
