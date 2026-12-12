package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.debug.DebugLog

/**
 * Keeps the climb log up to date: finds the climbs in a ride ([ClimbDetector]), puts each on a
 * hill (same start and end as an earlier climb = same hill, else a new one) and stores them.
 * Also keeps the efficiency map's per-ride sums ([EfficiencyMap]), which need the same altitude work.
 * Runs after every ride and, for rides recorded before this existed, when the log or map is opened.
 */
object ClimbLog {
    private val lock = Any()

    /** Finds and stores the climbs of one ride. Returns how many were found. */
    fun detect(db: RideDatabase, rideId: Long): Int = synchronized(lock) {
        val analysis = ClimbDetector.analyse(db.samples(rideId))
        val others = db.climbs().filter { it.rideId != rideId && it.hillId != null }
        val hillIds = ArrayList<Long?>()
        for ((i, c) in analysis.climbs.withIndex()) {
            val match = others.firstOrNull { ClimbDetector.sameHill(it.stats, c) }?.hillId
                // The same hill twice in one ride (e.g. a lap).
                ?: analysis.climbs.subList(0, i).indexOfFirst { ClimbDetector.sameHill(it, c) }.takeIf { it >= 0 }?.let { hillIds[it] }
            hillIds += match ?: if (c.startLat != null && c.endLat != null) db.createHill() else null
        }
        db.saveClimbs(rideId, analysis.climbs, hillIds, ClimbDetector.VERSION)
        if (analysis.climbs.isNotEmpty()) {
            DebugLog.event("Climbs: ${analysis.climbs.size} found in ride $rideId (altitude from ${analysis.source.label})")
        }
        analysis.climbs.size
    }

    /** Adds a ride to the efficiency map (see [EfficiencyMap]). */
    fun updateEfficiency(db: RideDatabase, rideId: Long) = synchronized(lock) {
        db.saveEfficiency(rideId, EfficiencyMap.fromSamples(db.samples(rideId)), EfficiencyMap.VERSION)
    }

    /** Puts every finished ride not yet in the efficiency map into it (except [skipRideId]). */
    fun ensureEfficiency(db: RideDatabase, skipRideId: Long? = null) {
        for (id in db.ridesNeedingEfficiency(EfficiencyMap.VERSION)) {
            if (id != skipRideId) runCatching { updateEfficiency(db, id) }
        }
    }

    /** Analyses every finished ride that hasn't been yet (except [skipRideId], e.g. the one recording). */
    fun ensureAll(db: RideDatabase, skipRideId: Long? = null) {
        for (id in db.ridesNeedingClimbs(ClimbDetector.VERSION)) {
            if (id != skipRideId) runCatching { detect(db, id) }
        }
    }
}
