package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids

/**
 * Engine efficiency per RPM × load cell: work at the wheels ÷ energy in the fuel burned.
 *
 * Work at the wheels is estimated from physics, twice a second:
 *   climbing      m · g · v · grade      (grade from the smoothed altitude, see [ClimbDetector])
 *   accelerating  m · a · v
 *   air           ½ · ρ · CdA · v³
 *   rolling       Crr · m · g · v
 * Fuel energy = fuel flow (L/h, the car's or the app's petrol calculation) × [FUEL_J_PER_L].
 *
 * Per cell the app keeps sums of the physics terms *without* the mass, so the car + driver
 * weight (a setting) can change without going through the rides again. Efficiency of a cell
 * = sum of wheel energy ÷ sum of fuel energy: single moments are noisy (speed in whole km/h,
 * GPS/barometer altitude), but over minutes they average out.
 *
 * Only moments with fuel flowing, the foot on the pedal, at least [MIN_KMH] and no gear change
 * count: braking, coasting (fuel cut) and clutch moments would say nothing about the engine.
 *
 * Pure logic, no Android: covered by unit tests.
 */
class EfficiencyMap private constructor(private val sums: DoubleArray) {
    constructor() : this(DoubleArray(CELLS * FIELDS))

    companion object {
        /** Bump when the calculation changes, so stored rides are processed again. */
        const val VERSION = 1

        const val RPM_MIN = 500.0
        const val RPM_STEP = 250.0
        const val RPM_BINS = 24 // 500 .. 6500
        const val LOAD_STEP = 10.0
        const val LOAD_BINS = 10
        const val CELLS = RPM_BINS * LOAD_BINS
        val RPM_MAX = RPM_MIN + RPM_STEP * RPM_BINS

        const val FUEL_J_PER_L = 32.0e6
        const val G = 9.81
        const val AIR_DENSITY = 1.2
        /** Drag area of a 2012 Polo (Cd ≈ 0.32 × frontal area ≈ 2.1 m²). */
        const val CDA_M2 = 0.65
        const val ROLLING = 0.012
        const val MIN_KMH = 10.0
        const val MIN_PEDAL = 3.0
        /** A cell needs this much time before its efficiency is shown. */
        const val MIN_CELL_S = 60.0
        /** Acceleration and grade are measured over this many samples before and after (±2 s). */
        private const val ACCEL_SPAN = 4
        private const val GRADE_SPAN_M = 40.0

        // Sums kept per cell.
        private const val SECONDS = 0
        private const val FUEL_J = 1
        private const val CLIMB = 2   // Σ g · v · grade · dt       (× mass = J)
        private const val ACCEL = 3   // Σ a · v · dt               (× mass = J)
        private const val V3 = 4      // Σ v³ · dt                  (× ½ρCdA = J)
        private const val V = 5       // Σ v · dt                   (× Crr · m · g = J)
        const val FIELDS = 6

        fun rpmBin(rpm: Double) = ((rpm - RPM_MIN) / RPM_STEP).toInt().coerceIn(0, RPM_BINS - 1)
        fun loadBin(load: Double) = (load / LOAD_STEP).toInt().coerceIn(0, LOAD_BINS - 1)
        fun cell(rpmBin: Int, loadBin: Int) = loadBin * RPM_BINS + rpmBin

        fun rpmLabel(bin: Int) = "%.0f–%.0f rpm".format(RPM_MIN + bin * RPM_STEP, RPM_MIN + (bin + 1) * RPM_STEP)
        fun loadLabel(bin: Int) = "%.0f–%.0f %% load".format(bin * LOAD_STEP, (bin + 1) * LOAD_STEP)

        /** Sums for one ride. Needs altitude for the grade; without it the ride adds nothing. */
        fun fromSamples(samples: List<Sample>): EfficiencyMap {
            val map = DoubleArray(CELLS * FIELDS)
            val n = samples.size
            if (n < 2 * ACCEL_SPAN + 1) return EfficiencyMap(map)
            val alt = ClimbDetector.analyse(samples).altitude
            if (alt.none { !it.isNaN() }) return EfficiencyMap(map)
            val v = DoubleArray(n) { (samples[it].values[Pids.SPEED.key] ?: Double.NaN) / 3.6 }
            val dist = DoubleArray(n)
            for (i in 1 until n) {
                val dt = ((samples[i].tMs - samples[i - 1].tMs) / 1000.0).coerceIn(0.0, 2.0)
                dist[i] = dist[i - 1] + (v[i].takeUnless { it.isNaN() } ?: 0.0) * dt
            }
            var back = 0
            var ahead = 0
            for (i in ACCEL_SPAN until n - ACCEL_SPAN) {
                val s = samples[i]
                val dt = ((samples[i + 1].tMs - s.tMs) / 1000.0).coerceIn(0.0, 2.0)
                if (dt <= 0) continue
                val vals = s.values
                val speed = v[i]
                if (speed.isNaN() || speed * 3.6 < MIN_KMH) continue
                val rpm = vals[Pids.RPM.key] ?: continue
                val load = vals[Pids.LOAD.key] ?: continue
                val fuelLh = vals[DerivedKeys.FUEL_CALC] ?: vals[Pids.FUEL_RATE.key] ?: continue
                if (fuelLh <= 0.1) continue // fuel cut or idle
                val pedal = vals[Pids.PEDAL.key]
                if (pedal != null && pedal < MIN_PEDAL) continue
                if ((vals[DerivedKeys.GEAR_SHIFT] ?: 0.0) != 0.0) continue

                // Acceleration over ±2 s (speed comes in whole km/h, so one step is too noisy).
                val v0 = v[i - ACCEL_SPAN]; val v1 = v[i + ACCEL_SPAN]
                val span = (samples[i + ACCEL_SPAN].tMs - samples[i - ACCEL_SPAN].tMs) / 1000.0
                if (v0.isNaN() || v1.isNaN() || span <= 0 || span > 6) continue
                val accel = (v1 - v0) / span

                // Grade over ±40 m of road.
                while (back < i && dist[i] - dist[back + 1] >= GRADE_SPAN_M) back++
                if (ahead < i) ahead = i
                while (ahead < n - 1 && dist[ahead] - dist[i] < GRADE_SPAN_M) ahead++
                val run = dist[ahead] - dist[back]
                if (run < GRADE_SPAN_M || alt[ahead].isNaN() || alt[back].isNaN()) continue
                val grade = (alt[ahead] - alt[back]) / run

                val c = cell(rpmBin(rpm), loadBin(load)) * FIELDS
                map[c + SECONDS] += dt
                map[c + FUEL_J] += fuelLh / 3600.0 * FUEL_J_PER_L * dt
                map[c + CLIMB] += G * speed * grade * dt
                map[c + ACCEL] += accel * speed * dt
                map[c + V3] += speed * speed * speed * dt
                map[c + V] += speed * dt
            }
            return EfficiencyMap(map)
        }

        /** Rebuilds a map from stored sums ([FIELDS] values per cell, cell by cell). */
        fun fromSums(sums: DoubleArray): EfficiencyMap {
            require(sums.size == CELLS * FIELDS)
            return EfficiencyMap(sums.copyOf())
        }
    }

    /** One cell's result for a given car + driver weight. */
    data class Cell(
        val rpmBin: Int,
        val loadBin: Int,
        val seconds: Double,
        /** Wheel energy ÷ fuel energy, 0–1 (may stray outside on very little data). */
        val efficiency: Double,
        val fuelKw: Double,
        val wheelKw: Double,
    )

    fun sums(): DoubleArray = sums.copyOf()

    fun plus(other: EfficiencyMap): EfficiencyMap = EfficiencyMap(DoubleArray(sums.size) { sums[it] + other.sums[it] })

    val totalS: Double get() = (0 until CELLS).sumOf { sums[it * FIELDS + SECONDS] }

    fun cellAt(rpmBin: Int, loadBin: Int, massKg: Double): Cell? {
        val c = cell(rpmBin, loadBin) * FIELDS
        val secs = sums[c + SECONDS]
        val fuel = sums[c + FUEL_J]
        if (secs <= 0 || fuel <= 0) return null
        val wheel = massKg * (sums[c + CLIMB] + sums[c + ACCEL]) +
            0.5 * AIR_DENSITY * CDA_M2 * sums[c + V3] +
            ROLLING * massKg * G * sums[c + V]
        return Cell(rpmBin, loadBin, secs, wheel / fuel, fuel / secs / 1000, wheel / secs / 1000)
    }

    /** Cells with enough data, best first. */
    fun ranked(massKg: Double, minSeconds: Double = MIN_CELL_S): List<Cell> =
        (0 until LOAD_BINS).flatMap { l -> (0 until RPM_BINS).mapNotNull { r -> cellAt(r, l, massKg) } }
            .filter { it.seconds >= minSeconds }
            .sortedByDescending { it.efficiency }

    /** Efficiency over everything recorded (all cells together). */
    fun overall(massKg: Double): Double? {
        var wheel = 0.0
        var fuel = 0.0
        for (l in 0 until LOAD_BINS) for (r in 0 until RPM_BINS) {
            val c = cellAt(r, l, massKg) ?: continue
            wheel += c.wheelKw * c.seconds
            fuel += c.fuelKw * c.seconds
        }
        return if (fuel > 0) wheel / fuel else null
    }
}
