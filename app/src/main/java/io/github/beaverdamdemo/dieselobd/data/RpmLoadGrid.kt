package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.obd.Pids

/**
 * Time spent in each RPM × engine-load cell: where the engine works most of the time.
 * RPM in 100 rpm columns from 500 to 5000, load (PID 0x04) in 10 % rows. Immutable: [plus]
 * returns a new grid, so it can sit in a StateFlow.
 *
 * Pure logic, no Android: covered by unit tests.
 */
class RpmLoadGrid private constructor(private val seconds: DoubleArray) {
    constructor() : this(DoubleArray(RPM_BINS * LOAD_BINS))

    companion object {
        const val RPM_MIN = 500.0
        const val RPM_STEP = 100.0
        const val RPM_BINS = 45 // 500 .. 5000
        const val LOAD_STEP = 10.0
        const val LOAD_BINS = 10 // 0 .. 100 %
        val RPM_MAX = RPM_MIN + RPM_STEP * RPM_BINS

        /** Engine counts as running from here (below = cranking / off). */
        const val MIN_RPM = 400.0

        fun rpmBin(rpm: Double) = ((rpm - RPM_MIN) / RPM_STEP).toInt().coerceIn(0, RPM_BINS - 1)
        fun loadBin(load: Double) = (load / LOAD_STEP).toInt().coerceIn(0, LOAD_BINS - 1)

        fun rpmLabel(bin: Int) = "%.0f–%.0f rpm".format(RPM_MIN + bin * RPM_STEP, RPM_MIN + (bin + 1) * RPM_STEP)
        fun loadLabel(bin: Int) = "%.0f–%.0f %% load".format(bin * LOAD_STEP, (bin + 1) * LOAD_STEP)

        /** Grid for a recorded ride; each sample counts for the time until the next one (max 2 s). */
        fun fromSamples(samples: List<Sample>): RpmLoadGrid {
            val g = DoubleArray(RPM_BINS * LOAD_BINS)
            for (i in samples.indices) {
                val s = samples[i]
                val rpm = s.values[Pids.RPM.key] ?: continue
                val load = s.values[Pids.LOAD.key] ?: continue
                if (rpm < MIN_RPM) continue
                val dt = if (i + 1 < samples.size) ((samples[i + 1].tMs - s.tMs) / 1000.0).coerceIn(0.0, 2.0) else 0.0
                g[loadBin(load) * RPM_BINS + rpmBin(rpm)] += dt
            }
            return RpmLoadGrid(g)
        }
    }

    val totalS: Double = seconds.sum()

    /** Seconds spent in a cell. */
    fun at(rpmBin: Int, loadBin: Int): Double = seconds[loadBin * RPM_BINS + rpmBin]

    fun plus(rpm: Double, load: Double, dtS: Double): RpmLoadGrid {
        if (rpm < MIN_RPM || dtS <= 0 || load.isNaN()) return this
        val g = seconds.copyOf()
        g[loadBin(load) * RPM_BINS + rpmBin(rpm)] += dtS
        return RpmLoadGrid(g)
    }

    /** The cell with the most time: (rpm bin, load bin, share of all time), or null if empty. */
    fun busiest(): Triple<Int, Int, Double>? {
        if (totalS <= 0) return null
        val i = seconds.indices.maxBy { seconds[it] }
        return Triple(i % RPM_BINS, i / RPM_BINS, seconds[i] / totalS)
    }

    /** Share of time at or above [load] %. */
    fun shareAtLoad(load: Double): Double {
        if (totalS <= 0) return 0.0
        val from = loadBin(load)
        var s = 0.0
        for (l in from until LOAD_BINS) for (r in 0 until RPM_BINS) s += at(r, l)
        return s / totalS
    }

    /** One-line summary, e.g. "Most time: 1300–1400 rpm at 20–30 % load (18 %) · 80 %+ load: 3 % of the time". */
    fun summary(): String? {
        val (r, l, share) = busiest() ?: return null
        return "Most time: %s at %s (%.0f %%) · 80 %%+ load: %.0f %% of the time".format(
            rpmLabel(r), loadLabel(l), share * 100, shareAtLoad(80.0) * 100,
        )
    }
}
