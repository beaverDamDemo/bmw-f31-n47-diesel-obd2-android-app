package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Where the altitude used for climb detection came from. */
enum class AltitudeSource(val label: String) { BAROMETER("phone barometer"), GPS("GPS"), NONE("none") }

/** One detected climb and how it was driven. Nullable values were not recorded in the ride. */
data class ClimbStats(
    val startMs: Long,
    val endMs: Long,
    val gainM: Double,
    val lengthM: Double,
    val startLat: Double?,
    val startLon: Double?,
    val endLat: Double?,
    val endLon: Double?,
    /** Speed when the climb starts and ends (momentum in and out). */
    val entryKmh: Double?,
    val exitKmh: Double?,
    val minKmh: Double?,
    /** Fuel burned on the climb in millilitres; null when the car gives no fuel flow (BMW). */
    val fuelMl: Double?,
    val avgRpm: Double?,
    val maxRpm: Double?,
    val avgPedal: Double?,
    val avgLoad: Double?,
    /** Seconds with the pedal at 90 % or more. */
    val fullThrottleS: Double,
    val gearShifts: Int,
    /** Typical RPM per km/h on the climb (the median): tells which gear was used most. */
    val rpmPerKmh: Double?,
    /** Share of the climb with the engine running rich (enrichment), 0–1; null without lambda. */
    val richShare: Double?,
    val avgTimingAdv: Double?,
    val avgIat: Double?,
    /** Seconds below 5 km/h (traffic, junction): such attempts don't compare well. */
    val stoppedS: Double,
    val altitudeSource: AltitudeSource,
) {
    val durationS: Double get() = (endMs - startMs) / 1000.0
    val avgGradePct: Double get() = if (lengthM > 0) gainM / lengthM * 100 else 0.0
    val avgKmh: Double? get() = if (durationS > 0) lengthM / durationS * 3.6 else null
    /** Fuel per 100 m of height gained – compares climbs of different heights. */
    val mlPer100mGain: Double? get() = fuelMl?.takeIf { gainM > 0 }?.let { it / gainM * 100 }
}

/** Result of [ClimbDetector.analyse]: smoothed altitude per sample (for charts) and the climbs. */
class ClimbAnalysis(
    /** Smoothed altitude for every sample, NaN where unknown. */
    val altitude: DoubleArray,
    val source: AltitudeSource,
    val climbs: List<ClimbStats>,
)

/**
 * Finds climbs in a ride: stretches where the road rises at least [MIN_GAIN_M] over at least
 * [MIN_LENGTH_M] at an average of at least [MIN_GRADE_PCT].
 *
 * 1. Altitude per sample from the phone barometer if the ride has it, else GPS altitude.
 * 2. Altitude as a function of distance driven (so standing at a light doesn't stretch it),
 *    resampled every [STEP_M] metres and smoothed.
 * 3. Valleys and peaks with hysteresis: a climb continues until the road drops more than a few
 *    metres, so short flat bits or dips inside a long climb don't cut it in two.
 * 4. Flat ends are trimmed, then the samples of the climb are summarised in [ClimbStats].
 *
 * Pure logic, no Android: covered by unit tests.
 */
object ClimbDetector {
    /** Bump when the detection changes, so stored rides are analysed again. */
    const val VERSION = 1

    const val MIN_GAIN_M = 30.0
    const val MIN_LENGTH_M = 500.0
    const val MIN_GRADE_PCT = 3.0
    const val STEP_M = 10.0
    /** Below this a sample counts as standing still. */
    private const val STOPPED_KMH = 5.0
    /** Ends of a climb flatter than this (over [TRIM_WINDOW_M]) are cut off. */
    private const val TRIM_GRADE_PCT = 1.5
    private const val TRIM_WINDOW_M = 100.0
    /** GPS altitude from fixes worse than this is ignored. */
    private const val MAX_GPS_ACCURACY_M = 25.0

    private class Tuning(val smoothHalfWindowM: Double, val hysteresisM: Double)
    private val BARO = Tuning(smoothHalfWindowM = 40.0, hysteresisM = 4.0)
    private val GPS = Tuning(smoothHalfWindowM = 120.0, hysteresisM = 8.0)

    fun analyse(samples: List<Sample>): ClimbAnalysis {
        val n = samples.size
        val nanAlt = DoubleArray(n) { Double.NaN }
        if (n < 2) return ClimbAnalysis(nanAlt, AltitudeSource.NONE, emptyList())

        // 1. Raw altitude per sample.
        val baroCount = samples.count { it.values[DerivedKeys.PHONE_ALT] != null }
        val source = when {
            baroCount >= n / 2 -> AltitudeSource.BAROMETER
            samples.count { it.alt != null } >= n / 2 -> AltitudeSource.GPS
            else -> return ClimbAnalysis(nanAlt, AltitudeSource.NONE, emptyList())
        }
        val tuning = if (source == AltitudeSource.BAROMETER) BARO else GPS
        val rawAlt = DoubleArray(n) { i ->
            val s = samples[i]
            when (source) {
                AltitudeSource.BAROMETER -> s.values[DerivedKeys.PHONE_ALT]
                else -> s.alt?.takeIf { (s.gpsAccuracy ?: 0.0) <= MAX_GPS_ACCURACY_M }
            } ?: Double.NaN
        }

        // 2. Distance driven up to each sample.
        val dist = DoubleArray(n)
        for (i in 1 until n) {
            val dt = ((samples[i].tMs - samples[i - 1].tMs) / 1000.0).coerceIn(0.0, 2.0)
            val v = speedKmh(samples[i]) ?: speedKmh(samples[i - 1]) ?: 0.0
            dist[i] = dist[i - 1] + v / 3.6 * dt
        }
        val total = dist[n - 1]
        if (total < MIN_LENGTH_M) return ClimbAnalysis(perSample(rawAlt, dist, null, tuning), source, emptyList())

        // Altitude on an even distance grid (linear between samples that have one).
        val gridN = (total / STEP_M).toInt() + 1
        val grid = DoubleArray(gridN) { Double.NaN }
        run {
            var j = 0
            var prev = -1
            for (g in 0 until gridN) {
                val d = g * STEP_M
                while (j < n && dist[j] <= d) {
                    if (!rawAlt[j].isNaN()) prev = j
                    j++
                }
                var next = j
                while (next < n && rawAlt[next].isNaN()) next++
                grid[g] = when {
                    prev >= 0 && next < n && dist[next] > dist[prev] ->
                        rawAlt[prev] + (rawAlt[next] - rawAlt[prev]) * (d - dist[prev]) / (dist[next] - dist[prev])
                    prev >= 0 -> rawAlt[prev]
                    next < n -> rawAlt[next]
                    else -> Double.NaN
                }
            }
        }
        val smooth = movingAverage(grid, (tuning.smoothHalfWindowM / STEP_M).toInt())

        // 3. Valley → peak segments with hysteresis.
        val climbs = ArrayList<ClimbStats>()
        for ((a, b) in risingSegments(smooth, tuning.hysteresisM)) {
            // 4. Trim flat ends.
            val w = (TRIM_WINDOW_M / STEP_M).toInt()
            var s = a
            while (s + w < b && (smooth[s + w] - smooth[s]) / TRIM_WINDOW_M * 100 < TRIM_GRADE_PCT) s++
            var e = b
            while (e - w > s && (smooth[e] - smooth[e - w]) / TRIM_WINDOW_M * 100 < TRIM_GRADE_PCT) e--
            val gain = smooth[e] - smooth[s]
            val length = (e - s) * STEP_M
            if (gain < MIN_GAIN_M || length < MIN_LENGTH_M || gain / length * 100 < MIN_GRADE_PCT) continue
            val i0 = dist.indexOfFirst { it >= s * STEP_M }.coerceAtLeast(0)
            val i1 = dist.indexOfFirst { it >= e * STEP_M }.let { if (it < 0) n - 1 else it }
            if (i1 <= i0) continue
            climbs += stats(samples, i0, i1, gain, length, source)
        }
        return ClimbAnalysis(perSample(rawAlt, dist, smooth, tuning), source, climbs)
    }

    /** Smoothed altitude back on the samples (by distance), for the altitude chart. */
    private fun perSample(raw: DoubleArray, dist: DoubleArray, smoothGrid: DoubleArray?, @Suppress("UNUSED_PARAMETER") tuning: Tuning): DoubleArray {
        if (smoothGrid == null) return raw.copyOf()
        return DoubleArray(raw.size) { i -> smoothGrid[(dist[i] / STEP_M).toInt().coerceIn(0, smoothGrid.size - 1)] }
    }

    /** Centered moving average over ±[half] points, ignoring NaN. */
    fun movingAverage(x: DoubleArray, half: Int): DoubleArray {
        val out = DoubleArray(x.size)
        var sum = 0.0
        var cnt = 0
        var lo = 0
        var hi = -1
        for (i in x.indices) {
            val wantHi = min(x.size - 1, i + half)
            while (hi < wantHi) { hi++; if (!x[hi].isNaN()) { sum += x[hi]; cnt++ } }
            val wantLo = max(0, i - half)
            while (lo < wantLo) { if (!x[lo].isNaN()) { sum -= x[lo]; cnt-- }; lo++ }
            out[i] = if (cnt > 0) sum / cnt else Double.NaN
        }
        return out
    }

    /**
     * Index pairs (valley, peak) of every rise of at least [h] metres, where a rise only ends
     * when the altitude has dropped [h] below its highest point.
     */
    fun risingSegments(alt: DoubleArray, h: Double): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var climbing = false
        var minIdx = -1
        var maxIdx = -1
        for (i in alt.indices) {
            val v = alt[i]
            if (v.isNaN()) continue
            if (!climbing) {
                if (minIdx < 0 || v < alt[minIdx]) minIdx = i
                if (v - alt[minIdx] >= h) { climbing = true; maxIdx = i }
            } else {
                if (v > alt[maxIdx]) maxIdx = i
                if (alt[maxIdx] - v >= h) {
                    out += minIdx to maxIdx
                    climbing = false
                    minIdx = i
                }
            }
        }
        if (climbing) out += minIdx to maxIdx
        return out
    }

    private fun speedKmh(s: Sample): Double? = s.values[Pids.SPEED.key] ?: s.gpsSpeedKmh

    private fun stats(samples: List<Sample>, i0: Int, i1: Int, gain: Double, length: Double, source: AltitudeSource): ClimbStats {
        var fuelMl = 0.0
        var fuelTime = 0.0
        var time = 0.0
        val rpm = Avg(); val pedal = Avg(); val load = Avg(); val timing = Avg(); val iat = Avg()
        var maxRpm: Double? = null
        var fullThrottleS = 0.0
        var stoppedS = 0.0
        var richTime = 0.0
        var lambdaTime = 0.0
        val ratios = ArrayList<Double>()
        var minKmh: Double? = null
        for (i in i0 + 1..i1) {
            val s = samples[i]
            val dt = ((s.tMs - samples[i - 1].tMs) / 1000.0).coerceIn(0.0, 2.0)
            time += dt
            val v = s.values
            (v[DerivedKeys.FUEL_CALC] ?: v[Pids.FUEL_RATE.key])?.let { lh ->
                fuelMl += lh * dt / 3.6 // L/h × s → mL
                fuelTime += dt
            }
            v[Pids.RPM.key]?.let { rpm.add(it, dt); maxRpm = max(maxRpm ?: it, it) }
            v[Pids.PEDAL.key]?.let { pedal.add(it, dt); if (it >= 90) fullThrottleS += dt }
            v[Pids.LOAD.key]?.let { load.add(it, dt) }
            v[Pids.TIMING_ADV.key]?.let { timing.add(it, dt) }
            v[Pids.IAT.key]?.let { iat.add(it, dt) }
            v[DerivedKeys.KMH_PER_1000]?.let { if (it > 0) ratios += 1000 / it }
            speedKmh(s)?.let { kmh ->
                minKmh = min(minKmh ?: kmh, kmh)
                if (kmh < STOPPED_KMH) stoppedS += dt
            }
            // Enrichment: target lambda clearly below 1, or else the measured one.
            val lambdaCmd = v[Pids.LAMBDA_CMD.key]
            val lambda = v[Pids.LAMBDA.key] ?: v[Pids.LAMBDA_V.key]
            val rich = when {
                lambdaCmd != null -> lambdaCmd < 0.97
                lambda != null -> lambda < 0.95
                else -> null
            }
            if (rich != null) {
                lambdaTime += dt
                if (rich) richTime += dt
            }
        }
        val first = samples[i0]
        val last = samples[i1]
        val gpsFirst = samples.subList(i0, i1 + 1).firstOrNull { it.lat != null && it.lon != null }
        val gpsLast = samples.subList(i0, i1 + 1).lastOrNull { it.lat != null && it.lon != null }
        val shifts = RideDatabase.countShifts(samples.subList(i0, i1 + 1).map { it.values[DerivedKeys.GEAR_SHIFT] })
        return ClimbStats(
            startMs = first.tMs,
            endMs = last.tMs,
            gainM = gain,
            lengthM = length,
            startLat = gpsFirst?.lat, startLon = gpsFirst?.lon,
            endLat = gpsLast?.lat, endLon = gpsLast?.lon,
            entryKmh = speedKmh(first),
            exitKmh = speedKmh(last),
            minKmh = minKmh,
            // Fuel only counts if the flow was known for nearly the whole climb.
            fuelMl = fuelMl.takeIf { time > 0 && fuelTime >= 0.9 * time },
            avgRpm = rpm.value(),
            maxRpm = maxRpm,
            avgPedal = pedal.value(),
            avgLoad = load.value(),
            fullThrottleS = fullThrottleS,
            gearShifts = shifts,
            rpmPerKmh = ratios.sorted().let { if (it.isEmpty()) null else it[it.size / 2] },
            richShare = if (lambdaTime >= 0.5 * time && lambdaTime > 0) richTime / lambdaTime else null,
            avgTimingAdv = timing.value(),
            avgIat = iat.value(),
            stoppedS = stoppedS,
            altitudeSource = source,
        )
    }

    /** Time-weighted average. */
    private class Avg {
        private var sum = 0.0
        private var w = 0.0
        fun add(v: Double, dt: Double) { sum += v * dt; w += dt }
        fun value(): Double? = if (w > 0) sum / w else null
    }

    /** Distance in metres between two GPS points (equirectangular; fine for a few km). */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val x = Math.toRadians(lon2 - lon1) * kotlin.math.cos(Math.toRadians((lat1 + lat2) / 2))
        val y = Math.toRadians(lat2 - lat1)
        return r * kotlin.math.sqrt(x * x + y * y)
    }

    /**
     * True when two climbs start and end within [toleranceM] of each other: the same hill, same
     * direction. Generous, because where exactly a climb starts depends a little on how it was driven.
     */
    fun sameHill(a: ClimbStats, b: ClimbStats, toleranceM: Double = 250.0): Boolean {
        val pts = listOf(a.startLat, a.startLon, a.endLat, a.endLon, b.startLat, b.startLon, b.endLat, b.endLon)
        if (pts.any { it == null }) return false
        return distanceM(a.startLat!!, a.startLon!!, b.startLat!!, b.startLon!!) <= toleranceM &&
            distanceM(a.endLat!!, a.endLon!!, b.endLat!!, b.endLon!!) <= toleranceM &&
            abs(a.lengthM - b.lengthM) <= max(300.0, 0.3 * max(a.lengthM, b.lengthM))
    }
}
