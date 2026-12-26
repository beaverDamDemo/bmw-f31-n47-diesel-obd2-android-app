package io.github.beaverdamdemo.dieselobd.ui

import io.github.beaverdamdemo.dieselobd.obd.EngineType

/**
 * Looks of the full-screen rev counter (Live tab → RPM), in the order the style button goes through.
 * The enum name is what gets saved, so entries can be reordered but not renamed.
 *
 * @param dieselMax end of the scale for a diesel; petrol engines get [MAX_RPM]; a red line set for the car can make both longer
 */
enum class RpmStyle(val label: String, val dieselMax: Int) {
    BAVARIAN("Night cluster", 5500),
    GOLD("Gold", 5000),
    MOBY_DICK("935 Moby Dick", 6000),
    LED_RING("LED ring", 5000),
    IVORY("Vintage ivory", 5000),
    LED_DIAL("Dial + LEDs", 5000),
    CARBON("Carbon", 5500),
    LED_TURBINE("LED turbine", 5000),
    WHITE_RACE("White race", 6000),
    COCKPIT("Digital cockpit", 5000),
    LED_DOTS("LED dots", 5000),
    TITANIUM("Titanium", 5500),
    HURACAN("Lamborghini", 6000),
    FERRARI("Ferrari", 6000),
    PORSCHE_992("Porsche 911", 5000),
    PORSCHE_962("Porsche 962", 6000),
    F1_1985("Formula 1 1985", 6000),
    F40("Ferrari F40", 5000),
    F50("Ferrari F50", 6000),
    EB110("Bugatti EB110", 6000),
    COCKPIT_FAN("Violet cockpit", 5000),
    COCKPIT_HORIZON("Horizon cockpit", 5000);

    fun next(): RpmStyle = entries[(ordinal + 1) % entries.size]
    fun previous(): RpmStyle = entries[(ordinal + entries.size - 1) % entries.size]

    /** @param redline red line set for the car, null = typical for the engine type */
    fun scale(engine: EngineType, redline: Int? = null): RpmScale {
        val normal = if (engine == EngineType.PETROL) MAX_RPM else dieselMax
        // At least 500 rpm of red zone, ending on a full thousand.
        val max = if (redline == null) normal else maxOf(normal, (redline + 500 + 999) / 1000 * 1000)
        return when (this) {
            // Like the real one: 0 at the bottom, low revs squeezed together, the working range stretched.
            MOBY_DICK -> RpmScale(0 to 180f, 1000 to 212f, 2000 to 244f, 3000 to 290f, max to 440f)
            IVORY -> RpmScale(0 to -140f, max to 140f)
            COCKPIT -> RpmScale(0 to -120f, max to 120f)
            LED_RING, LED_TURBINE, LED_DOTS -> RpmScale(0 to -135f, max to 135f)
            // Like the real ones: 0 at the bottom, the end of the scale at 3 o'clock, digits in the free corner.
            HURACAN -> RpmScale(0 to 165f, max to 450f)
            FERRARI -> RpmScale(0 to 180f, max to 450f)
            PORSCHE_992 -> RpmScale(0 to -115f, max to 115f)
            // Needle rests pointing down, the free corner is at the lower right.
            PORSCHE_962 -> RpmScale(0 to 190f, max to 440f)
            // Nobody looks at low revs in a race: the first 2000 are squeezed together.
            F1_1985 -> RpmScale(0 to 200f, 2000 to 240f, max to 500f)
            F40 -> RpmScale(0 to -118f, max to 118f)
            // Like the real one: 0 straight down, the free corner at the lower right.
            F50 -> RpmScale(0 to 180f, max to 405f)
            EB110 -> RpmScale(0 to -138f, max to 112f)
            COCKPIT_FAN -> RpmScale(0 to -135f, max to 135f)
            COCKPIT_HORIZON -> RpmScale(0 to -90f, max to 90f)
            GOLD -> RpmScale(0 to -125f, max to 125f)
            else -> RpmScale(0 to -130f, max to 130f)
        }
    }

    companion object {
        /** No scale goes further than this unless the car has its own red line. */
        const val MAX_RPM = 6000

        fun byName(name: String?): RpmStyle = entries.firstOrNull { it.name == name } ?: BAVARIAN
    }
}

/**
 * Where a dial puts each rpm: (rpm, degrees clockwise from 12 o'clock) in rising order, linear in
 * between. Angles may go past 360 so they always rise.
 */
class RpmScale(private vararg val stops: Pair<Int, Float>) {
    val max: Int = stops.last().first

    /** Needle angle; revs outside the scale rest on its end stops. */
    fun angle(rpm: Float): Float {
        val v = rpm.coerceIn(0f, max.toFloat())
        val i = stops.indexOfFirst { it.first >= v }.coerceAtLeast(1)
        val (r0, a0) = stops[i - 1]
        val (r1, a1) = stops[i]
        return a0 + (a1 - a0) * (v - r0) / (r1 - r0)
    }

    /** 0..1 along the scale, for bars. */
    fun fraction(rpm: Float): Float = (rpm / max).coerceIn(0f, 1f)
}

/** Where the amber and the red zone start on the rev counter. */
data class RpmZones(val warn: Int, val red: Int) {
    companion object {
        /** Red lines that can be set for a car. */
        val REDLINE_RANGE = 3000..9000

        /** With a [redline] set for the car the amber zone keeps its usual length before it. */
        fun of(engine: EngineType, redline: Int? = null): RpmZones {
            val usual = if (engine == EngineType.PETROL) RpmZones(warn = 5000, red = 5500) else RpmZones(warn = 3000, red = 4000)
            return if (redline == null) usual else RpmZones(warn = redline - (usual.red - usual.warn), red = redline)
        }
    }
}
