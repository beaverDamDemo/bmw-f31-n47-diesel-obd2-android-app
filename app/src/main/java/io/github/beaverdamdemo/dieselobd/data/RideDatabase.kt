package io.github.beaverdamdemo.dieselobd.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import io.github.beaverdamdemo.dieselobd.obd.Pids
import io.github.beaverdamdemo.dieselobd.obd.SAMPLE_VALUE_KEYS

data class Ride(
    val id: Long,
    val startMs: Long,
    val endMs: Long?,
    val sampleCount: Int,
    val distanceKm: Double,
    val maxSpeed: Double?,
    val maxRpm: Double?,
    val device: String,
    /** The car it was recorded in (see [Car]); null only until [CarLog.ensureRideCars] ran. */
    val carId: Long? = null,
) {
    val durationMs: Long get() = (endMs ?: System.currentTimeMillis()) - startMs
}

/** A climb as stored: which ride, which hill (null = no GPS to match it). */
data class StoredClimb(val id: Long, val rideId: Long, val hillId: Long?, val stats: ClimbStats, val carId: Long? = null)

data class Sample(
    val tMs: Long,
    val lat: Double?,
    val lon: Double?,
    val alt: Double?,
    val gpsSpeedKmh: Double?,
    val gpsAccuracy: Double?,
    /** key -> value, keys from [SAMPLE_VALUE_KEYS]. Missing key = no fresh value. */
    val values: Map<String, Double>,
)

/**
 * Plain SQLite storage: one row per ride, one row per sample (2 per second).
 * An hour of driving is ~7200 rows, which SQLite handles easily.
 */
class RideDatabase(context: Context) : SQLiteOpenHelper(context, "rides.db", null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE rides (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                start_ms INTEGER NOT NULL,
                end_ms INTEGER,
                sample_count INTEGER NOT NULL DEFAULT 0,
                distance_km REAL NOT NULL DEFAULT 0,
                max_speed REAL,
                max_rpm REAL,
                device TEXT NOT NULL DEFAULT ''
            )"""
        )
        val valueCols = SAMPLE_VALUE_KEYS.joinToString(",\n") { "v_$it REAL" }
        db.execSQL(
            """CREATE TABLE samples (
                ride_id INTEGER NOT NULL REFERENCES rides(id) ON DELETE CASCADE,
                t_ms INTEGER NOT NULL,
                lat REAL, lon REAL, alt REAL, gps_speed REAL, gps_acc REAL,
                $valueCols
            )"""
        )
        db.execSQL("CREATE INDEX idx_samples_ride ON samples(ride_id, t_ms)")
        createClimbTables(db)
    }

    /** v9: climbs found in rides, grouped by hill. rides.climbs_v = detector version that last ran. */
    private fun createClimbTables(db: SQLiteDatabase) {
        // ride_id of a badge is only for information: a badge outlives its ride.
        db.execSQL("CREATE TABLE IF NOT EXISTS badges (id TEXT PRIMARY KEY, earned_ms INTEGER NOT NULL, ride_id INTEGER NOT NULL)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS ride_facts (
                ride_id INTEGER PRIMARY KEY, version INTEGER NOT NULL, score INTEGER, start_coolant REAL,
                cold_hard_s REAL NOT NULL, start_ambient REAL, max_ambient REAL, max_alt REAL
            )"""
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS hills (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS climbs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ride_id INTEGER NOT NULL,
                hill_id INTEGER,
                ${CLIMB_COLUMNS.joinToString(",\n") { "$it ${if (it in CLIMB_INT_COLUMNS) "INTEGER" else "REAL"}" }}
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_climbs_ride ON climbs(ride_id)")
        db.rawQuery("PRAGMA table_info(rides)", null).use { c ->
            val cols = buildSet { while (c.moveToNext()) add(c.getString(1)) }
            if ("climbs_v" !in cols) db.execSQL("ALTER TABLE rides ADD COLUMN climbs_v INTEGER NOT NULL DEFAULT 0")
            if ("eff_v" !in cols) db.execSQL("ALTER TABLE rides ADD COLUMN eff_v INTEGER NOT NULL DEFAULT 0")
        }
        // v11: the cars rides were recorded in.
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS cars (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                vin TEXT,
                engine INTEGER NOT NULL,
                name TEXT NOT NULL,
                mass_kg INTEGER,
                turbo INTEGER
            )"""
        )
        db.rawQuery("PRAGMA table_info(cars)", null).use { c ->
            val cols = buildSet { while (c.moveToNext()) add(c.getString(1)) }
            if ("turbo" !in cols) db.execSQL("ALTER TABLE cars ADD COLUMN turbo INTEGER")
            // v12: what the user set, and how to recognise a car without a VIN.
            if ("user_name" !in cols) db.execSQL("ALTER TABLE cars ADD COLUMN user_name TEXT")
            if ("redline" !in cols) db.execSQL("ALTER TABLE cars ADD COLUMN redline INTEGER")
            if ("signature" !in cols) db.execSQL("ALTER TABLE cars ADD COLUMN signature TEXT")
        }
        db.rawQuery("PRAGMA table_info(rides)", null).use { c ->
            val cols = buildSet { while (c.moveToNext()) add(c.getString(1)) }
            if ("car_id" !in cols) db.execSQL("ALTER TABLE rides ADD COLUMN car_id INTEGER")
        }
        // v10: efficiency map sums per ride and RPM × load cell (see EfficiencyMap).
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS eff_cells (
                ride_id INTEGER NOT NULL,
                cell INTEGER NOT NULL,
                ${(0 until EfficiencyMap.FIELDS).joinToString(", ") { "f$it REAL NOT NULL" }}
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_eff_ride ON eff_cells(ride_id)")
    }

    // ------------------------------------------------------------------ cars

    private fun readCars(where: String = "", args: Array<String>? = null): List<Car> = readableDatabase.rawQuery(
        "SELECT id, vin, engine, mass_kg, turbo, user_name, redline, signature FROM cars $where ORDER BY id", args,
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Car(
                    id = c.getLong(0),
                    vin = c.getString(1),
                    engine = EngineType.entries.getOrElse(c.getInt(2)) { EngineType.UNKNOWN },
                    massKg = if (c.isNull(3)) null else c.getInt(3),
                    turbo = if (c.isNull(4)) null else c.getInt(4) != 0,
                    name = c.getString(5),
                    redline = if (c.isNull(6)) null else c.getInt(6),
                    signature = c.getString(7),
                )
            )
        }
    }

    fun cars(): List<Car> = readCars()

    fun car(id: Long?): Car? = id?.let { readCars("WHERE id = ?", arrayOf(it.toString())).firstOrNull() }

    /** The car that is connected now (see [CarIdentity.match]), created on first sight. */
    @Synchronized
    fun carFor(vin: String?, engine: EngineType, demo: Boolean = false, signature: String? = null): Long {
        val db = writableDatabase
        CarIdentity.match(cars(), vin, engine, signature, demo)?.let { known ->
            val news = ContentValues().apply {
                if (known.vin == null && vin != null) put("vin", vin)
                if (signature != null && signature != known.signature) put("signature", signature)
            }
            if (news.size() > 0) db.update("cars", news, "id = ?", arrayOf(known.id.toString()))
            return known.id
        }
        return db.insert("cars", null, ContentValues().apply {
            vin?.let { put("vin", it) }
            signature?.let { put("signature", it) }
            put("engine", engine.ordinal)
            // Kept for older databases (NOT NULL); the app shows [Car.label] instead.
            put("name", CarIdentity.label(vin, engine, null))
        })
    }

    /** What the user can set for a car; null = back to automatic. */
    fun setCarDetails(id: Long, name: String?, massKg: Int?, redline: Int?) {
        writableDatabase.execSQL(
            "UPDATE cars SET user_name = ?, mass_kg = ?, redline = ? WHERE id = ?", arrayOf<Any?>(name, massKg, redline, id),
        )
    }

    fun setCarTurbo(id: Long, turbo: Boolean) {
        writableDatabase.execSQL("UPDATE cars SET turbo = ? WHERE id = ?", arrayOf<Any>(if (turbo) 1 else 0, id))
    }

    /** Finished rides of a car, newest first. */
    fun rideIdsOfCar(carId: Long): List<Long> = readableDatabase.rawQuery(
        "SELECT id FROM rides WHERE car_id = ? AND end_ms IS NOT NULL ORDER BY start_ms DESC", arrayOf(carId.toString()),
    ).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    /** Car of the most recent ride, if any. */
    fun latestRideCar(): Long? = readableDatabase.rawQuery(
        "SELECT car_id FROM rides WHERE car_id IS NOT NULL ORDER BY start_ms DESC LIMIT 1", null,
    ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    /** Highest boost of a ride (null = no boost values) and how many samples had boost at 85 %+ engine load. */
    fun boostStats(rideId: Long): Pair<Double?, Int> = readableDatabase.rawQuery(
        "SELECT MAX(v_boost), SUM(CASE WHEN v_boost IS NOT NULL AND v_load >= 85 THEN 1 ELSE 0 END) FROM samples WHERE ride_id = ?",
        arrayOf(rideId.toString()),
    ).use { c -> if (c.moveToFirst()) (if (c.isNull(0)) null else c.getDouble(0)) to c.getInt(1) else null to 0 }

    /** Rides not linked to a car yet: (id, adapter name). */
    fun ridesWithoutCar(): List<Pair<Long, String>> =
        readableDatabase.rawQuery("SELECT id, device FROM rides WHERE car_id IS NULL AND end_ms IS NOT NULL", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to (c.getString(1) ?: "")) }
        }

    fun setRideCar(rideId: Long, carId: Long) {
        writableDatabase.execSQL("UPDATE rides SET car_id = ? WHERE id = ?", arrayOf<Any>(carId, rideId))
    }

    /** How many samples of a ride have each of [keys] (to tell diesel from petrol). */
    fun valueCounts(rideId: Long, keys: List<String>): Map<String, Int> {
        val known = keys.filter { it in SAMPLE_VALUE_KEYS }
        if (known.isEmpty()) return emptyMap()
        return readableDatabase.rawQuery(
            "SELECT ${known.joinToString { "COUNT(v_$it)" }} FROM samples WHERE ride_id = ?", arrayOf(rideId.toString()),
        ).use { c -> if (c.moveToFirst()) known.withIndex().associate { (i, k) -> k to c.getInt(i) } else emptyMap() }
    }

    // ------------------------------------------------------------------ efficiency map

    fun ridesNeedingEfficiency(version: Int): List<Long> = readableDatabase.rawQuery(
        "SELECT id FROM rides WHERE end_ms IS NOT NULL AND eff_v < ? ORDER BY start_ms",
        arrayOf(version.toString()),
    ).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    /** Replaces the efficiency sums of a ride (only cells with data are stored). */
    fun saveEfficiency(rideId: Long, map: EfficiencyMap, version: Int) {
        val sums = map.sums()
        val f = EfficiencyMap.FIELDS
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("eff_cells", "ride_id = ?", arrayOf(rideId.toString()))
            for (cell in 0 until EfficiencyMap.CELLS) {
                if (sums[cell * f] <= 0) continue
                db.insert("eff_cells", null, ContentValues().apply {
                    put("ride_id", rideId)
                    put("cell", cell)
                    for (k in 0 until f) put("f$k", sums[cell * f + k])
                })
            }
            db.execSQL("UPDATE rides SET eff_v = ? WHERE id = ?", arrayOf<Any>(version, rideId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Cars that have efficiency data. */
    fun carsWithEfficiency(): Set<Long> = readableDatabase.rawQuery(
        "SELECT DISTINCT rides.car_id FROM eff_cells JOIN rides ON rides.id = eff_cells.ride_id WHERE rides.car_id IS NOT NULL", null,
    ).use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }

    /** The efficiency map over all rides of one car. */
    fun efficiencyTotal(carId: Long): EfficiencyMap {
        val f = EfficiencyMap.FIELDS
        val sums = DoubleArray(EfficiencyMap.CELLS * f)
        readableDatabase.rawQuery(
            "SELECT cell, ${(0 until f).joinToString { "SUM(f$it)" }} FROM eff_cells " +
                "WHERE ride_id IN (SELECT id FROM rides WHERE car_id = ?) GROUP BY cell",
            arrayOf(carId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val cell = c.getInt(0)
                if (cell !in 0 until EfficiencyMap.CELLS) continue
                for (k in 0 until f) sums[cell * f + k] = c.getDouble(1 + k)
            }
        }
        return EfficiencyMap.fromSums(sums)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Add any value columns introduced since the DB was created.
        val existing = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info(samples)", null).use { c ->
            while (c.moveToNext()) existing += c.getString(1)
        }
        for (key in SAMPLE_VALUE_KEYS) {
            if ("v_$key" !in existing) db.execSQL("ALTER TABLE samples ADD COLUMN v_$key REAL")
        }
        createClimbTables(db)
        if (oldVersion < 14 && "v_rpm_per_kmh" in existing) {
            // v14: km/h per 1000 rpm instead of rpm per km/h. The old column stays, unused.
            db.execSQL("UPDATE samples SET v_kmh_per_1000 = 1000.0 / v_rpm_per_kmh WHERE v_rpm_per_kmh > 0")
        }
        if (oldVersion < 7) {
            // v7: pedal stored as % of pedal travel (0 = released, 100 = floored) instead of the
            // raw sensor value (~14.5 released, ~80 floored). Same formula as Pids.pedalTravel.
            for (key in listOf("pedal", "pedal_e")) {
                db.execSQL(
                    "UPDATE samples SET v_$key = MAX(0.0, MIN(100.0, (v_$key - ${Pids.PEDAL_RAW_RELEASED}) * 100.0 / " +
                        "(${Pids.PEDAL_RAW_FLOORED} - ${Pids.PEDAL_RAW_RELEASED}))) WHERE v_$key IS NOT NULL"
                )
            }
        }
        if (oldVersion < 3) {
            // v3: pressures are stored in bar instead of kPa.
            for (key in listOf("map", "baro", "boost_act", "map_hires", "dpf_dp")) {
                db.execSQL("UPDATE samples SET v_$key = v_$key / 100.0 WHERE v_$key IS NOT NULL")
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    fun startRide(startMs: Long, device: String, carId: Long?): Long =
        writableDatabase.insert("rides", null, ContentValues().apply {
            put("start_ms", startMs)
            put("device", device)
            carId?.let { put("car_id", it) }
        })

    fun insertSamples(rideId: Long, samples: List<Sample>) {
        if (samples.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (s in samples) {
                db.insert("samples", null, ContentValues().apply {
                    put("ride_id", rideId)
                    put("t_ms", s.tMs)
                    s.lat?.let { put("lat", it) }
                    s.lon?.let { put("lon", it) }
                    s.alt?.let { put("alt", it) }
                    s.gpsSpeedKmh?.let { put("gps_speed", it) }
                    s.gpsAccuracy?.let { put("gps_acc", it) }
                    for ((k, v) in s.values) put("v_$k", v)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun finishRide(rideId: Long, endMs: Long, sampleCount: Int, distanceKm: Double, maxSpeed: Double?, maxRpm: Double?) {
        writableDatabase.update("rides", ContentValues().apply {
            put("end_ms", endMs)
            put("sample_count", sampleCount)
            put("distance_km", distanceKm)
            maxSpeed?.let { put("max_speed", it) }
            maxRpm?.let { put("max_rpm", it) }
        }, "id = ?", arrayOf(rideId.toString()))
    }

    /**
     * Marks samples recorded during a gear change. The window is widened by half a sample
     * interval on each side so even a 0.2 s automatic shift flags the nearest sample.
     */
    fun markGearShift(rideId: Long, startMs: Long, endMs: Long, direction: Int, padMs: Long) {
        writableDatabase.execSQL(
            "UPDATE samples SET v_gear_shift = ? WHERE ride_id = ? AND t_ms BETWEEN ? AND ?",
            arrayOf<Any>(direction.toDouble(), rideId, startMs - padMs, endMs + padMs),
        )
    }

    /** Deletes the samples after [lastMs] (e.g. minutes of standing still before an automatic stop). */
    fun trimRide(rideId: Long, lastMs: Long) {
        writableDatabase.delete("samples", "ride_id = ? AND t_ms > ?", arrayOf(rideId.toString(), lastMs.toString()))
    }

    fun sampleCount(rideId: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM samples WHERE ride_id = ?", arrayOf(rideId.toString()))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Closes rides that were never finished (app killed while recording). */
    fun repairUnfinishedRides() {
        writableDatabase.execSQL(
            """UPDATE rides SET
                end_ms = (SELECT MAX(t_ms) FROM samples WHERE ride_id = rides.id),
                sample_count = (SELECT COUNT(*) FROM samples WHERE ride_id = rides.id),
                max_speed = (SELECT MAX(v_speed) FROM samples WHERE ride_id = rides.id),
                max_rpm = (SELECT MAX(v_rpm) FROM samples WHERE ride_id = rides.id)
               WHERE end_ms IS NULL"""
        )
        writableDatabase.execSQL("UPDATE rides SET end_ms = start_ms WHERE end_ms IS NULL")
    }

    fun rides(): List<Ride> = readableDatabase.rawQuery(
        "SELECT id, start_ms, end_ms, sample_count, distance_km, max_speed, max_rpm, device, car_id FROM rides ORDER BY start_ms DESC",
        null,
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Ride(
                    id = c.getLong(0),
                    startMs = c.getLong(1),
                    endMs = c.longOrNull(2),
                    sampleCount = c.getInt(3),
                    distanceKm = c.getDouble(4),
                    maxSpeed = c.doubleOrNull(5),
                    maxRpm = c.doubleOrNull(6),
                    device = c.getString(7) ?: "",
                    carId = c.longOrNull(8),
                )
            )
        }
    }

    fun ride(id: Long): Ride? = rides().firstOrNull { it.id == id }

    fun samples(rideId: Long): List<Sample> {
        val cols = listOf("t_ms", "lat", "lon", "alt", "gps_speed", "gps_acc") + SAMPLE_VALUE_KEYS.map { "v_$it" }
        return readableDatabase.rawQuery(
            "SELECT ${cols.joinToString()} FROM samples WHERE ride_id = ? ORDER BY t_ms",
            arrayOf(rideId.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val values = HashMap<String, Double>()
                    SAMPLE_VALUE_KEYS.forEachIndexed { i, key -> c.doubleOrNull(6 + i)?.let { values[key] = it } }
                    add(
                        Sample(
                            tMs = c.getLong(0),
                            lat = c.doubleOrNull(1),
                            lon = c.doubleOrNull(2),
                            alt = c.doubleOrNull(3),
                            gpsSpeedKmh = c.doubleOrNull(4),
                            gpsAccuracy = c.doubleOrNull(5),
                            values = values,
                        )
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ badges and gears

    fun rideFacts(version: Int): Map<Long, RideFacts> = readableDatabase.rawQuery(
        "SELECT ride_id, score, start_coolant, cold_hard_s, start_ambient, max_ambient, max_alt FROM ride_facts WHERE version = ?",
        arrayOf(version.toString()),
    ).use { c ->
        buildMap {
            while (c.moveToNext()) put(
                c.getLong(0),
                RideFacts(c.getLong(0), if (c.isNull(1)) null else c.getInt(1), c.doubleOrNull(2), c.getDouble(3), c.doubleOrNull(4), c.doubleOrNull(5), c.doubleOrNull(6)),
            )
        }
    }

    fun saveRideFacts(f: RideFacts, version: Int) {
        writableDatabase.insertWithOnConflict("ride_facts", null, ContentValues().apply {
            put("ride_id", f.rideId); put("version", version); put("score", f.score); put("start_coolant", f.startCoolantC)
            put("cold_hard_s", f.coldHardS); put("start_ambient", f.startAmbientC); put("max_ambient", f.maxAmbientC); put("max_alt", f.maxAltM)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun earnedBadges(): Map<Badge, EarnedBadge> = readableDatabase.rawQuery("SELECT id, earned_ms, ride_id FROM badges", null).use { c ->
        buildMap {
            while (c.moveToNext()) Badge.byName(c.getString(0))?.let { put(it, EarnedBadge(it, c.getLong(2), c.getLong(1))) }
        }
    }

    fun saveBadges(list: Collection<EarnedBadge>) {
        for (e in list) writableDatabase.insertWithOnConflict("badges", null, ContentValues().apply {
            put("id", e.badge.name); put("earned_ms", e.atMs); put("ride_id", e.rideId)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** The car's gears, learned from its newest 20 rides (see [GearTable]). */
    fun gearTable(carId: Long): GearTable? = readableDatabase.rawQuery(
        """SELECT v_rpm, v_speed FROM samples WHERE v_rpm IS NOT NULL AND v_speed IS NOT NULL
           AND ride_id IN (SELECT id FROM rides WHERE car_id = ? ORDER BY start_ms DESC LIMIT 20) ORDER BY ride_id, t_ms""",
        arrayOf(carId.toString()),
    ).use { c -> GearTable.learn(generateSequence { if (c.moveToNext()) c.getDouble(0) to c.getDouble(1) else null }) }

    // ------------------------------------------------------------------ climbs

    /** Rides whose climbs were not yet found with detector [version] (finished rides only). */
    fun ridesNeedingClimbs(version: Int): List<Long> = readableDatabase.rawQuery(
        "SELECT id FROM rides WHERE end_ms IS NOT NULL AND climbs_v < ? ORDER BY start_ms",
        arrayOf(version.toString()),
    ).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    /** Replaces the climbs of a ride; [hillIds] matches [climbs] one to one. */
    fun saveClimbs(rideId: Long, climbs: List<ClimbStats>, hillIds: List<Long?>, version: Int) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("climbs", "ride_id = ?", arrayOf(rideId.toString()))
            climbs.forEachIndexed { i, c ->
                db.insert("climbs", null, ContentValues().apply {
                    put("ride_id", rideId)
                    hillIds[i]?.let { put("hill_id", it) }
                    for ((col, v) in climbValues(c)) when (v) {
                        null -> putNull(col)
                        is Long -> put(col, v)
                        is Int -> put(col, v)
                        is Double -> put(col, v)
                        else -> put(col, v.toString())
                    }
                })
            }
            db.execSQL("UPDATE rides SET climbs_v = ? WHERE id = ?", arrayOf<Any>(version, rideId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** All stored climbs, newest first; or only those of [rideId]. */
    fun climbs(rideId: Long? = null): List<StoredClimb> = readableDatabase.rawQuery(
        "SELECT climbs.id, climbs.ride_id, climbs.hill_id, ${CLIMB_COLUMNS.joinToString { "climbs.$it" }}, rides.car_id " +
            "FROM climbs LEFT JOIN rides ON rides.id = climbs.ride_id" +
            (if (rideId != null) " WHERE climbs.ride_id = ?" else "") + " ORDER BY climbs.start_ms DESC",
        if (rideId != null) arrayOf(rideId.toString()) else null,
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                fun d(col: String) = c.doubleOrNull(3 + CLIMB_COLUMNS.indexOf(col))
                fun l(col: String) = c.getLong(3 + CLIMB_COLUMNS.indexOf(col))
                add(
                    StoredClimb(
                        id = c.getLong(0),
                        rideId = c.getLong(1),
                        hillId = c.longOrNull(2),
                        carId = c.longOrNull(3 + CLIMB_COLUMNS.size),
                        stats = ClimbStats(
                            startMs = l("start_ms"), endMs = l("end_ms"),
                            gainM = d("gain_m") ?: 0.0, lengthM = d("length_m") ?: 0.0,
                            startLat = d("start_lat"), startLon = d("start_lon"), endLat = d("end_lat"), endLon = d("end_lon"),
                            entryKmh = d("entry_kmh"), exitKmh = d("exit_kmh"), minKmh = d("min_kmh"),
                            fuelMl = d("fuel_ml"),
                            avgRpm = d("avg_rpm"), maxRpm = d("max_rpm"), avgPedal = d("avg_pedal"), avgLoad = d("avg_load"),
                            fullThrottleS = d("full_throttle_s") ?: 0.0,
                            gearShifts = l("gear_shifts").toInt(),
                            rpmPerKmh = d("rpm_per_kmh"), richShare = d("rich_share"),
                            avgTimingAdv = d("avg_timing"), avgIat = d("avg_iat"),
                            stoppedS = d("stopped_s") ?: 0.0,
                            altitudeSource = AltitudeSource.entries.getOrElse(l("alt_source").toInt()) { AltitudeSource.NONE },
                        ),
                    )
                )
            }
        }
    }

    fun hillNames(): Map<Long, String> = readableDatabase.rawQuery("SELECT id, name FROM hills", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getLong(0), c.getString(1)) }
    }

    /** A new hill, named "Hill <n>" until the user renames it. */
    fun createHill(): Long {
        val db = writableDatabase
        val id = db.insert("hills", null, ContentValues().apply { put("name", "") })
        db.execSQL("UPDATE hills SET name = ? WHERE id = ?", arrayOf<Any>("Hill $id", id))
        return id
    }

    fun renameHill(id: Long, name: String) {
        writableDatabase.execSQL("UPDATE hills SET name = ? WHERE id = ?", arrayOf<Any>(name, id))
    }

    fun deleteRide(id: Long) {
        writableDatabase.delete("climbs", "ride_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("eff_cells", "ride_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("ride_facts", "ride_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("samples", "ride_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("rides", "id = ?", arrayOf(id.toString()))
    }

    private fun Cursor.doubleOrNull(i: Int): Double? = if (isNull(i)) null else getDouble(i)
    private fun Cursor.longOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)

    companion object {
        private val CLIMB_COLUMNS = listOf(
            "start_ms", "end_ms", "gain_m", "length_m", "start_lat", "start_lon", "end_lat", "end_lon",
            "entry_kmh", "exit_kmh", "min_kmh", "fuel_ml", "avg_rpm", "max_rpm", "avg_pedal", "avg_load",
            "full_throttle_s", "gear_shifts", "rpm_per_kmh", "rich_share", "avg_timing", "avg_iat", "stopped_s", "alt_source",
        )
        private val CLIMB_INT_COLUMNS = setOf("start_ms", "end_ms", "gear_shifts", "alt_source")

        private fun climbValues(c: ClimbStats): List<Pair<String, Any?>> = listOf(
            "start_ms" to c.startMs, "end_ms" to c.endMs, "gain_m" to c.gainM, "length_m" to c.lengthM,
            "start_lat" to c.startLat, "start_lon" to c.startLon, "end_lat" to c.endLat, "end_lon" to c.endLon,
            "entry_kmh" to c.entryKmh, "exit_kmh" to c.exitKmh, "min_kmh" to c.minKmh, "fuel_ml" to c.fuelMl,
            "avg_rpm" to c.avgRpm, "max_rpm" to c.maxRpm, "avg_pedal" to c.avgPedal, "avg_load" to c.avgLoad,
            "full_throttle_s" to c.fullThrottleS, "gear_shifts" to c.gearShifts, "rpm_per_kmh" to c.rpmPerKmh,
            "rich_share" to c.richShare, "avg_timing" to c.avgTimingAdv, "avg_iat" to c.avgIat,
            "stopped_s" to c.stoppedS, "alt_source" to c.altitudeSource.ordinal,
        ).also { check(it.map { p -> p.first } == CLIMB_COLUMNS) }

        /** Counts runs of non-zero flags: 0,1,1,0,-1,0 = 2 shifts. */
        fun countShifts(flags: List<Double?>): Int {
            var n = 0
            var prev = 0.0
            for (f in flags) {
                val v = f ?: 0.0
                if (v != 0.0 && v != prev) n++
                prev = v
            }
            return n
        }

        /** Bump when [SAMPLE_VALUE_KEYS] gets new entries; onUpgrade adds the columns. */
        const val VERSION = 14 // 14: kmh_per_1000 replaces rpm_per_kmh; 13: badges, ride_facts; 12: car name, red line, signature; 11: cars, rides.car_id; 10: efficiency map sums; 9: climbs + hills tables, phone barometer altitude; 2: extended PID catalog, 3: pressures in bar, 4: rail/turbo PIDs, 5: boost_target, 6: gear shift, 7: pedal 0–100 %, 8: petrol values (lambda, fuel trims, fuel use)
    }
}
