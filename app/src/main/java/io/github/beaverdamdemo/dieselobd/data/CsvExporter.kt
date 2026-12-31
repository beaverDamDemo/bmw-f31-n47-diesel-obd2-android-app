package io.github.beaverdamdemo.dieselobd.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import io.github.beaverdamdemo.dieselobd.obd.SAMPLE_VALUE_KEYS
import io.github.beaverdamdemo.dieselobd.obd.ValueDoc
import io.github.beaverdamdemo.dieselobd.obd.ValueDocs
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CsvExporter {

    /** UTF-8 byte order mark: makes Excel read "°C", "–" etc. correctly. */
    private const val BOM = "﻿"

    fun header(): String =
        (ValueDocs.CSV_BASE_COLUMNS.map { it.key } + SAMPLE_VALUE_KEYS).joinToString(",")

    /**
     * Explanation block at the top of the file. Every line starts with "#" and contains no
     * commas, so Excel shows each line in a single cell and pandas skips it with comment="#".
     */
    fun legend(samples: List<Sample>, ride: Ride? = null, car: Car? = null): String {
        val sb = StringBuilder()
        fun line(s: String) = sb.append("# ").append(s.replace(',', ';')).append('\n')
        fun describe(d: ValueDoc, note: String = "") =
            "${d.key} = ${d.name}${if (d.unit.isNotEmpty()) " [${d.unit}]" else ""}$note – ${d.description} (${d.source})"

        val started = ride?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it.startMs)) }
        line("DieselScope ride export" + (ride?.let { " – ride ${it.id} started $started" } ?: ""))
        car?.let {
            line("Car: ${it.label}" + (it.vin?.let { v -> " (VIN $v)" } ?: ""))
            // For power estimates (website hill climbs); "default" = not set in the app yet.
            line("Car + driver weight: ${it.massOrDefault} kg" + if (it.massKg == null) " (default)" else "")
        }
        line("The data table starts below these '#' lines: one row per sample (2 per second). Empty cell = no value at that moment.")
        line("Python: pandas.read_csv(path; comment='#')")
        line("Gear changes: rows where gear_shift is 1 (up) or -1 (down). pandas: df[df.gear_shift != 0]")
        RideReview.from(samples)?.let { review ->
            line("")
            line("DRIVE REVIEW (pedal in % of travel: 0 = released / 100 = floored; hard driving = pedal over 60 % or over 3500 rpm; hard acceleration over 2.5 m/s²; hard braking over 3 m/s²; cold engine = coolant under 70 °C)")
            for ((title, text) in review.lines()) line("Review – $title: $text")
        }
        line("")
        line("COLUMN = Name [unit] – meaning (source)")
        for (d in ValueDocs.CSV_BASE_COLUMNS) line(describe(d))
        val withData = SAMPLE_VALUE_KEYS.filter { k -> samples.any { it.values[k] != null } }.toSet()
        for (k in SAMPLE_VALUE_KEYS) {
            val d = ValueDocs.forKey(k) ?: continue
            line(describe(d, if (k in withData) "" else " – NO DATA IN THIS RIDE"))
        }
        line("")
        return sb.toString()
    }

    fun toCsv(samples: List<Sample>, ride: Ride? = null, car: Car? = null): String {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US)
        val t0 = samples.firstOrNull()?.tMs ?: 0L
        val sb = StringBuilder(BOM).append(legend(samples, ride, car)).append(header()).append('\n')
        for (s in samples) {
            val cells = mutableListOf(
                iso.format(Date(s.tMs)),
                s.tMs.toString(),
                "%.1f".format(Locale.US, (s.tMs - t0) / 1000.0),
                s.lat?.let { "%.6f".format(Locale.US, it) }.orEmpty(),
                s.lon?.let { "%.6f".format(Locale.US, it) }.orEmpty(),
                s.alt?.let { "%.1f".format(Locale.US, it) }.orEmpty(),
                s.gpsSpeedKmh?.let { "%.1f".format(Locale.US, it) }.orEmpty(),
                s.gpsAccuracy?.let { "%.0f".format(Locale.US, it) }.orEmpty(),
            )
            for (k in SAMPLE_VALUE_KEYS) {
                val fmt = if (k in DerivedKeys.INTEGER_KEYS) "%.0f" else "%.2f"
                cells += s.values[k]?.let { fmt.format(Locale.US, it) }.orEmpty()
            }
            sb.append(cells.joinToString(",")).append('\n')
        }
        return sb.toString()
    }

    /** e.g. ride_2026-11-28_17-05_12_diesel-turbo.csv; the engine part is left out when not known. */
    fun fileName(ride: Ride, car: Car?): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(ride.startMs))
        val engine = when (car?.engine) {
            EngineType.DIESEL -> "_diesel"
            EngineType.PETROL -> "_petrol"
            else -> ""
        }
        val turbo = if (engine.isNotEmpty() && car?.turbo == true) "-turbo" else ""
        return "ride_${stamp}_${ride.id}$engine$turbo.csv"
    }

    /**
     * Writes the ride CSV to a location the user picked in the system "Save as" screen
     * (phone storage, Google Drive, …). The provider app (e.g. Drive) does the upload.
     */
    fun writeTo(context: Context, uri: Uri, ride: Ride, samples: List<Sample>, car: Car?) {
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Could not open the chosen location for writing")
        out.bufferedWriter(Charsets.UTF_8).use { it.write(toCsv(samples, ride, car)) }
    }

    /** Writes the ride to a CSV file in the cache and returns a share intent for it. */
    fun shareIntent(context: Context, ride: Ride, samples: List<Sample>, car: Car?): Intent {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, fileName(ride, car))
        file.writeText(toCsv(samples, ride, car))
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Export ride CSV")
    }
}
