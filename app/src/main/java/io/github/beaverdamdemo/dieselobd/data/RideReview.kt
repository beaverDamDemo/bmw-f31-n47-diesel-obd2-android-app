package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids
import kotlin.math.roundToInt

/**
 * End-of-ride summary: how the car was driven. Calculated from the stored samples, so every ride
 * (old ones too) gets one; shown after the ride, on the ride page and at the top of the CSV.
 *
 * Pedal values are % of pedal travel (0 = released, 100 = floored), as recorded (see Pids.pedalTravel).
 *
 * Pure logic, no Android: covered by unit tests.
 */
data class RideReview(
    val movingS: Double,
    val standingS: Double,
    val distanceKm: Double,
    val avgMovingSpeedKmh: Double?,
    val maxSpeedKmh: Double?,
    // Throttle
    /** Average pedal (% of travel) while moving, 0 = never touched, 100 = floored all the time. */
    val avgPedalPct: Double?,
    /** Share of moving time with the foot on the pedal. */
    val onPedalShare: Double?,
    val halfPedalS: Double,
    val fullThrottleS: Double,
    val maxPedalPct: Double?,
    // RPM
    val avgRpm: Double?,
    val maxRpm: Double?,
    /** Share of engine-running time in each band of [RPM_BANDS]. */
    val rpmBandShares: List<Double>,
    // Driving hard
    /** Share of moving time with pedal >= 60 % or rpm >= 3500. */
    val hardShare: Double,
    val hardAccelerations: Int,
    val hardBrakings: Int,
    /** Seconds of high rpm or big pedal while coolant was below [COLD_COOLANT_C]. */
    val coldHardS: Double,
    /** 0 (very calm) to 100 (very hard). */
    val score: Int,
    val gearShifts: Int?,
) {
    val style: String get() = when {
        score < 10 -> "Gentle"
        score < 30 -> "Normal"
        score < 55 -> "Spirited"
        else -> "Hard"
    }

    /** Title + text lines, the same in the app and in the CSV. */
    fun lines(): List<Pair<String, String>> = buildList {
        add(
            "Driving" to listOfNotNull(
                "${dur(movingS)} moving",
                "${dur(standingS)} standing".takeIf { standingS >= 1 },
                "%.1f km".format(distanceKm),
                avgMovingSpeedKmh?.let { "avg %.0f km/h".format(it) },
                maxSpeedKmh?.let { "max %.0f km/h".format(it) },
            ).joinToString(" · ")
        )
        if (avgPedalPct != null) add(
            "Throttle" to listOfNotNull(
                "avg %.0f %% pedal while moving".format(avgPedalPct),
                onPedalShare?.let { "foot on pedal %.0f %% of the time".format(it * 100) },
                "over half pedal ${dur(halfPedalS)}",
                "full throttle ${dur(fullThrottleS)}",
                maxPedalPct?.let { "max %.0f %%".format(it) },
            ).joinToString(" · ")
        )
        if (avgRpm != null) add(
            "RPM" to (
                listOfNotNull("avg %.0f".format(avgRpm), maxRpm?.let { "max %.0f".format(it) }) +
                    RPM_BAND_LABELS.zip(rpmBandShares).map { (l, s) -> "$l %.0f %%".format(s * 100) }
                ).joinToString(" · ")
        )
        add(
            "Driving style" to listOf(
                "$style ($score/100)",
                "hard driving %.1f %% of the time".format(hardShare * 100),
                "$hardAccelerations hard acceleration${if (hardAccelerations == 1) "" else "s"}",
                "$hardBrakings hard braking${if (hardBrakings == 1) "" else "s"}",
                if (coldHardS >= 1) "pushed on a cold engine ${dur(coldHardS)}" else "no hard driving on a cold engine",
            ).joinToString(" · ")
        )
        gearShifts?.let { add("Gear changes" to "$it") }
    }

    companion object {
        const val MOVING_KMH = 3.0
        const val HARD_PEDAL = 0.6
        const val HARD_RPM = 3500.0
        /** m/s². A 320d flat out averages ~3.7 to 100 km/h; normal driving stays under ~1.5. */
        const val HARD_ACCEL = 2.5
        const val HARD_BRAKE = -3.0
        const val COLD_COOLANT_C = 70.0
        val RPM_BANDS = listOf(0.0, 1500.0, 2500.0, 3500.0)
        val RPM_BAND_LABELS = listOf("<1500", "1500–2500", "2500–3500", ">3500")

        private fun dur(s: Double): String {
            val t = s.roundToInt()
            return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, (t / 60) % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
        }

        /** Null when the ride is too short to say anything (< 10 samples). */
        fun from(samples: List<Sample>): RideReview? {
            if (samples.size < 10) return null
            val n = samples.size
            // Time each sample stands for (gaps capped so a pause doesn't count as driving).
            val dt = DoubleArray(n) { i -> if (i + 1 < n) ((samples[i + 1].tMs - samples[i].tMs) / 1000.0).coerceIn(0.0, 2.0) else 0.0 }
            fun speed(s: Sample) = s.values[Pids.SPEED.key] ?: s.gpsSpeedKmh
            fun rpm(s: Sample) = s.values[Pids.RPM.key]

            // Pedal is stored as % of travel (0 = released, 100 = floored); used here as 0..1.
            fun pedal(s: Sample) = s.values[Pids.PEDAL.key]?.let { (it / 100.0).coerceIn(0.0, 1.0) }

            var movingS = 0.0; var standingS = 0.0; var distance = 0.0; var maxSpeed: Double? = null
            var pedalSum = 0.0; var pedalTime = 0.0; var onPedal = 0.0; var half = 0.0; var fullS = 0.0; var maxPedal: Double? = null
            var rpmSum = 0.0; var rpmTime = 0.0; var maxRpm: Double? = null
            val bands = DoubleArray(RPM_BANDS.size)
            var hard = 0.0; var coldHard = 0.0

            for (i in 0 until n) {
                val s = samples[i]; val d = dt[i]
                val v = speed(s); val r = rpm(s); val p = pedal(s)
                val moving = v != null && v >= MOVING_KMH
                if (v != null) {
                    if (moving) movingS += d else standingS += d
                    distance += v * d / 3600.0
                    maxSpeed = maxOf(maxSpeed ?: v, v)
                }
                if (p != null) {
                    maxPedal = maxOf(maxPedal ?: p, p)
                    if (p >= 0.5) half += d
                    if (p >= 0.9) fullS += d
                    if (moving) {
                        pedalSum += p * d; pedalTime += d
                        if (p > 0.05) onPedal += d
                    }
                }
                if (r != null && r >= 400) {
                    rpmSum += r * d; rpmTime += d
                    maxRpm = maxOf(maxRpm ?: r, r)
                    bands[RPM_BANDS.indexOfLast { r >= it }] += d
                }
                val pushing = (p ?: 0.0) >= HARD_PEDAL || (r ?: 0.0) >= HARD_RPM
                if (moving && pushing) hard += d
                val coolant = s.values[Pids.COOLANT.key]
                if (pushing && coolant != null && coolant < COLD_COOLANT_C) coldHard += d
            }

            // Acceleration over ~2 s (speed comes in whole km/h, so shorter windows are too noisy).
            var accels = 0; var brakes = 0
            var lastAccel = Long.MIN_VALUE / 2; var lastBrake = Long.MIN_VALUE / 2
            var j = 0
            for (i in 0 until n) {
                while (j < n && samples[j].tMs - samples[i].tMs < 1_800) j++
                if (j >= n) break
                val span = (samples[j].tMs - samples[i].tMs) / 1000.0
                if (span > 3.0) continue
                val v0 = speed(samples[i]) ?: continue
                val v1 = speed(samples[j]) ?: continue
                val a = (v1 - v0) / 3.6 / span
                val t = samples[i].tMs
                // One event per push: a new one only after 5 s without hard acceleration.
                if (a >= HARD_ACCEL) { if (t - lastAccel > 5_000) accels++; lastAccel = t }
                if (a <= HARD_BRAKE) { if (t - lastBrake > 5_000) brakes++; lastBrake = t }
            }

            val hardShare = if (movingS > 0) hard / movingS else 0.0
            val eventsPer10Km = (accels + brakes) / maxOf(distance, 1.0) * 10
            val score = (minOf(60.0, hardShare * 100 * 6) + minOf(40.0, eventsPer10Km * 8)).roundToInt()

            val shiftFlags = samples.map { it.values[DerivedKeys.GEAR_SHIFT] }
            return RideReview(
                movingS = movingS,
                standingS = standingS,
                distanceKm = distance,
                avgMovingSpeedKmh = if (movingS > 0) samples.indices.filter { (speed(samples[it]) ?: 0.0) >= MOVING_KMH }
                    .sumOf { speed(samples[it])!! * dt[it] } / movingS else null,
                maxSpeedKmh = maxSpeed,
                avgPedalPct = if (pedalTime > 0) pedalSum / pedalTime * 100 else null,
                onPedalShare = if (pedalTime > 0) onPedal / pedalTime else null,
                halfPedalS = half,
                fullThrottleS = fullS,
                maxPedalPct = maxPedal?.times(100),
                avgRpm = if (rpmTime > 0) rpmSum / rpmTime else null,
                maxRpm = maxRpm,
                rpmBandShares = bands.map { if (rpmTime > 0) it / rpmTime else 0.0 },
                hardShare = hardShare,
                hardAccelerations = accels,
                hardBrakings = brakes,
                coldHardS = coldHard,
                score = score,
                gearShifts = if (shiftFlags.any { it != null }) RideDatabase.countShifts(shiftFlags) else null,
            )
        }
    }
}
