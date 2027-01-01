package io.github.beaverdamdemo.dieselobd.data

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/**
 * The route for a picture that other people will see: everything within [HIDE_M] of where the ride
 * started or ended is left out (also when passing by later), so the picture doesn't show where
 * somebody lives or works. Pure logic, unit tested.
 */
object SharedRoute {
    const val HIDE_M = 1000.0
    private const val MIN_LENGTH_M = 1500.0
    private const val MAX_ACC_M = 50.0
    private const val MAX_GAP_MS = 20_000L

    /** Pieces of the route in metres (x east, y north) around its middle; empty when too little is left. */
    fun of(samples: List<Sample>): List<List<Pair<Double, Double>>> {
        val pts = samples.filter { it.lat != null && it.lon != null && (it.gpsAccuracy ?: 0.0) <= MAX_ACC_M }
        if (pts.size < 2) return emptyList()
        val lat0 = pts.map { it.lat!! }.average(); val lon0 = pts.map { it.lon!! }.average()
        val k = PI / 180 * 6_371_000
        fun xy(s: Sample) = (s.lon!! - lon0) * k * cos(lat0 * PI / 180) to (s.lat!! - lat0) * k
        fun far(a: Pair<Double, Double>, b: Pair<Double, Double>) = hypot(a.first - b.first, a.second - b.second)
        // The very first and last fix, good or not: both places must be covered.
        val all = samples.filter { it.lat != null && it.lon != null }
        val ends = listOf(xy(pts.first()), xy(pts.last()), xy(all.first()), xy(all.last()))
        val pieces = ArrayList<MutableList<Pair<Double, Double>>>()
        var lastMs = Long.MIN_VALUE / 2
        for (s in pts) {
            val p = xy(s)
            if (ends.any { far(it, p) < HIDE_M }) { lastMs = Long.MIN_VALUE / 2; continue }
            if (s.tMs - lastMs > MAX_GAP_MS) pieces += mutableListOf<Pair<Double, Double>>()
            pieces.last() += p
            lastMs = s.tMs
        }
        val good = pieces.filter { it.size >= 2 }
        val length = good.sumOf { piece -> piece.zipWithNext { a, b -> far(a, b) }.sum() }
        return if (length < MIN_LENGTH_M) emptyList() else good
    }
}
