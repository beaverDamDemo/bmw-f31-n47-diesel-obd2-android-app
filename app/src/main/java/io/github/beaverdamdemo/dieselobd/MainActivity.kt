package io.github.beaverdamdemo.dieselobd

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beaverdamdemo.dieselobd.ui.AppColors
import io.github.beaverdamdemo.dieselobd.ui.BrandHeader
import io.github.beaverdamdemo.dieselobd.ui.NavIcons
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ui.AppScreen
import io.github.beaverdamdemo.dieselobd.ui.CrashNoticeDialog
import io.github.beaverdamdemo.dieselobd.ui.DataScreen
import io.github.beaverdamdemo.dieselobd.ui.DiagnosticsScreen
import io.github.beaverdamdemo.dieselobd.ui.DieselScopeTheme
import io.github.beaverdamdemo.dieselobd.ui.LiveScreen
import io.github.beaverdamdemo.dieselobd.ui.RideDetailScreen
import io.github.beaverdamdemo.dieselobd.ui.RideSavedDialog
import io.github.beaverdamdemo.dieselobd.service.RideNotifier
import io.github.beaverdamdemo.dieselobd.ui.RidesScreen
import io.github.beaverdamdemo.dieselobd.ui.RidesSection
import io.github.beaverdamdemo.dieselobd.ui.UpdateDialogs
import io.github.beaverdamdemo.dieselobd.update.Updater

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleRideIntent(intent)
        setContent {
            DieselScopeTheme {
                var permissionsAnswered by remember { mutableIntStateOf(0) }
                PermissionRequester(onResult = { permissionsAnswered++ })
                AskToEnableBluetooth(permissionsAnswered)
                KeepScreenOnWhileConnected()
                AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleRideIntent(intent)
    }

    /** Opened from the "Ride saved" notification: offer saving that ride. */
    private fun handleRideIntent(intent: Intent?) {
        val id = intent?.getLongExtra(RideNotifier.EXTRA_RIDE_ID, -1L) ?: -1L
        if (id < 0) return
        intent?.removeExtra(RideNotifier.EXTRA_RIDE_ID) // Not again after rotation.
        if (ObdManager.finishedRide.value?.rideId != id) ObdManager.offerSavingRide(id)
    }

    override fun onStart() {
        super.onStart()
        ObdManager.setAppVisible(true)
    }

    override fun onStop() {
        ObdManager.setAppVisible(false)
        super.onStop()
    }

    @Composable
    private fun KeepScreenOnWhileConnected() {
        val conn by ObdManager.connection.collectAsStateWithLifecycle()
        // Not while (auto-)connecting to a car that may be parked: the screen would never time out.
        val keepOn = conn.state == ConnState.CONNECTED || conn.reconnecting
        LaunchedEffect(keepOn) {
            if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

/**
 * When auto-connect has an adapter to go to but Bluetooth is off, shows Android's one-tap
 * "Allow app to turn on Bluetooth?" dialog – once each time the app is opened.
 */
@Composable
private fun AskToEnableBluetooth(permissionsAnswered: Int) {
    val btOn by ObdManager.bluetoothOn.collectAsStateWithLifecycle()
    val auto by ObdManager.autoConnect.collectAsStateWithLifecycle()
    val stopped by ObdManager.userStopped.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        ObdManager.systemPromptOpen = false
        ObdManager.refreshBluetoothState()
    }
    LaunchedEffect(btOn, auto, stopped, permissionsAnswered) {
        if (btOn || !auto || stopped || ObdManager.askedToEnableBluetooth) return@LaunchedEffect
        if (ObdManager.lastDeviceAddress == null || !ObdManager.hasBluetoothPermission()) return@LaunchedEffect
        ObdManager.askedToEnableBluetooth = true
        ObdManager.systemPromptOpen = true
        runCatching { launcher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            .onFailure { ObdManager.systemPromptOpen = false }
    }
}

@Composable
private fun PermissionRequester(onResult: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ObdManager.systemPromptOpen = false
        ObdManager.onPermissionsChanged()
        onResult()
    }
    LaunchedEffect(Unit) {
        // Only ask when something is missing: an "instant" answer for already-granted
        // permissions used to arrive while the Bluetooth prompt was open and caused a second one.
        val missing = arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        ).filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return@LaunchedEffect
        ObdManager.systemPromptOpen = true
        launcher.launch(missing.toTypedArray())
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    LIVE("Live", NavIcons.Live),
    DATA("Data", NavIcons.Data),
    RIDES("Rides", NavIcons.Rides),
    DIAG("Diagnostics", NavIcons.Diagnostics),
    APP("App", NavIcons.App),
}

@Composable
private fun AppRoot() {
    // The tabs can be swiped as well as tapped: the content is a pager, the bottom bar follows it.
    val pager = rememberPagerState(pageCount = { Tab.entries.size })
    val tab = pager.currentPage
    val scope = rememberCoroutineScope()
    fun goTo(t: Int, animate: Boolean = true) {
        scope.launch { if (animate) pager.animateScrollToPage(t) else pager.scrollToPage(t) }
    }
    var openRide by rememberSaveable { mutableStateOf<Long?>(null) }
    // Rides tab: which section (rides / climbs / efficiency), and the hill being compared.
    var ridesSection by rememberSaveable { mutableStateOf(RidesSection.RIDES) }
    var openHill by rememberSaveable { mutableStateOf<Long?>(null) }

    val snackbar = remember { SnackbarHostState() }

    BackHandler(enabled = openRide != null) { openRide = null }

    // Check GitHub for a newer version every time the app is opened.
    LaunchedEffect(Unit) { Updater.check() }
    UpdateDialogs(snackbar)
    CrashNoticeDialog()
    RideSavedDialog(onOpenRide = { id -> goTo(Tab.RIDES.ordinal, animate = false); openRide = id })

    Scaffold(
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(
                    data,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = AppColors.Text,
                    actionColor = AppColors.Accent,
                )
            }
        },
        topBar = { BrandHeader(Tab.entries[tab].label) },
        bottomBar = {
            Column {
                HorizontalDivider(color = AppColors.Border)
                NavigationBar(containerColor = AppColors.Background, tonalElevation = 0.dp) {
                    Tab.entries.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { goTo(i); openRide = null },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label, fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = AppColors.Accent,
                                selectedTextColor = AppColors.Accent,
                                indicatorColor = AppColors.Accent.copy(alpha = 0.14f),
                                unselectedIconColor = AppColors.Dim,
                                unselectedTextColor = AppColors.Dim,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        // No swiping while a ride or a hill comparison is open: a sideways finger movement there
        // should not throw you out of it. The Live tab swipes through its own pages first.
        val inDetail = openRide != null || (ridesSection == RidesSection.CLIMBS && openHill != null)
        HorizontalPager(
            pager,
            Modifier.fillMaxSize().padding(padding),
            userScrollEnabled = !(tab == Tab.RIDES.ordinal && inDetail),
            key = { Tab.entries[it].name },
        ) { page ->
            when (Tab.entries[page]) {
                Tab.LIVE -> LiveScreen()
                Tab.DATA -> DataScreen()
                Tab.RIDES -> {
                    val id = openRide
                    if (id == null) RidesScreen(
                        onOpen = { openRide = it },
                        section = ridesSection, onSection = { ridesSection = it },
                        openHill = openHill, onOpenHill = { openHill = it },
                    )
                    else RideDetailScreen(rideId = id, onBack = { openRide = null })
                }
                Tab.DIAG -> DiagnosticsScreen()
                Tab.APP -> AppScreen()
            }
        }
    }
}
