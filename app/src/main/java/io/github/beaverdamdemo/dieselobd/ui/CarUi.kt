package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.CarIdentity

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
    if (editingMass) CarMassDialog(shown) { editingMass = false }
}
