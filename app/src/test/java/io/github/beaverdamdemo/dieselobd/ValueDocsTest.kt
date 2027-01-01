package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.CsvExporter
import io.github.beaverdamdemo.dieselobd.data.Ride
import io.github.beaverdamdemo.dieselobd.data.Sample
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids
import io.github.beaverdamdemo.dieselobd.obd.SAMPLE_VALUE_KEYS
import io.github.beaverdamdemo.dieselobd.obd.ValueDocs
import io.github.beaverdamdemo.dieselobd.obd.ValueOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ValueDocsTest {

    @Test
    fun everyRecordedValueHasAnExplanation() {
        assertEquals(emptyList<String>(), ValueDocs.missing())
        for (c in ValueDocs.CSV_BASE_COLUMNS) assertTrue(c.key, c.description.isNotBlank())
    }

    @Test
    fun displayOrderCoversEveryValueOnceWithRpmFirst() {
        val keys = ValueOrder.KEYS
        assertEquals("duplicates in ValueOrder", keys.size, keys.toSet().size)
        val expected = Pids.ALL.map { it.key }.toSet() + setOf(DerivedKeys.BOOST, DerivedKeys.BOOST_TARGET, DerivedKeys.VOLTAGE, DerivedKeys.KMH_PER_1000, DerivedKeys.GEAR_SHIFT, DerivedKeys.AFR, DerivedKeys.FUEL_CALC, DerivedKeys.FUEL_L100, DerivedKeys.PHONE_ALT)
        assertEquals(expected, keys.toSet())
        assertEquals(Pids.RPM.key, keys.first())
        assertEquals(Pids.RPM, Pids.ALL.first())
        assertEquals(keys.filter { Pids.byKey(it) != null }, Pids.ALL.map { it.key })
        assertEquals(keys, SAMPLE_VALUE_KEYS)
    }

    @Test
    fun csvStartsWithCommentLegendThenHeader() {
        val ride = Ride(7, 1_700_000_000_000, 1_700_000_001_000, 2, 0.1, 50.0, 2000.0, "demo")
        val samples = listOf(
            Sample(1_700_000_000_000, 46.05, 14.5, 300.0, 50.0, 5.0, mapOf(Pids.RPM.key to 1500.0)),
            Sample(1_700_000_000_500, null, null, null, null, null, mapOf(Pids.RPM.key to 1600.0)),
        )
        val lines = CsvExporter.toCsv(samples, ride).removePrefix("﻿").lines()
        val legend = lines.takeWhile { it.startsWith("#") }

        // Legend: one line per column, none of them containing a comma (keeps Excel/pandas happy).
        assertTrue(legend.none { ',' in it })
        assertTrue(legend.any { it.startsWith("# rpm = RPM [rpm] – Engine speed") })
        assertTrue(legend.any { it.startsWith("# rail = ") && "NO DATA IN THIS RIDE" in it })
        assertTrue(legend.none { it.startsWith("# rpm = ") && "NO DATA" in it })

        val header = lines[legend.size].split(",")
        assertEquals(ValueDocs.CSV_BASE_COLUMNS.size + SAMPLE_VALUE_KEYS.size, header.size)
        assertEquals("time_iso", header.first())
        for (k in header) assertTrue("legend for $k", legend.any { it.startsWith("# $k = ") })

        val firstRow = lines[legend.size + 1].split(",")
        assertEquals(header.size, firstRow.size)
        assertEquals("1500.00", firstRow[header.indexOf(Pids.RPM.key)])
    }
}
