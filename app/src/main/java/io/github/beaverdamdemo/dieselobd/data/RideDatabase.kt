package io.github.beaverdamdemo.dieselobd.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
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
) {
    val durationMs: Long get() = (endMs ?: System.currentTimeMillis()) - startMs
}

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

    fun startRide(startMs: Long, device: String): Long =
        writableDatabase.insert("rides", null, ContentValues().apply {
            put("start_ms", startMs)
            put("device", device)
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
        "SELECT id, start_ms, end_ms, sample_count, distance_km, max_speed, max_rpm, device FROM rides ORDER BY start_ms DESC",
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

    fun deleteRide(id: Long) {
        writableDatabase.delete("samples", "ride_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("rides", "id = ?", arrayOf(id.toString()))
    }

    private fun Cursor.doubleOrNull(i: Int): Double? = if (isNull(i)) null else getDouble(i)
    private fun Cursor.longOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)

    companion object {
        /** Bump when [SAMPLE_VALUE_KEYS] gets new entries; onUpgrade adds the columns. */
        const val VERSION = 5 // 2: extended PID catalog, 3: pressures in bar, 4: rail/turbo PIDs, 5: boost_target
    }
}
