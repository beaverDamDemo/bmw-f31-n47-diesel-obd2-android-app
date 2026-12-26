package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ConnState
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.CarIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Which of [cars] a screen shows: the one picked in a [CarBar], else the connected car, else the
 * car of the latest ride. Nothing to set up: with one car it is simply that car.
 */
@Composable
fun rememberShownCar(cars: List<Car>, latestRideCar: Long?): Car? {
    val picked by ObdManager.pickedCarId.collectAsStateWithLifecycle()
    val conn by ObdManager.connection.collectAsStateWithLifecycle()
    return CarIdentity.choose(cars, picked, conn.carId, latestRideCar)
}

/**
 * The car a screen's data is from, e.g. "BMW · diesel · turbo". With more than one car a row
 * of chips switches between them (one tap); [showWeight] adds the car + driver weight to change.
 */
@Composable
fun CarBar(cars: List<Car>, shown: Car, showWeight: Boolean = false) {
    var editingMass by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (cars.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (car in cars) {
                    FilterChip(
                        selected = car.id == shown.id,
                        onClick = { ObdManager.pickCar(car.id) },
                        label = { Text(car.label, fontSize = 12.sp) },
                    )
                }
            }
        } else {
            Text(shown.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        if (showWeight) {
            Text(
                "Car + driver weight: ${shown.massOrDefault} kg  (change)",
                fontSize = 12.sp, color = AppColors.Accent, modifier = Modifier.clickable { editingMass = true },
            )
        }
    }
    if (editingMass) CarDialog(shown) { editingMass = false }
}

/** App tab: every car the app has seen; tap one to name it or set its weight and red line. */
@Composable
fun CarsSection() {
    val version by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    val conn by ObdManager.connection.collectAsStateWithLifecycle()
    var cars by remember { mutableStateOf<List<Car>>(emptyList()) }
    var editing by remember { mutableStateOf<Car?>(null) }
    LaunchedEffect(version, conn.carId) { cars = withContext(Dispatchers.IO) { ObdManager.db.cars() } }

    Text("Your cars", fontWeight = FontWeight.Bold)
    Text(
        if (cars.isEmpty()) "Cars appear here by themselves the first time you connect to them."
        else "Recognised by themselves when you connect. Tap a car to name it or set its weight and red line.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    for (car in cars) {
        val zones = RpmZones.of(car.engine, car.redline)
        Column(Modifier.fillMaxWidth().clickable { editing = car }.padding(vertical = 4.dp)) {
            Text(car.label + if (car.id == conn.carId && conn.state == ConnState.CONNECTED) "  (connected)" else "", fontSize = 14.sp, color = AppColors.Accent)
            Text(
                listOfNotNull(
                    car.autoLabel.takeIf { car.name != null },
                    "red from ${zones.red} rpm" + if (car.redline == null) " (typical)" else "",
                    "${car.massOrDefault} kg" + if (car.massKg == null) " (default)" else "",
                    "no VIN".takeIf { car.vin == null },
                ).joinToString("  •  "),
                fontSize = 12.sp, color = AppColors.Dim,
            )
        }
    }
    editing?.let { CarDialog(it) { editing = null } }
}

/** Name, car + driver weight and red line of one car. An empty field = automatic. */
@Composable
fun CarDialog(car: Car, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(car.name.orEmpty()) }
    var mass by remember { mutableStateOf(car.massKg?.toString().orEmpty()) }
    var redline by remember { mutableStateOf(car.redline?.toString().orEmpty()) }
    val kg = mass.trim().toIntOrNull()
    val rpm = redline.trim().toIntOrNull()
    val massOk = mass.isBlank() || kg != null && kg in 500..4000
    val redlineOk = redline.isBlank() || rpm != null && rpm in RpmZones.REDLINE_RANGE
    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Car settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                    label = { Text("Name") }, placeholder = { Text(car.autoLabel) },
                )
                OutlinedTextField(
                    value = mass, onValueChange = { mass = it }, singleLine = true, isError = !massOk, keyboardOptions = numbers,
                    label = { Text("Car + driver weight") }, placeholder = { Text("${car.copy(massKg = null).massOrDefault}") }, suffix = { Text("kg") },
                )
                Text(
                    "For the climb comparison and efficiency map. A small car weighs about 1100 kg empty, a mid-size estate " +
                        "about 1500–1700 kg; add driver, passengers and luggage.",
                    fontSize = 12.sp, color = AppColors.Dim,
                )
                OutlinedTextField(
                    value = redline, onValueChange = { redline = it }, singleLine = true, isError = !redlineOk, keyboardOptions = numbers,
                    label = { Text("Red line") }, placeholder = { Text("${RpmZones.of(car.engine).red}") }, suffix = { Text("rpm") },
                )
                Text(
                    "Where red starts on the rev counter: look at the car's own dial or manual " +
                        "(${RpmZones.REDLINE_RANGE.first}–${RpmZones.REDLINE_RANGE.last}). Empty fields are filled in by the app.",
                    fontSize = 12.sp, color = AppColors.Dim,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = massOk && redlineOk, onClick = {
                ObdManager.setCarDetails(car.id, name.trim().ifEmpty { null }, kg, rpm)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
