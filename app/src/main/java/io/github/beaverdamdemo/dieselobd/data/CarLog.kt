package io.github.beaverdamdemo.dieselobd.data

import io.github.beaverdamdemo.dieselobd.debug.DebugLog
import io.github.beaverdamdemo.dieselobd.obd.EngineType

/**
 * Links rides recorded before cars were saved to a car, using what was recorded:
 * - old demo rides by the demo adapter's name;
 * - real rides by their values: diesel-only (injection quantity, EGR, DPF…) or petrol-only
 *   (lambda, fuel trims, ignition timing…) – see [CarIdentity.engineFromRecordedValues].
 * If exactly one known car (with a VIN) has that engine type, the ride goes to it; otherwise to
 * a car known only by its engine type, which takes over the VIN when the real car connects.
 *
 * Also works out whether each car has a turbo, from its rides' boost (see [CarIdentity.turboFromBoost]).
 */
object CarLog {
    private val lock = Any()

    fun ensureRideCars(db: RideDatabase) = synchronized(lock) {
        val pending = db.ridesWithoutCar()
        if (pending.isEmpty()) return@synchronized
        val keys = CarIdentity.DIESEL_KEYS + CarIdentity.PETROL_KEYS
        var linked = 0
        for ((rideId, device) in pending) {
            runCatching {
                val demoVin = CarIdentity.demoVin(device)
                val carId = if (demoVin != null) {
                    val engine = if (demoVin.startsWith("WVW")) EngineType.PETROL else EngineType.DIESEL
                    db.carFor(demoVin, engine, demo = true)
                } else {
                    val engine = CarIdentity.engineFromRecordedValues(db.valueCounts(rideId, keys))
                    val real = db.cars().filter { it.vin != null && it.engine == engine && !it.isDemo }
                    real.singleOrNull()?.id ?: db.carFor(null, engine)
                }
                db.setRideCar(rideId, carId)
                linked++
            }
        }
        DebugLog.event("Cars: linked $linked older ride(s) to a car from their recorded values")
    }

    /** Turbo or not from one ride's boost; call after the ride is saved. */
    fun updateTurbo(db: RideDatabase, rideId: Long) = synchronized(lock) {
        val car = db.ride(rideId)?.carId?.let { db.car(it) } ?: return@synchronized
        if (car.turbo == true) return@synchronized
        val (maxBoost, hard) = db.boostStats(rideId)
        val turbo = CarIdentity.mergeTurbo(car.turbo, CarIdentity.turboFromBoost(maxBoost, hard))
        if (turbo != null && turbo != car.turbo) {
            db.setCarTurbo(car.id, turbo)
            DebugLog.event("Cars: ${car.label} -> ${if (turbo) "turbo" else "no turbo"} (ride $rideId, max boost ${maxBoost?.let { "%.2f".format(it) }} bar)")
        }
    }

    /** Cars whose turbo isn't known yet: look through their recorded rides (newest first). */
    fun ensureTurbo(db: RideDatabase) {
        for (car in db.cars().filter { it.turbo == null }) {
            for (rideId in db.rideIdsOfCar(car.id).take(MAX_RIDES_TO_CHECK)) {
                updateTurbo(db, rideId)
                if (db.car(car.id)?.turbo == true) break
            }
        }
    }

    /** Enough to find one ride with hard driving; keeps the first start quick. */
    private const val MAX_RIDES_TO_CHECK = 50
}
