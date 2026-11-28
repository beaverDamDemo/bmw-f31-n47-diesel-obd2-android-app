package io.github.beaverdamdemo.dieselobd

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import io.github.beaverdamdemo.dieselobd.ui.F31Theme
import io.github.beaverdamdemo.dieselobd.ui.LiveScreen
import io.github.beaverdamdemo.dieselobd.ui.RideDetailScreen
import io.github.beaverdamdemo.dieselobd.ui.RidesScreen
import io.github.beaverdamdemo.dieselobd.ui.UpdateDialogs
import io.github.beaverdamdemo.dieselobd.update.Updater

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            F31Theme {
                var permissionsAnswered by remember { mutableIntStateOf(0) }
                PermissionRequester(onResult = { permissionsAnswered++ })
                AskToEnableBluetooth(permissionsAnswered)
                KeepScreenOnWhileConnected()
                AppRoot()
            }
        }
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
        ObdManager.refreshBluetoothState()
    }
    LaunchedEffect(btOn, auto, stopped, permissionsAnswered) {
        if (btOn || !auto || stopped || ObdManager.askedToEnableBluetooth) return@LaunchedEffect
        if (ObdManager.lastDeviceAddress == null || !ObdManager.hasBluetoothPermission()) return@LaunchedEffect
        ObdManager.askedToEnableBluetooth = true
        runCatching { launcher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
    }
}

@Composable
private fun PermissionRequester(onResult: () -> Unit) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ObdManager.onPermissionsChanged()
        onResult()
    }
    LaunchedEffect(Unit) {
        launcher.launch(
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        )
    }
}

private enum class Tab(val label: String, val icon: String) {
    LIVE("Live", "◉"),
    DATA("Data", "▤"),
    RIDES("Rides", "≡"),
    DIAG("Diagnostics", "⚠"),
    APP("App", "⚙"),
}

@Composable
private fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openRide by rememberSaveable { mutableStateOf<Long?>(null) }

    val snackbar = remember { SnackbarHostState() }

    BackHandler(enabled = openRide != null) { openRide = null }

    // Check GitHub for a newer version every time the app is opened.
    LaunchedEffect(Unit) { Updater.check() }
    UpdateDialogs(snackbar)
    CrashNoticeDialog()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i; openRide = null },
                        icon = { Text(t.icon) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (Tab.entries[tab]) {
                Tab.LIVE -> LiveScreen()
                Tab.DATA -> DataScreen()
                Tab.RIDES -> {
                    val id = openRide
                    if (id == null) RidesScreen(onOpen = { openRide = it })
                    else RideDetailScreen(rideId = id, onBack = { openRide = null })
                }
                Tab.DIAG -> DiagnosticsScreen()
                Tab.APP -> AppScreen()
            }
        }
    }
}
