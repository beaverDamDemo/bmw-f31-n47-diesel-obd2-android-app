package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.debug.DebugLog
import io.github.beaverdamdemo.dieselobd.obd.Pids

/** What badges need to know about one ride; kept in the database because it is read from all samples. */
data class RideFacts(
    val rideId: Long,
    /** [RideReview.score]: 0 calm … 100 hard. */
    val score: Int?,
    val startCoolantC: Double?,
    /** Seconds of hard driving on a cold engine. */
    val coldHardS: Double,
    val startAmbientC: Double?,
    val maxAmbientC: Double?,
    val maxAltM: Double?,
) {
    companion object {
        const val VERSION = 1

        fun from(rideId: Long, samples: List<Sample>): RideFacts {
            val review = RideReview.from(samples)
            fun first(key: String) = samples.asSequence().take(120).mapNotNull { it.values[key] }.firstOrNull()
            // The 10th highest good reading: a single GPS jump must not earn a mountain.
            val alt = samples.filter { (it.gpsAccuracy ?: 99.0) <= 20 }.mapNotNull { it.alt }.sortedDescending().getOrNull(9)
            return RideFacts(
                rideId, review?.score, first(Pids.COOLANT.key), review?.coldHardS ?: 0.0,
                first(Pids.AMBIENT.key), samples.mapNotNull { it.values[Pids.AMBIENT.key] }.maxOrNull(), alt,
            )
        }
    }
}

/** One finished ride with everything badges are earned for. */
data class BadgeRide(val ride: Ride, val facts: RideFacts, val climbGainsM: List<Double>)

/** Totals and records over all rides so far. */
class BadgeTotals {
    var rides = 0; var km = 0.0; var climbedM = 0.0; var gentleRides = 0; var kindStarts = 0
    val cars = HashSet<Long>()
    var longestKm = 0.0; var highestM = Double.NEGATIVE_INFINITY; var biggestClimbM = 0.0
    var coldestC = Double.POSITIVE_INFINITY; var hottestC = Double.NEGATIVE_INFINITY
    var smoothest: Int? = null
    var longestRide: Ride? = null; var highestRide: Ride? = null; var climbRide: Ride? = null
    var coldestRide: Ride? = null; var smoothestRide: Ride? = null

    fun add(b: BadgeRide) {
        val r = b.ride; val f = b.facts
        if (r.distanceKm < MIN_KM) return
        rides++; km += r.distanceKm; climbedM += b.climbGainsM.sum()
        r.carId?.let { cars += it }
        if (r.distanceKm > longestKm) { longestKm = r.distanceKm; longestRide = r }
        f.maxAltM?.let { if (it > highestM) { highestM = it; highestRide = r } }
        b.climbGainsM.maxOrNull()?.let { if (it > biggestClimbM) { biggestClimbM = it; climbRide = r } }
        f.startAmbientC?.let { if (it < coldestC) { coldestC = it; coldestRide = r } }
        f.maxAmbientC?.let { hottestC = maxOf(hottestC, it) }
        if (f.score != null && r.distanceKm >= SMOOTH_KM) {
            if (f.score < GENTLE_SCORE) gentleRides++
            if (f.score < (smoothest ?: 101)) { smoothest = f.score; smoothestRide = r }
        }
        if (f.startCoolantC != null && f.startCoolantC < 50 && f.coldHardS < 1) kindStarts++
    }

    companion object {
        /** Shorter rides (moving the car in the yard) don't count. */
        const val MIN_KM = 1.0
        const val SMOOTH_KM = 10.0
        /** Same limit as "Gentle" in the drive review. */
        const val GENTLE_SCORE = 10
    }
}

/**
 * Badges, in the order they are shown. None rewards speed or hard driving, on purpose.
 * The enum name is what gets saved, so entries can be reordered but not renamed.
 * @param progress shown as a bar until earned; false for records such as the coldest start
 */
enum class Badge(
    val icon: String, val title: String, val how: String,
    val target: Double, val unit: String, val progress: Boolean, val value: (BadgeTotals) -> Double,
) {
    KM_100("🚗", "First 100 km", "Record 100 km in total", 100.0, "km", true, { it.km }),
    KM_1000("🛣️", "First 1000 km", "Record 1000 km in total", 1000.0, "km", true, { it.km }),
    KM_5000("🧭", "5000 km", "Record 5000 km in total", 5000.0, "km", true, { it.km }),
    KM_10000("🌍", "10 000 km", "Record 10 000 km in total", 10000.0, "km", true, { it.km }),
    RIDES_10("🔟", "10 rides", "Record 10 rides", 10.0, "rides", true, { it.rides.toDouble() }),
    RIDES_100("💯", "100 rides", "Record 100 rides", 100.0, "rides", true, { it.rides.toDouble() }),
    TRIP_100("🧳", "Day trip", "Drive 100 km in one ride", 100.0, "km", true, { it.longestKm }),
    TRIP_300("🗺️", "Long haul", "Drive 300 km in one ride", 300.0, "km", true, { it.longestKm }),
    ALT_1000("⛰️", "Above 1000 m", "Drive up to 1000 m altitude", 1000.0, "m", true, { it.highestM }),
    ALT_2000("🏔️", "Above 2000 m", "Drive up to 2000 m altitude", 2000.0, "m", true, { it.highestM }),
    CLIMB_300("📈", "Big climb", "Gain 300 m in one climb", 300.0, "m", true, { it.biggestClimbM }),
    EVEREST("🚩", "Everest", "Climb 8849 m in total", 8849.0, "m", true, { it.climbedM }),
    GENTLE_1("🪶", "Smooth drive", "A ride of 10 km or more rated Gentle", 1.0, "ride", false, { it.gentleRides.toDouble() }),
    GENTLE_10("🦢", "Smooth driver", "10 rides of 10 km or more rated Gentle", 10.0, "rides", true, { it.gentleRides.toDouble() }),
    KIND_10("💙", "Kind to the engine", "10 cold starts without hard driving until warm", 10.0, "starts", true, { it.kindStarts.toDouble() }),
    FROST("❄️", "Frosty start", "Start a ride at 0 °C or colder", 0.0, "°C", false, { -it.coldestC }),
    DEEP_FROST("🥶", "Deep freeze", "Start a ride at −10 °C or colder", 10.0, "°C", false, { -it.coldestC }),
    HEAT("☀️", "Heat wave", "Drive when it is 35 °C or hotter outside", 35.0, "°C", false, { it.hottestC }),
    TWO_CARS("🔑", "Two sets of keys", "Record rides with 2 cars", 2.0, "cars", true, { it.cars.size.toDouble() });

    companion object {
        fun byName(name: String): Badge? = entries.firstOrNull { it.name == name }
    }
}

data class EarnedBadge(val badge: Badge, val rideId: Long, val atMs: Long)

data class BadgeState(val totals: BadgeTotals, val earned: Map<Badge, EarnedBadge>)

/** Pure logic, no Android: covered by unit tests. */
object Badges {
    /** Goes through the rides in order of time, so each badge gets the ride it was earned on. */
    fun of(rides: List<BadgeRide>): BadgeState {
        val totals = BadgeTotals()
        val earned = LinkedHashMap<Badge, EarnedBadge>()
        for (r in rides.sortedBy { it.ride.startMs }) {
            totals.add(r)
            for (b in Badge.entries) {
                if (b !in earned && b.value(totals) >= b.target) earned[b] = EarnedBadge(b, r.ride.id, r.ride.endMs ?: r.ride.startMs)
            }
        }
        return BadgeState(totals, earned)
    }
}

/** Keeps the badges in the database up to date. Once earned a badge stays, even if its ride is deleted. */
object BadgeLog {
    private val lock = Any()

    fun update(db: RideDatabase, skipRideId: Long? = null): BadgeState = synchronized(lock) {
        val demo = db.cars().filter { it.isDemo }.map { it.id }.toSet()
        val rides = db.rides().filter { it.endMs != null && it.id != skipRideId && it.sampleCount > 0 && it.carId !in demo }
        val known = db.rideFacts(RideFacts.VERSION)
        val climbs = db.climbs().groupBy { it.rideId }
        val state = Badges.of(rides.map { r ->
            val facts = known[r.id] ?: RideFacts.from(r.id, db.samples(r.id)).also { db.saveRideFacts(it, RideFacts.VERSION) }
            BadgeRide(r, facts, climbs[r.id].orEmpty().map { it.stats.gainM })
        })
        val before = db.earnedBadges()
        val new = state.earned.values.filter { it.badge !in before }
        db.saveBadges(new)
        if (new.isNotEmpty()) DebugLog.event("Badges: ${new.joinToString { it.badge.title }}")
        BadgeState(state.totals, state.earned + before)
    }
}
