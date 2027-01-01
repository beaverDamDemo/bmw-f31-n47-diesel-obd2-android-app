package io.github.beaverdamdemo.dieselobd.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ConnState
import io.github.beaverdamdemo.dieselobd.LiveValue
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.PidInfo
import io.github.beaverdamdemo.dieselobd.PidState
import io.github.beaverdamdemo.dieselobd.WarmupStatus
import io.github.beaverdamdemo.dieselobd.obd.BluetoothClassicTransport
import io.github.beaverdamdemo.dieselobd.obd.DemoTransport
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import io.github.beaverdamdemo.dieselobd.data.GearTable
import io.github.beaverdamdemo.dieselobd.data.Sun
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids
import io.github.beaverdamdemo.dieselobd.obd.ValueDocs
import io.github.beaverdamdemo.dieselobd.obd.ValueOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** One tile on the live screen. */
private data class TileSpec(
    val key: String,
    val label: String,
    val unit: String,
    val decimals: Int,
    val color: (Double) -> Color = { Color.White },
)

private fun tile(pid: io.github.beaverdamdemo.dieselobd.obd.Pid, color: (Double) -> Color = { Color.White }) =
    TileSpec(pid.key, pid.label, pid.unit, pid.decimals, color)

/**
 * Smooth colour scale: [stops] are (value, colour) in rising value order; between two stops the
 * colour is blended, below the first / above the last it stays at the end colour.
 */
private fun ramp(vararg stops: Pair<Double, Color>): (Double) -> Color = { v ->
    val i = stops.indexOfFirst { it.first > v }
    when (i) {
        0 -> stops.first().second
        -1 -> stops.last().second
        else -> {
            val (a, ca) = stops[i - 1]
            val (b, cb) = stops[i]
            lerp(ca, cb, ((v - a) / (b - a)).toFloat())
        }
    }
}

// Colour meanings: blue = cold, white = normal, amber = working hard, orange/red = warning.
private val Cold = AppColors.Accent
private val Normal = Color.White
private val Effort = AppColors.Amber

/** Coolant/oil: blue while cold, white when warm, orange then red when too hot. */
private val COOLANT_COLOR = ramp(40.0 to Cold, 80.0 to Normal, 102.0 to Normal, 106.0 to AppColors.Warn, 110.0 to AppColors.Bad)
private val OIL_COLOR = ramp(40.0 to Cold, 85.0 to Normal, 115.0 to Normal, 122.0 to AppColors.Warn, 130.0 to AppColors.Bad)
/** Diesel: past ~3000 rpm it turns orange, red near the limiter. */
private val RPM_COLOR = ramp(2800.0 to Normal, 3500.0 to AppColors.Warn, 4200.0 to AppColors.Bad)
/** Petrol revs much higher: orange past ~5000, red near the ~6200 limiter. */
private val PETROL_RPM_COLOR = ramp(4500.0 to Normal, 5300.0 to AppColors.Warn, 6000.0 to AppColors.Bad)
/** Lambda: amber when running rich (full load enrichment), white near 1, blue when lean / fuel cut. */
private val LAMBDA_COLOR = ramp(0.85 to Effort, 0.97 to Normal, 1.03 to Normal, 1.3 to Cold)
private val AFR_COLOR = ramp(12.5 to Effort, 14.3 to Normal, 15.1 to Normal, 19.0 to Cold)
/** Fuel trims: within ±10 % is normal; beyond that the engine is correcting a lot (leak, injector, sensor). */
private val TRIM_COLOR = ramp(-25.0 to AppColors.Bad, -15.0 to AppColors.Warn, -10.0 to Normal, 10.0 to Normal, 15.0 to AppColors.Warn, 25.0 to AppColors.Bad)
/** How hard the engine is asked to work: white when cruising, amber at full effort. */
private val BOOST_COLOR = ramp(0.3 to Normal, 1.6 to Effort)
private val LOAD_COLOR = ramp(40.0 to Normal, 100.0 to Effort)
private val PEDAL_COLOR = ramp(30.0 to Normal, 100.0 to Effort)
/** Intake / charge air: hot air means less power and more stress. */
private val IAT_COLOR = ramp(35.0 to Normal, 50.0 to AppColors.Warn, 65.0 to AppColors.Bad)
private val CAC_COLOR = ramp(45.0 to Normal, 60.0 to AppColors.Warn, 75.0 to AppColors.Bad)
/** Exhaust: blue when cold, orange in the DPF-regeneration range, red when really hot. */
private val EGT_COLOR = ramp(150.0 to Cold, 250.0 to Normal, 500.0 to Normal, 650.0 to AppColors.Warn, 800.0 to AppColors.Bad)
private val DPF_TEMP_COLOR = ramp(150.0 to Cold, 250.0 to Normal, 450.0 to Normal, 600.0 to AppColors.Warn, 800.0 to AppColors.Bad)
/** Battery: red when flat or overcharging, orange when low, white in the normal range. */
private val VOLTAGE_COLOR = ramp(11.8 to AppColors.Bad, 12.2 to AppColors.Warn, 12.5 to Normal, 14.8 to Normal, 15.3 to AppColors.Bad)
/** Ambient: blue near freezing (ice on the road). */
private val AMBIENT_COLOR = ramp(1.0 to Cold, 5.0 to Normal)

/**
 * Everything the live screen may show, most important first. The first [TILE_COUNT] that the car
 * actually answers become the big tiles, the next few go into the small line underneath.
 * This order only decides WHICH values are shown; on screen they are arranged in the logical
 * [ValueOrder] (RPM first, then the rest of engine, air & turbo, fuel, temperatures…).
 */
private val DIESEL_PRIORITY = listOf(
    tile(Pids.RPM, RPM_COLOR),
    tile(Pids.SPEED),
    tile(Pids.PEDAL, PEDAL_COLOR),
    TileSpec(DerivedKeys.BOOST, "Boost", "bar", 2, BOOST_COLOR),
    tile(Pids.COOLANT, COOLANT_COLOR),
    tile(Pids.LOAD, LOAD_COLOR),
    tile(Pids.MAF),
    tile(Pids.RAIL),
    tile(Pids.RAIL_CMD),
    tile(Pids.INJ_QTY),
    TileSpec(DerivedKeys.BOOST_TARGET, "Boost target", "bar", 2),
    tile(Pids.VGT_ACT),
    tile(Pids.INJ_TIMING),
    tile(Pids.TORQUE_ACT),
    tile(Pids.IAT, IAT_COLOR),
    tile(Pids.FUEL_RATE),
    TileSpec(DerivedKeys.FUEL_L100, "Fuel now", "L/100", 1),
    tile(Pids.OIL, OIL_COLOR),
    tile(Pids.EGR_CMD),
    tile(Pids.THROTTLE),
    tile(Pids.EGT, EGT_COLOR),
    tile(Pids.DPF_TEMP, DPF_TEMP_COLOR),
    tile(Pids.DPF_DP),
    tile(Pids.CAC_TEMP, CAC_COLOR),
    tile(Pids.BOOST_ACT),
    tile(Pids.VGT_CMD),
    tile(Pids.FUEL_TEMP),
    tile(Pids.TURBO_RPM),
    TileSpec(DerivedKeys.VOLTAGE, "Batt", "V", 1, VOLTAGE_COLOR),
    tile(Pids.AMBIENT, AMBIENT_COLOR),
)

/** Petrol engine (e.g. VW 1.2 TSI): mixture, ignition and fuel use instead of rail, EGR and DPF. */
private val PETROL_PRIORITY = listOf(
    tile(Pids.RPM, PETROL_RPM_COLOR),
    tile(Pids.SPEED),
    tile(Pids.PEDAL, PEDAL_COLOR),
    TileSpec(DerivedKeys.BOOST, "Boost", "bar", 2, BOOST_COLOR),
    tile(Pids.COOLANT, COOLANT_COLOR),
    tile(Pids.LOAD, LOAD_COLOR),
    TileSpec(DerivedKeys.FUEL_L100, "Fuel now", "L/100", 1),
    tile(Pids.LAMBDA, LAMBDA_COLOR),
    tile(Pids.LAMBDA_V, LAMBDA_COLOR),
    tile(Pids.LAMBDA_CMD, LAMBDA_COLOR),
    tile(Pids.TIMING_ADV),
    tile(Pids.STFT, TRIM_COLOR),
    tile(Pids.LTFT, TRIM_COLOR),
    tile(Pids.FUEL_RATE),
    TileSpec(DerivedKeys.FUEL_CALC, "Fuel", "L/h", 1),
    tile(Pids.MAF),
    tile(Pids.IAT, IAT_COLOR),
    tile(Pids.OIL, OIL_COLOR),
    tile(Pids.THROTTLE),
    TileSpec(DerivedKeys.AFR, "AFR", ":1", 1, AFR_COLOR),
    tile(Pids.CAT_TEMP),
    tile(Pids.FUEL_SYS),
    TileSpec(DerivedKeys.VOLTAGE, "Batt", "V", 1, VOLTAGE_COLOR),
    tile(Pids.AMBIENT, AMBIENT_COLOR),
)

private fun priority(engine: EngineType) = if (engine == EngineType.PETROL) PETROL_PRIORITY else DIESEL_PRIORITY

/** Tiles per page on a phone; a tablet shows more (see [LiveScreen]). */
private const val TILE_COUNT = 12
/** Phone held sideways: little height, so 2 rows of 4 that are still readable. */
private const val PHONE_LANDSCAPE_TILES = 8
private const val TABLET_PORTRAIT_TILES = 18
private const val TABLET_LANDSCAPE_TILES = 16
private const val EXTRA_COUNT = 6
/** Live pages of [TILE_COUNT] tiles each; page 1 is the main one above, the rest hold what is left. */
private const val MAX_PAGES = 3

/**
 * Candidates for pages 2 and 3: every PID (plus calculated values) that is not already in the
 * priority list. Raw MAP and absolute boost target are left out: they are shown as Boost / Boost target.
 */
private fun more(engine: EngineType): List<TileSpec> {
    val inPriority = priority(engine).map { it.key }.toSet()
    val hidden = setOf(Pids.MAP.key, Pids.BOOST_CMD.key)
    return Pids.ALL.filter { it.key !in inPriority && it.key !in hidden }.map { tile(it) } +
        listOf(
            TileSpec(DerivedKeys.KMH_PER_1000, "Per 1000 rpm", "km/h", 1),
            TileSpec(DerivedKeys.AFR, "AFR", ":1", 1, AFR_COLOR),
        ).filter { it.key !in inPriority }
}

private fun isAvailable(key: String, info: Map<String, PidInfo>, engine: EngineType): Boolean {
    if (info.isEmpty()) return true // Not scanned yet: show the defaults.
    fun works(k: String) = info[k]?.state == PidState.WORKING
    if (key == DerivedKeys.VOLTAGE) return true
    if (key == DerivedKeys.AFR) return works(Pids.LAMBDA.key) || works(Pids.LAMBDA_V.key)
    // Measured and voltage-type lambda are the same thing: show the second only if the first is missing.
    if (key == Pids.LAMBDA_V.key) return works(key) && !works(Pids.LAMBDA.key)
    val petrolCalc = engine == EngineType.PETROL && works(Pids.MAF.key) && !works(Pids.FUEL_RATE.key)
    if (key == DerivedKeys.FUEL_CALC) return petrolCalc
    if (key == DerivedKeys.FUEL_L100) return petrolCalc || (works(Pids.FUEL_RATE.key) && works(Pids.SPEED.key))
    if (key == DerivedKeys.BOOST) return info[Pids.MAP.key]?.state == PidState.WORKING
    if (key == DerivedKeys.BOOST_TARGET) return info[Pids.BOOST_CMD.key]?.state == PidState.WORKING
    if (key == DerivedKeys.KMH_PER_1000) return info[Pids.RPM.key]?.state == PidState.WORKING && info[Pids.SPEED.key]?.state == PidState.WORKING
    return info[key]?.state == PidState.WORKING
}

private val logical = compareBy<TileSpec> { ValueOrder.index(it.key) }

/**
 * Live pages, each up to [tileCount] tiles in logical order. Page 1 = the most important values
 * the car answers (as before); pages 2 and 3 = everything else it answers, only as many pages as
 * there are values for. Before the first scan only page 1 exists (we don't know what works yet).
 */
private fun choosePages(info: Map<String, PidInfo>, engine: EngineType, tileCount: Int): List<List<TileSpec>> {
    val prio = priority(engine)
    val avail = if (info.isEmpty()) prio else prio.filter { isAvailable(it.key, info, engine) }
    // Battery voltage always goes into the small line, never takes a big tile.
    val tiles = avail.filter { it.key != DerivedKeys.VOLTAGE }
    val main = tiles.take(tileCount).sortedWith(logical)
    if (info.isEmpty()) return listOf(main)
    val rest = (tiles.drop(tileCount) + more(engine).filter { isAvailable(it.key, info, engine) }).sortedWith(logical)
    return listOf(main) + rest.chunked(tileCount).take(MAX_PAGES - 1)
}

/** The small line under the tiles: the most important values that are NOT on the page shown. */
private fun chooseExtras(info: Map<String, PidInfo>, engine: EngineType, page: List<TileSpec>): List<TileSpec> {
    val onPage = page.map { it.key }.toSet()
    val prio = priority(engine)
    val avail = if (info.isEmpty()) prio else prio.filter { isAvailable(it.key, info, engine) }
    return avail.filter { it.key !in onPage }.take(EXTRA_COUNT).sortedWith(logical)
}

/** What fills the Live tab: the value tiles, the RPM × load map or only a rev counter. */
private enum class LiveView { TILES, MAP, RPM }

@Composable
fun LiveScreen() {
    val conn by ObdManager.connection.collectAsStateWithLifecycle()
    val live by ObdManager.live.collectAsStateWithLifecycle()
    val hz by ObdManager.pollHz.collectAsStateWithLifecycle()
    val rec by ObdManager.recording.collectAsStateWithLifecycle()
    val gps by ObdManager.gps.collectAsStateWithLifecycle()
    val pidInfo by ObdManager.pidInfo.collectAsStateWithLifecycle()
    val warmup by ObdManager.warmup.collectAsStateWithLifecycle()
    val engine = conn.engine
    val car by ObdManager.connectedCar.collectAsStateWithLifecycle()
    // Tablet: more tiles; held sideways, the RPM × load map stays beside them.
    val tablet = ScreenSize.isTablet()
    val landscape = ScreenSize.isLandscape()
    val sideMap = tablet && landscape
    val tileCount = when {
        !tablet -> if (landscape) PHONE_LANDSCAPE_TILES else TILE_COUNT
        landscape -> TABLET_LANDSCAPE_TILES
        else -> TABLET_PORTRAIT_TILES
    }
    val pages = remember(pidInfo, engine, tileCount) { choosePages(pidInfo, engine, tileCount) }
    // Page 1 is the default every time the Live tab opens; swipe or tap 2/3 for the rest.
    val pager = rememberPagerState(pageCount = { pages.size })
    val currentPage = pages.getOrElse(pager.currentPage) { pages.first() }
    val extras = remember(pidInfo, engine, currentPage) { chooseExtras(pidInfo, engine, currentPage) }
    val btOn by ObdManager.bluetoothOn.collectAsStateWithLifecycle()
    val retryAt by ObdManager.autoRetryAt.collectAsStateWithLifecycle()
    val stopMin by ObdManager.autoStopMinutes.collectAsStateWithLifecycle()
    val lastShift by ObdManager.lastShift.collectAsStateWithLifecycle()
    val dpf by ObdManager.dpfRegen.collectAsStateWithLifecycle()
    val rpmLoad by ObdManager.rpmLoad.collectAsStateWithLifecycle()
    val rpmStyle by ObdManager.rpmStyle.collectAsStateWithLifecycle()
    val gaugeOptions by ObdManager.gaugeOptions.collectAsStateWithLifecycle()
    val boostPeak by ObdManager.boostPeak.collectAsStateWithLifecycle()
    val ridesVersion by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    // The gears are learned from the car's stored rides, again after every ride.
    val gears by produceState<GearTable?>(null, conn.carId, ridesVersion) {
        value = conn.carId?.let { id -> withContext(Dispatchers.IO) { runCatching { ObdManager.db.gearTable(id) }.getOrNull() } }
    }
    var view by rememberSaveable { mutableStateOf(LiveView.TILES) }
    var showPicker by remember { mutableStateOf(false) }
    var infoKey by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Connect button: last adapter directly, picker only when there is none.
    fun connectOrPick() {
        if (!ObdManager.connectLast()) showPicker = true
    }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        ObdManager.refreshBluetoothState()
        scope.launch {
            // The adapter needs a moment to come up after the user allowed it.
            val on = withTimeoutOrNull(5000) { ObdManager.bluetoothOn.first { it } } ?: false
            if (on) connectOrPick()
        }
    }
    fun onConnect() {
        when {
            !ObdManager.hasBluetoothPermission() -> showPicker = true // Explains the missing permission.
            !btOn -> runCatching { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                .onFailure { showPicker = true }
            else -> connectOrPick()
        }
    }

    // Tick once a second so "stale" values and the recording timer update.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            now = System.currentTimeMillis()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp)) {
        val retryInS = retryAt?.let { ((it - now + 999) / 1000).coerceAtLeast(0) }
        // Only the rev counter while driving; without a connection the status and Connect stay visible.
        val rpmOnly = view == LiveView.RPM && conn.state == ConnState.CONNECTED
        if (!rpmOnly) {
            StatusBar(conn.state, conn.device, conn.message, conn.protocol, hz, gps.enabled, gps.hasFix, gps.accuracyM, btOn, retryInS)
            Spacer(Modifier.height(4.dp))
        }
        if (conn.state == ConnState.CONNECTED || conn.reconnecting) DpfBanner(dpf, now)

        fun fresh(key: String) = live[key]?.takeIf { now - it.timeMs <= 3_000 }?.value
        // Temperatures are read every few seconds only.
        fun slow(key: String) = live[key]?.takeIf { now - it.timeMs <= 60_000 }?.value
        val gearNow = gears?.gear(fresh(Pids.RPM.key), fresh(Pids.SPEED.key))
        fun gaugeExtras() = GaugeExtras(
            texts = buildMap {
                val speed = fresh(Pids.SPEED.key)
                speed?.let { put(GaugeExtra.SPEED, "%.0f".format(it)) }
                gearNow?.let { put(GaugeExtra.GEAR, "$it") }
                slow(Pids.AMBIENT.key)?.let { put(GaugeExtra.OUTSIDE, "%.0f".format(it)) }
                slow(Pids.COOLANT.key)?.let { put(GaugeExtra.COOLANT, "%.0f".format(it)) }
                rec?.let { val min = (now - it.startMs).coerceAtLeast(0) / 60_000; put(GaugeExtra.TRIP, "%d:%02d".format(min / 60, min % 60)) }
            },
            gear = gearNow, gearsKnown = gears != null,
            coolantC = slow(Pids.COOLANT.key),
            boostBar = fresh(DerivedKeys.BOOST), boostPeakBar = boostPeak,
            darkness = Sun.darkness(now, gps.lat, gps.lon, java.time.LocalTime.now().hour),
        )
        @Composable
        fun rpmLoadMap(modifier: Modifier) = RpmLoadMap(
            rpmLoad, "RPM × load since connecting – dot = now", modifier,
            currentRpm = fresh(Pids.RPM.key), currentLoad = fresh(Pids.LOAD.key),
        )
        @Composable
        fun tileGrid(modifier: Modifier) = BoxWithConstraints(modifier) {
            // Phone: 2 x 6 upright, 4 x 2 sideways. Tablet: 3 x 6 upright, 4 x 4 beside the map.
            val cols = when {
                tablet -> if (landscape) 4 else 3
                maxWidth > maxHeight -> 4
                else -> 2
            }
            // Every page uses the grid of page 1, so tiles keep their size when swiping.
            val rows = (pages.first().size.coerceAtLeast(1) + cols - 1) / cols
            HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 8.dp) { index ->
                val tiles = pages.getOrElse(index) { emptyList() }
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (r in 0 until rows) {
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (c in 0 until cols) {
                                val spec = tiles.getOrNull(r * cols + c)
                                Box(Modifier.weight(1f).fillMaxSize()) {
                                    if (spec != null) {
                                        ValueTile(spec, live[spec.key], now, isAvailable(spec.key, pidInfo, engine)) { infoKey = spec.key }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        when {
            view == LiveView.RPM -> RpmGauge(
                fresh(Pids.RPM.key), engine, car?.redline, RpmStyle.byName(rpmStyle), { ObdManager.setRpmStyle(it.name) },
                gaugeExtras(), gaugeOptions, { ObdManager.setGaugeOptions(it) },
                Modifier.weight(1f).fillMaxWidth(),
            )
            sideMap -> Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tileGrid(Modifier.weight(0.62f).fillMaxSize())
                rpmLoadMap(Modifier.weight(0.38f).fillMaxSize())
            }
            view == LiveView.MAP -> rpmLoadMap(Modifier.weight(1f).fillMaxWidth())
            else -> tileGrid(Modifier.weight(1f).fillMaxWidth())
        }

        Spacer(Modifier.height(4.dp))
        PageSelector(
            pageCount = pages.size,
            current = pager.currentPage,
            // Beside the tiles the map is always there, so it is never the selected view.
            view = if (sideMap && view == LiveView.MAP) LiveView.TILES else view,
            mapPill = !sideMap,
            onPage = { i -> view = LiveView.TILES; scope.launch { pager.animateScrollToPage(i) } },
            // Tapping the selected one again goes back to the tiles.
            onView = { v -> view = if (view == v) LiveView.TILES else v },
        )
        if (rpmOnly) return@Column
        Spacer(Modifier.height(4.dp))
        ExtrasLine(extras, live, now, warmupText(warmup, now, conn.state == ConnState.CONNECTED)) { infoKey = it }
        Spacer(Modifier.height(4.dp))

        // Controls
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (conn.state) {
                ConnState.CONNECTED ->
                    OutlinedButton(onClick = { ObdManager.disconnect() }) { Text("Disconnect") }
                ConnState.CONNECTING ->
                    OutlinedButton(onClick = { ObdManager.disconnect() }) { Text("Cancel") }
                else -> {
                    Button(onClick = { onConnect() }) { Text("Connect") }
                    // Switch adapter / demo mode.
                    OutlinedButton(
                        onClick = { showPicker = true },
                        contentPadding = ButtonDefaults.TextButtonContentPadding,
                    ) { Text("⋯") }
                }
            }
            RecordingIndicator(conn.state == ConnState.CONNECTED, rec, stopMin, lastShift, now, Modifier.weight(1f))
        }
    }

    infoKey?.let { ValueInfoDialog(it) { infoKey = null } }

    if (showPicker) {
        DevicePickerDialog(onDismiss = { showPicker = false }, btOn = btOn, onEnableBluetooth = {
            runCatching { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
        })
    }
}

@Composable
private fun StatusBar(
    state: ConnState, device: String, message: String, protocol: String, hz: Double,
    gpsEnabled: Boolean, gpsFix: Boolean, gpsAcc: Float?, btOn: Boolean, retryInS: Long?,
) {
    val (dot, label) = when (state) {
        ConnState.CONNECTED -> AppColors.Good to "Connected"
        ConnState.CONNECTING -> AppColors.Warn to message
        ConnState.ERROR -> AppColors.Bad to (message + if (retryInS != null) " – retrying in ${retryInS}s" else "")
        ConnState.DISCONNECTED -> AppColors.Dim to if (btOn) "Not connected" else "Bluetooth is off – tap Connect"
    }
    Column(Modifier.fillMaxWidth().panel(10.dp).padding(horizontal = 8.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(dot, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val gpsText = when {
                !gpsEnabled -> "GPS off"
                !gpsFix -> "GPS…"
                else -> "GPS ±${gpsAcc?.toInt() ?: "?"}m"
            }
            Text(gpsText, fontSize = 12.sp, color = if (gpsFix) AppColors.Good else AppColors.Dim)
        }
        if (state == ConnState.CONNECTED || state == ConnState.CONNECTING) {
            Text(
                listOf(device, protocol, if (hz > 0) "%.1f Hz".format(hz) else "").filter { it.isNotEmpty() }.joinToString("  •  "),
                fontSize = 11.sp, color = AppColors.Dim, maxLines = 1,
            )
        }
    }
}

@Composable
private fun ValueTile(spec: TileSpec, v: LiveValue?, now: Long, supported: Boolean, onClick: () -> Unit) {
    val stale = v == null || now - v.timeMs > Pids.maxAgeMs(spec.key, slowLink = !ObdManager.isCan)
    val text = when {
        !supported -> "n/a"
        v == null -> "—"
        else -> "%.${spec.decimals}f".format(v.value)
    }
    val color = when {
        v == null || !supported -> AppColors.Dim
        stale -> AppColors.Dim
        else -> spec.color(v.value)
    }
    val density = LocalDensity.current
    // Topic colour: a thin edge on the left and the label tint (engine = cyan, fuel = amber…).
    val accent = AppColors.group(ValueOrder.group(spec.key))
    BoxWithConstraints(
        Modifier.fillMaxSize().panel(8.dp)
            .drawBehind { drawRect(accent, size = Size(3.dp.toPx(), size.height)) }
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 6.dp, top = 3.dp, bottom = 2.dp),
    ) {
        // Value font fills the tile: limited by height (minus the label line) and by width
        // (reserve room for 4 digits so the size doesn't jump as values change, plus the unit).
        val labelH = 14.dp
        val unitW = (spec.unit.length * 11 + 8).dp // ~ width of the 16 sp unit text
        val chars = maxOf(text.length, 4)
        val byHeight = (maxHeight - labelH) * 0.92f
        val byWidth = (maxWidth - unitW) / (chars * 0.62f)
        val valueSp = with(density) { minOf(byHeight, byWidth).coerceIn(14.dp, 120.dp).toSp() }

        Text(
            spec.label.uppercase(), fontSize = 11.sp, lineHeight = 12.sp, color = accent.copy(alpha = 0.85f),
            fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart),
        )
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.align(Alignment.BottomStart)) {
            Text(
                text, fontSize = valueSp, lineHeight = valueSp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace, color = color, maxLines = 1, softWrap = false,
            )
            Spacer(Modifier.width(3.dp))
            Text(spec.unit, fontSize = 16.sp, lineHeight = 18.sp, color = AppColors.Dim, maxLines = 1, modifier = Modifier.padding(bottom = 5.dp))
        }
    }
}

@Composable
private fun warmupText(w: WarmupStatus, now: Long, connected: Boolean): String? {
    if (!connected && w.warmAfterS == null) return null
    fun mmss(s: Long) = "%d:%02d".format(s / 60, s % 60)
    val t = when {
        w.warmAfterS != null -> "Warm(${ObdManager.WARM_COOLANT_C.toInt()}°C) after ${mmss(w.warmAfterS)}"
        w.alreadyWarm -> "Warm(${ObdManager.WARM_COOLANT_C.toInt()}°C) at connect"
        w.startMs != null -> "Warm-up ${mmss(((now - w.startMs) / 1000).coerceAtLeast(0))}"
        else -> return null
    }
    return t.replace(' ', '\u00A0')
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtrasLine(
    extras: List<TileSpec>, live: Map<String, LiveValue>, now: Long, warmup: String?, onInfo: (String) -> Unit,
) {
    val plain = Color(0xFFCFD8DC)
    // key, text, colour
    val parts: List<Triple<String, String, Color>> =
        listOfNotNull(warmup?.let { Triple(ValueDocs.WARMUP_KEY, it, plain) }) + extras.mapNotNull { spec ->
            val v = live[spec.key] ?: return@mapNotNull null
            if (now - v.timeMs > 10_000) return@mapNotNull null
            // Same colour scale as the big tiles; "normal" stays the calm grey of this line.
            val c = spec.color(v.value).let { if (it == Color.White) plain else it }
            // Non-breaking spaces keep each item on one line when the row wraps.
            Triple(spec.key, ("${spec.label} " + "%.${spec.decimals}f".format(v.value) + spec.unit).replace(' ', '\u00A0'), c)
        }
    FlowRow(
        Modifier.fillMaxWidth().panel(10.dp).padding(horizontal = 4.dp, vertical = 1.dp),
        maxLines = 2,
    ) {
        if (parts.isEmpty()) Text(" ", fontSize = 13.sp, modifier = Modifier.padding(4.dp))
        for ((key, text, color) in parts) {
            Text(
                text, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = color,
                modifier = Modifier.clickable { onInfo(key) }.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ device picker

private data class DeviceEntry(val name: String, val address: String?, val device: BluetoothDevice?)

@SuppressLint("MissingPermission")
private fun bondedDevices(context: Context): List<DeviceEntry>? {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return null
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
    if (!adapter.isEnabled) return emptyList()
    return adapter.bondedDevices.orEmpty()
        .map { DeviceEntry(it.name ?: it.address, it.address, it) }
        // Put likely OBD adapters first.
        .sortedByDescending { e -> listOf("OBD", "ELM", "V-LINK", "VLINK", "ICAR", "VGATE", "KONNWEI").any { e.name.uppercase().contains(it) } }
}

@Composable
private fun DevicePickerDialog(onDismiss: () -> Unit, btOn: Boolean, onEnableBluetooth: () -> Unit) {
    val context = LocalContext.current
    val devices = remember(btOn) { bondedDevices(context) }
    val last = remember { ObdManager.lastDeviceAddress }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose adapter") },
        text = {
            Column {
                when {
                    devices == null -> Text(
                        "Bluetooth permission not granted. Allow \"Nearby devices\" for this app in Android settings.",
                        color = AppColors.Warn,
                    )
                    !btOn -> Button(onClick = onEnableBluetooth, modifier = Modifier.fillMaxWidth()) {
                        Text("Turn on Bluetooth")
                    }
                    devices.isEmpty() -> Text(
                        "No paired devices. Pair the ELM327 in Android Bluetooth settings first – PIN is usually 1234 or 0000.",
                        color = AppColors.Warn,
                    )
                }
                if (btOn && devices != null) {
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    }) { Text("Pair a new adapter…") }
                }
                LazyColumn(Modifier.fillMaxWidth().height(320.dp)) {
                    items(devices.orEmpty()) { d ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                d.address?.let { ObdManager.rememberDevice(it, d.name) }
                                d.device?.let { ObdManager.connect(BluetoothClassicTransport(it)) }
                                onDismiss()
                            }.padding(vertical = 10.dp)
                        ) {
                            Text(d.name + if (d.address == last) "   (last used)" else "", fontWeight = FontWeight.Bold)
                            Text(d.address.orEmpty(), fontSize = 12.sp, color = AppColors.Dim)
                        }
                        HorizontalDivider()
                    }
                    item {
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                ObdManager.connect(DemoTransport())
                                onDismiss()
                            }.padding(vertical = 10.dp)
                        ) {
                            Text("Demo mode (simulated car)", fontWeight = FontWeight.Bold, color = AppColors.Accent)
                            Text("Try the app without a car – BMW 320d diesel", fontSize = 12.sp, color = AppColors.Dim)
                        }
                        HorizontalDivider()
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                ObdManager.connect(DemoTransport(petrol = true))
                                onDismiss()
                            }.padding(vertical = 10.dp)
                        ) {
                            Text("Demo mode – petrol", fontWeight = FontWeight.Bold, color = AppColors.Accent)
                            Text("Simulated VW Polo 1.2 TSI", fontSize = 12.sp, color = AppColors.Dim)
                        }
                        HorizontalDivider()
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                ObdManager.connect(DemoTransport(older = true))
                                onDismiss()
                            }.padding(vertical = 10.dp)
                        ) {
                            Text("Demo mode – older petrol car", fontWeight = FontWeight.Bold, color = AppColors.Accent)
                            Text("Simulated small car from ~2004: slow connection, few values, no VIN", fontSize = 12.sp, color = AppColors.Dim)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Thin row to pick the Live page (1/3, 2/3, 3/3 – only as many as there are values for)
 * the RPM × load map or the rev counter. The pages can also be swiped.
 */
@Composable
private fun PageSelector(pageCount: Int, current: Int, view: LiveView, mapPill: Boolean, onPage: (Int) -> Unit, onView: (LiveView) -> Unit) {
    @Composable
    fun Pill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
        val shape = RoundedCornerShape(8.dp)
        Box(
            modifier.height(30.dp).clip(shape)
                .background(if (selected) AppColors.Accent.copy(alpha = 0.22f) else AppColors.TileBg)
                .border(1.dp, if (selected) AppColors.Accent else AppColors.Border, shape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) AppColors.Accent else AppColors.Dim, maxLines = 1,
            )
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 0 until pageCount) {
            Pill(if (pageCount == 1) "Tiles" else "${i + 1}/$pageCount", selected = view == LiveView.TILES && i == current, modifier = Modifier.weight(1f)) { onPage(i) }
        }
        // The map is always beside the tiles on a tablet held sideways: no button for it.
        if (mapPill) Pill("Map", selected = view == LiveView.MAP, modifier = Modifier.weight(1f)) { onView(LiveView.MAP) }
        Pill("RPM", selected = view == LiveView.RPM, modifier = Modifier.weight(1f)) { onView(LiveView.RPM) }
    }
}

/**
 * Recording is fully automatic; this shows whether a ride is being recorded right now.
 * Recording: blinking red dot, time, distance, gear changes. Otherwise: when it will start.
 * A gear change flashes in the second line for a few seconds.
 */
@Composable
private fun RecordingIndicator(
    connected: Boolean,
    rec: io.github.beaverdamdemo.dieselobd.RecordingStatus?,
    stopMin: Int,
    lastShift: io.github.beaverdamdemo.dieselobd.obd.GearShift?,
    now: Long,
    modifier: Modifier = Modifier,
) {
    val shiftFlash = lastShift?.takeIf { now - it.endMs < 3_500 }
    val blinkOn = (now / 500) % 2 == 0L
    Row(
        modifier.panel(10.dp)
            .background(if (rec != null) AppColors.Rec.copy(alpha = 0.14f) else Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dot = if (rec != null) AppColors.Rec.copy(alpha = if (blinkOn) 1f else 0.25f) else AppColors.Dim.copy(alpha = 0.5f)
        Box(Modifier.size(10.dp).background(dot, CircleShape))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            if (rec != null) {
                val s = ((now - rec.startMs) / 1000).coerceAtLeast(0)
                Text(
                    "REC  %d:%02d  •  %.1f km".format(s / 60, s % 60, rec.distanceKm),
                    fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF8A80),
                    fontFamily = FontFamily.Monospace, maxLines = 1,
                )
            } else {
                Text("Not recording", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppColors.Dim, maxLines = 1)
            }
            when {
                shiftFlash != null -> Text(
                    if (shiftFlash.direction > 0) "▲ SHIFT UP" else "▼ SHIFT DOWN",
                    fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppColors.Accent, maxLines = 1,
                )
                rec != null -> Text(
                    "${rec.gearShifts} gear changes  •  stops after $stopMin min standing",
                    fontSize = 11.sp, color = AppColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                else -> Text(
                    if (connected) "Starts automatically when the car moves" else "Starts when connected and driving",
                    fontSize = 11.sp, color = AppColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * DPF regeneration warning: while one is running, and for 2 minutes after it finished.
 * Switching the engine off mid-regeneration leaves soot in the filter; repeated, it clogs.
 */
@Composable
private fun DpfBanner(dpf: io.github.beaverdamdemo.dieselobd.obd.DpfRegenStatus, now: Long) {
    val source = if (dpf.fromDpfSensor) "DPF" else "catalyst"
    val start = dpf.startMs
    val lastEnd = dpf.lastEndMs
    val (title, detail, color) = when {
        dpf.active && start != null -> Triple(
            "⚠ DPF REGENERATION",
            "Running ${formatDuration(now - start)} · ${dpf.tempC?.let { "%.0f °C %s".format(it, source) } ?: ""}\n" +
                "Keep driving if you can – don't switch the engine off until it finishes.",
            AppColors.Warn,
        )
        lastEnd != null && now - lastEnd < 120_000 -> Triple(
            "✓ DPF REGENERATION FINISHED",
            "Took ${formatDuration(lastEnd - (dpf.lastStartMs ?: lastEnd))}. You can switch the engine off normally.",
            AppColors.Good,
        )
        else -> return
    }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 4.dp)
            .background(color.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(title, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(detail, fontSize = 12.sp, lineHeight = 15.sp)
    }
}
