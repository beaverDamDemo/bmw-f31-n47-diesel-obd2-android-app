package io.github.beaverdamdemo.dieselobd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Attempt
import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.HillComparison
import io.github.beaverdamdemo.dieselobd.data.StoredClimb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Colours of the gear groups: lowest gear first. */
private val GEAR_COLORS = listOf(
    Color(0xFFFF8A65), Color(0xFFFFD54F), Color(0xFF81C784), Color(0xFF4FC3F7), Color(0xFFBA68C8), Color(0xFFE0E0E0),
)

private fun gearColor(group: Int?): Color = group?.let { GEAR_COLORS[it % GEAR_COLORS.size] } ?: AppColors.Dim

private val dateFmt = SimpleDateFormat("EEE d.M.yyyy  HH:mm", Locale.getDefault())

private fun secs(s: Double) = formatDuration((s * 1000).toLong())

/**
 * Compare screen for one hill: every attempt as a dot on fuel-vs-time, fuel-vs-RPM and
 * fuel-vs-pedal charts (time instead of fuel when the car gives no fuel data), coloured by gear,
 * then all attempts ranked. Attempts that stood still on the hill are drawn hollow and not ranked.
 */
@Composable
fun HillCompareScreen(hillId: Long, onBack: () -> Unit, onOpenRide: (Long) -> Unit) {
    BackHandler(onBack = onBack)
    val version by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    var climbs by remember { mutableStateOf<List<StoredClimb>?>(null) }
    var cars by remember { mutableStateOf<List<Car>>(emptyList()) }
    var latestCar by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    var renaming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(hillId, version, reload) {
        withContext(Dispatchers.IO) {
            val all = ObdManager.db.climbs().filter { it.hillId == hillId }
            val ids = all.mapNotNull { it.carId }.toSet()
            cars = ObdManager.db.cars().filter { it.id in ids }
            latestCar = all.firstOrNull { it.carId != null }?.carId
            climbs = all
            name = ObdManager.db.hillNames()[hillId] ?: "Hill"
        }
    }

    // Attempts of one car only: a lighter or stronger car would make the ranking meaningless.
    val car = rememberShownCar(cars, latestCar)
    val all = climbs
    if (all == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Loading…") }
        return
    }
    val list = if (car == null) all else all.filter { it.carId == car.id }
    val massKg = car?.massOrDefault ?: HillComparison.DEFAULT_MASS_KG.toInt()
    val cmp = remember(list, massKg) { HillComparison(list, massKg.toDouble()) }
    val byFuel = cmp.byFuel
    val anyFuel = cmp.attempts.any { it.stats.fuelMl != null }
    fun yValue(a: Attempt): Double? = if (byFuel) a.adjustedFuelMl else a.stats.durationS
    val yLabel = if (byFuel) "fuel, adjusted (mL)" else "time (min:s)"
    val yFormat: (Double) -> String = if (byFuel) { v -> "%.0f".format(v) } else { v -> secs(v) }
    fun points(x: (Attempt) -> Double?) = cmp.attempts.mapNotNull { a ->
        val xv = x(a) ?: return@mapNotNull null
        val yv = yValue(a) ?: return@mapNotNull null
        ScatterPoint(a.climb.id, xv, yv, gearColor(a.gearGroup), hollow = !a.comparable)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Climbs") }
            Text("$name  ✎", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).clickable { renaming = true })
        }
        Text(
            "+%.0f m over %.1f km (%.1f %%)  •  %d attempt%s".format(
                cmp.refGainM, cmp.refLengthM / 1000, if (cmp.refLengthM > 0) cmp.refGainM / cmp.refLengthM * 100 else 0.0,
                list.size, if (list.size == 1) "" else "s",
            ),
            fontSize = 13.sp, color = AppColors.Dim,
        )

        // What is being compared.
        Column(Modifier.fillMaxWidth().panel(10.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            car?.let { CarBar(cars, it, showWeight = byFuel) }
            if (byFuel) {
                Text(
                    "Ranked by adjusted fuel: what each attempt would have used with the same speed at the bottom and the top, " +
                        "and the hill's typical height. Entering fast and leaving slow is free energy, so raw fuel isn't fair.",
                    fontSize = 12.sp,
                )
            } else {
                Text(
                    if (anyFuel) "Some attempts have no fuel data, so they are ranked by time."
                    else "This car doesn't report its fuel use, so attempts are ranked by time.",
                    fontSize = 12.sp,
                )
            }
            if (cmp.attempts.any { !it.comparable }) {
                Text("Hollow dots: stood still on the hill (traffic) – shown, but not ranked.", fontSize = 12.sp, color = AppColors.Dim)
            }
        }

        // Gear legend.
        if (cmp.gearRatios.size > 1) {
            Text(
                "Gear (by RPM per km/h, lowest gear first):",
                fontSize = 12.sp, color = AppColors.Dim,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                cmp.gearRatios.sortedDescending().forEachIndexed { i, r ->
                    Text("● %.0f".format(r), color = gearColor(i), fontSize = 13.sp)
                }
            }
        }

        if (byFuel) ScatterChart(
            title = "Fuel vs time",
            xLabel = "time (min:s)", yLabel = yLabel,
            points = points { it.stats.durationS },
            selectedId = selected, onSelect = { selected = it },
            xFormat = { secs(it) }, yFormat = yFormat,
            footer = "Bottom-left is best: less fuel and less time. Going left costs fuel, going down costs time.",
        )
        ScatterChart(
            title = if (byFuel) "Fuel vs average RPM" else "Time vs average RPM",
            xLabel = "average RPM", yLabel = yLabel,
            points = points { it.stats.avgRpm },
            selectedId = selected, onSelect = { selected = it }, yFormat = yFormat,
            footer = "Colour = gear. Shows whether a higher gear at low RPM or a lower gear at higher RPM did better.",
        )
        ScatterChart(
            title = if (byFuel) "Fuel vs average pedal" else "Time vs average pedal",
            xLabel = "average pedal (%)", yLabel = yLabel,
            points = points { it.stats.avgPedal },
            selectedId = selected, onSelect = { selected = it }, yFormat = yFormat,
            footer = "Colour = gear. Right = more pedal.",
        )

        // The selected attempt in detail.
        cmp.attempts.firstOrNull { it.climb.id == selected }?.let { a ->
            AttemptCard(a, cmp, rank = cmp.ranked.indexOf(a).takeIf { it >= 0 }?.plus(1), highlighted = true)
            OutlinedButton(onClick = { onOpenRide(a.climb.rideId) }) { Text("Open this ride") }
        }

        Text("RANKING", fontSize = 11.sp, color = AppColors.Dim, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
        cmp.ranked.forEachIndexed { i, a ->
            Box(Modifier.clickable { selected = a.climb.id }) { AttemptCard(a, cmp, rank = i + 1, highlighted = a.climb.id == selected) }
        }
        val notRanked = cmp.attempts.filter { !it.comparable }
        if (notRanked.isNotEmpty()) {
            Text("NOT RANKED (stood still on the hill)", fontSize = 11.sp, color = AppColors.Dim, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp))
            notRanked.forEach { a ->
                Box(Modifier.clickable { selected = a.climb.id }) { AttemptCard(a, cmp, rank = null, highlighted = a.climb.id == selected) }
            }
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this hill") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val n = text.trim()
                    renaming = false
                    if (n.isNotEmpty()) scope.launch {
                        withContext(Dispatchers.IO) { ObdManager.db.renameHill(hillId, n) }
                        reload++
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

/** Edits the car + driver weight used by the climb comparison and the efficiency map. */
@Composable
fun CarMassDialog(car: Car, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(car.massOrDefault.toString()) }
    val kg = text.trim().toIntOrNull()?.takeIf { it in 500..4000 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Car + driver weight") },
        text = {
            Column {
                Text(
                    "${car.label}. Used to work out the energy needed to climb and speed up (climb comparison, efficiency map). " +
                        "A small car weighs about 1100 kg empty, a mid-size estate about 1500–1700 kg; add driver, passengers and luggage.",
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, suffix = { Text("kg") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = kg == null, modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = kg != null, onClick = {
                kg?.let { ObdManager.setCarMass(car.id, it) }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AttemptCard(a: Attempt, cmp: HillComparison, rank: Int?, highlighted: Boolean) {
    val c = a.stats
    val mod = Modifier.fillMaxWidth().panel(10.dp).padding(10.dp)
    Column(mod) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("● ", color = gearColor(a.gearGroup), fontSize = 14.sp)
            Text(
                (rank?.let { "#$it  " } ?: "") + dateFmt.format(Date(c.startMs)),
                fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium, fontSize = 14.sp,
                color = if (highlighted) AppColors.Accent else Color.Unspecified, modifier = Modifier.weight(1f),
            )
            if (rank == 1 && cmp.ranked.size > 1) Text(if (cmp.byFuel) "★ least fuel" else "★ quickest", fontSize = 12.sp, color = AppColors.Amber)
        }
        a.adjustedFuelMl?.let { adj ->
            val delta = cmp.adjustmentMl(a) ?: 0.0
            Text(
                "%.0f mL adjusted  (%.0f mL measured, %+.0f for speed/height)".format(adj, c.fuelMl ?: 0.0, delta),
                fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
        }
        Text(climbResult(c), fontSize = 13.sp)
        climbStyle(c).takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 12.sp, color = AppColors.Dim) }
    }
}
