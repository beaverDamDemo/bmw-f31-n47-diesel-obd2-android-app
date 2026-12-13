package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.ClimbLog
import io.github.beaverdamdemo.dieselobd.data.EfficiencyMap
import io.github.beaverdamdemo.dieselobd.data.HillComparison
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Efficiency colour: red at [LOW] or below, yellow in between, green at [HIGH] or above. */
private const val LOW = 0.10
private const val HIGH = 0.30

private fun effColor(e: Double): Color = heat((1 - ((e - LOW) / (HIGH - LOW))).toFloat().coerceIn(0f, 1f))

/**
 * Rides tab → Efficiency: where the engine turns fuel into motion best, over all rides with
 * fuel data (one car at a time). Each RPM × load cell is coloured by work at the
 * wheels ÷ fuel energy; cells with less than a minute of data stay empty.
 */
@Composable
fun EfficiencyScreen() {
    val version by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    var cars by remember { mutableStateOf<List<Car>?>(null) }
    var latestCar by remember { mutableStateOf<Long?>(null) }
    var loaded by remember { mutableIntStateOf(0) }
    var map by remember { mutableStateOf<EfficiencyMap?>(null) }
    var selected by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(version) {
        withContext(Dispatchers.IO) {
            // Rides recorded before the map existed are added the first time.
            ClimbLog.ensureEfficiency(ObdManager.db, skipRideId = ObdManager.recording.value?.rideId)
            val withData = ObdManager.db.carsWithEfficiency()
            latestCar = ObdManager.db.latestRideCar()
            cars = ObdManager.db.cars().filter { it.id in withData }
        }
        loaded++
    }
    // One car at a time: engines differ, so mixing them would blur the map.
    val car = rememberShownCar(cars.orEmpty(), latestCar)
    LaunchedEffect(loaded, car?.id) {
        val id = car?.id
        map = if (id == null) EfficiencyMap() else withContext(Dispatchers.IO) { ObdManager.db.efficiencyTotal(id) }
        selected = null
    }

    val m = map
    if (cars == null || m == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Going through your rides…") }
        return
    }
    val massKg = car?.massOrDefault ?: HillComparison.DEFAULT_MASS_KG.toInt()
    val mass = massKg.toDouble()
    val ranked = remember(m, mass) { m.ranked(mass) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.fillMaxWidth().panel(10.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "How much of the fuel's energy reaches the wheels, by RPM and engine load, over all your rides with fuel data. " +
                    "Greener = more efficient. Only moments on the pedal count (no braking, coasting or gear changes).",
                fontSize = 12.sp,
            )
            Text(
                "The percentages depend on the car figures (weight, air and rolling resistance), so they can be a few points off; " +
                    "which cells are better than others is what to look at.",
                fontSize = 12.sp, color = AppColors.Dim,
            )
            car?.let { CarBar(cars.orEmpty(), it, showWeight = true) }
        }

        if (m.totalS <= 0) {
            Text(
                "No data yet. The map fills from rides where the car reports its fuel use and the height is known " +
                    "(GPS or the phone's barometer). Most petrol cars report fuel use; many diesels don't over standard OBD2.",
                color = AppColors.Dim, modifier = Modifier.padding(8.dp),
            )
        } else {
            EfficiencyHeatMap(m, mass, selected) { selected = it }

            // Tapped cell.
            selected?.let { (r, l) ->
                val c = m.cellAt(r, l, mass)
                Column(Modifier.fillMaxWidth().panel(10.dp).padding(10.dp)) {
                    Text("${EfficiencyMap.rpmLabel(r)} at ${EfficiencyMap.loadLabel(l)}", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    if (c == null) Text("No data in this cell.", fontSize = 12.sp, color = AppColors.Dim)
                    else {
                        Text(
                            "%.0f %% efficient  •  %.1f kW at the wheels from %.1f kW of fuel".format(c.efficiency * 100, c.wheelKw, c.fuelKw),
                            fontSize = 13.sp, color = effColor(c.efficiency),
                        )
                        Text(
                            "Based on ${formatDuration((c.seconds * 1000).toLong())} of driving" +
                                if (c.seconds < EfficiencyMap.MIN_CELL_S) " – too little to show on the map yet" else "",
                            fontSize = 12.sp, color = AppColors.Dim,
                        )
                    }
                }
            }

            m.overall(mass)?.let {
                Text(
                    "Overall: %.0f %% over %s of driving on the pedal.".format(it * 100, formatDuration((m.totalS * 1000).toLong())),
                    fontSize = 13.sp,
                )
            }
            if (ranked.isNotEmpty()) {
                Text("MOST EFFICIENT (at least a minute of data)", fontSize = 11.sp, color = AppColors.Dim, fontWeight = FontWeight.Medium)
                ranked.take(5).forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { selected = c.rpmBin to c.loadBin }, verticalAlignment = Alignment.CenterVertically) {
                        Text("%.0f %%".format(c.efficiency * 100), color = effColor(c.efficiency), fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(end = 10.dp))
                        Text("${EfficiencyMap.rpmLabel(c.rpmBin)} at ${EfficiencyMap.loadLabel(c.loadBin)}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(formatDuration((c.seconds * 1000).toLong()), fontSize = 12.sp, color = AppColors.Dim)
                    }
                }
            }
        }
    }
}

@Composable
private fun EfficiencyHeatMap(map: EfficiencyMap, massKg: Double, selected: Pair<Int, Int>?, onSelect: (Pair<Int, Int>) -> Unit) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = AppColors.Dim, fontSize = 10.sp)
    Column(Modifier.fillMaxWidth().panel(10.dp).padding(8.dp)) {
        Text("Efficiency by RPM × load  –  tap a cell", fontSize = 13.sp, color = AppColors.Accent)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (e in listOf(0.10, 0.15, 0.20, 0.25, 0.30)) Text("■ %.0f %%".format(e * 100), color = effColor(e), fontSize = 11.sp)
        }
        Canvas(
            Modifier.fillMaxWidth().height(240.dp).padding(top = 6.dp).pointerInput(map) {
                detectTapGestures { p ->
                    val axisLeft = 30.dp.toPx(); val axisBottom = 16.dp.toPx()
                    val w = size.width - axisLeft; val h = size.height - axisBottom
                    if (p.x < axisLeft || p.y > h) return@detectTapGestures
                    val r = ((p.x - axisLeft) / w * EfficiencyMap.RPM_BINS).toInt().coerceIn(0, EfficiencyMap.RPM_BINS - 1)
                    val l = ((h - p.y) / h * EfficiencyMap.LOAD_BINS).toInt().coerceIn(0, EfficiencyMap.LOAD_BINS - 1)
                    onSelect(r to l)
                }
            }
        ) {
            val axisLeft = 30.dp.toPx()
            val axisBottom = 16.dp.toPx()
            val w = size.width - axisLeft
            val h = size.height - axisBottom
            if (w <= 0 || h <= 0) return@Canvas
            val cw = w / EfficiencyMap.RPM_BINS
            val ch = h / EfficiencyMap.LOAD_BINS
            for (r in 0 until EfficiencyMap.RPM_BINS) for (l in 0 until EfficiencyMap.LOAD_BINS) {
                val x = axisLeft + r * cw
                val y = h - (l + 1) * ch
                drawRect(AppColors.Border.copy(alpha = 0.35f), Offset(x, y), Size(cw, ch), style = Stroke(1f))
                val c = map.cellAt(r, l, massKg)
                if (c != null) {
                    // Too little data: a faint tint only, so it's visible that something was there.
                    val alpha = if (c.seconds >= EfficiencyMap.MIN_CELL_S) 1f else 0.18f
                    drawRect(effColor(c.efficiency).copy(alpha = alpha), Offset(x + 1, y + 1), Size(cw - 2, ch - 2))
                }
                if (selected == r to l) drawRect(Color.White, Offset(x, y), Size(cw, ch), style = Stroke(2.dp.toPx()))
            }
            for (load in listOf(0, 50, 100)) {
                val y = h - load / 100f * h
                val t = measurer.measure("$load%", labelStyle)
                drawText(t, topLeft = Offset(axisLeft - t.size.width - 4.dp.toPx(), (y - t.size.height / 2f).coerceIn(0f, h - t.size.height)))
            }
            var rpm = 1000
            while (rpm <= EfficiencyMap.RPM_MAX) {
                val x = axisLeft + ((rpm - EfficiencyMap.RPM_MIN) / (EfficiencyMap.RPM_MAX - EfficiencyMap.RPM_MIN) * w).toFloat()
                val t = measurer.measure("${rpm / 1000}k", labelStyle)
                drawText(t, topLeft = Offset((x - t.size.width / 2f).coerceAtMost(size.width - t.size.width), h + 2.dp.toPx()))
                rpm += 1000
            }
        }
    }
}
