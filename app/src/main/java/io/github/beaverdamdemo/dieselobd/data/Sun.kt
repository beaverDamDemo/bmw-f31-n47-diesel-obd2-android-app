package io.github.beaverdamdemo.dieselobd.data

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** Where the sun is, for dimming the rev counter at night. Good to about 1°. Pure logic, unit tested. */
object Sun {
    /** Height of the sun above the horizon in degrees; negative = below. */
    fun elevation(timeMs: Long, lat: Double, lon: Double): Double {
        val rad = PI / 180
        val d = timeMs / 86_400_000.0 + 2440587.5 - 2451545.0 // days since 1 Jan 2000 12:00 UTC
        val g = (357.529 + 0.98560028 * d) * rad
        val q = 280.459 + 0.98564736 * d
        val l = (q + 1.915 * sin(g) + 0.020 * sin(2 * g)) * rad
        val e = 23.439 * rad
        val declination = asin(sin(e) * sin(l))
        val rightAscension = kotlin.math.atan2(cos(e) * sin(l), cos(l))
        val sidereal = (280.46062 + 360.98564737 * d + lon) * rad
        val h = sidereal - rightAscension
        return asin(sin(lat * rad) * sin(declination) + cos(lat * rad) * cos(declination) * cos(h)) / rad
    }

    /** 0 = day, 1 = dark (sun 6° below the horizon). Without a position the clock decides. */
    fun darkness(timeMs: Long, lat: Double?, lon: Double?, localHour: Int): Float =
        if (lat != null && lon != null) (-elevation(timeMs, lat, lon) / 6.0).coerceIn(0.0, 1.0).toFloat()
        else if (localHour >= 21 || localHour < 6) 1f else 0f
}
