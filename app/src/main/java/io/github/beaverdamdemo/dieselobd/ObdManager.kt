package io.github.beaverdamdemo.dieselobd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.Badge
import io.github.beaverdamdemo.dieselobd.data.BadgeLog
import io.github.beaverdamdemo.dieselobd.data.ClimbLog
import io.github.beaverdamdemo.dieselobd.data.CarIdentity
import io.github.beaverdamdemo.dieselobd.data.CarLog
import io.github.beaverdamdemo.dieselobd.data.RideDatabase
import io.github.beaverdamdemo.dieselobd.data.RideReview
import io.github.beaverdamdemo.dieselobd.data.RpmLoadGrid
import io.github.beaverdamdemo.dieselobd.obd.BluetoothClassicTransport
import io.github.beaverdamdemo.dieselobd.obd.BmwModuleResult
import io.github.beaverdamdemo.dieselobd.obd.BmwModuleScanner
import io.github.beaverdamdemo.dieselobd.obd.BmwUds
import io.github.beaverdamdemo.dieselobd.data.Sample
import io.github.beaverdamdemo.dieselobd.debug.DebugLog
import io.github.beaverdamdemo.dieselobd.drive.DriveSync
import io.github.beaverdamdemo.dieselobd.obd.DemoTransport
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Diagnostics
import io.github.beaverdamdemo.dieselobd.obd.DpfRegenDetector
import io.github.beaverdamdemo.dieselobd.obd.DpfRegenStatus
import io.github.beaverdamdemo.dieselobd.obd.Elm327
import io.github.beaverdamdemo.dieselobd.obd.GearShift
import io.github.beaverdamdemo.dieselobd.obd.GearShiftDetector
import io.github.beaverdamdemo.dieselobd.obd.ObdDisconnectedException
import io.github.beaverdamdemo.dieselobd.obd.ObdException
import io.github.beaverdamdemo.dieselobd.obd.ObdParser
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import io.github.beaverdamdemo.dieselobd.obd.FuelCalc
import io.github.beaverdamdemo.dieselobd.obd.ObdTransport
import io.github.beaverdamdemo.dieselobd.obd.Pid
import io.github.beaverdamdemo.dieselobd.obd.Pids
import io.github.beaverdamdemo.dieselobd.obd.SlowPoller
import io.github.beaverdamdemo.dieselobd.service.ObdService
import io.github.beaverdamdemo.dieselobd.service.RideNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

enum class ConnState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class ConnectionStatus(
    val state: ConnState = ConnState.DISCONNECTED,
    val device: String = "",
    val message: String = "Not connected",
    val protocol: String = "",
    val elmVersion: String = "",
    val fastMode: Boolean = false,
    val supportedPids: Set<Int> = emptySet(),
    /** True while trying to get a dropped link back (recording keeps running meanwhile). */
    val reconnecting: Boolean = false,
    /** Diesel or petrol, as the engine computer reports it (0101). */
    val engine: EngineType = EngineType.UNKNOWN,
    /** Vehicle identification number, if the car gives it (0902). */
    val vin: String? = null,
    /** The car in the app's list of cars (see [io.github.beaverdamdemo.dieselobd.data.Car]); new rides are saved with it. */
    val carId: Long? = null,
)

data class LiveValue(val value: Double, val timeMs: Long)

/**
 * Engine warm-up: time from engine start until coolant reaches [ObdManager.WARM_COOLANT_C].
 * [startMs] is wall-clock engine start (from the engine run-time PID if the car has it,
 * otherwise the first cold coolant reading). [warmAfterS] is set once warm.
 */
data class WarmupStatus(
    val startMs: Long? = null,
    val warmAfterS: Long? = null,
    val alreadyWarm: Boolean = false,
)

enum class PidState {
    /** Not checked yet (not connected since the app started). */
    UNKNOWN,
    /** The car answered with a valid value. */
    WORKING,
    /** The car says it supports the PID, but gave no usable answer. */
    NO_DATA,
    /** Not in the car's supported-PID list and no answer when asked anyway. */
    NOT_SUPPORTED,
}

/** Result of probing one PID; [detail] is the raw adapter answer for non-working ones. */
data class PidInfo(val state: PidState, val detail: String = "")

data class RecordingStatus(
    val rideId: Long,
    val startMs: Long,
    val samples: Int,
    val distanceKm: Double,
    val gearShifts: Int = 0,
)

/** A ride that just ended; the app offers to save a copy of it. */
data class FinishedRide(
    val rideId: Long,
    val durationMs: Long,
    val distanceKm: Double,
    val samples: Int,
    val gearShifts: Int,
    val review: RideReview? = null,
    /** Badges earned with this ride. */
    val badges: List<Badge> = emptyList(),
)

/** What the rev counter shows besides the revs (saved). [extra] is a `GaugeExtra` name. */
data class GaugeOptions(val extra: String? = null, val boost: Boolean = true, val nightDim: Boolean = true)

data class GpsStatus(
    val enabled: Boolean = false,
    val hasFix: Boolean = false,
    val accuracyM: Float? = null,
    val lat: Double? = null,
    val lon: Double? = null,
)

/**
 * App-wide singleton that owns the adapter connection, the polling loop, ride recording and GPS.
 * The UI only observes its StateFlows and calls its functions; [ObdService] keeps the process
 * alive (foreground notification) while connected.
 */
@SuppressLint("StaticFieldLeak") // Holds the application context only.
object ObdManager {
    private const val TAG = "ObdManager"
    const val RECORD_INTERVAL_MS = 500L // 2 samples per second
    const val WARM_COOLANT_C = 87.0
    private const val PREFS = "f31obd"
    private const val PREF_LAST_DEVICE = "last_device"
    private const val PREF_LAST_DEVICE_NAME = "last_device_name"
    private const val PREF_AUTO_CONNECT = "auto_connect"
    private const val PREF_AUTO_STOP_MIN = "auto_stop_min"
    private const val PREF_RPM_STYLE = "rpm_style"
    private const val PREF_GAUGE_EXTRA = "gauge_extra"
    private const val PREF_GAUGE_BOOST = "gauge_boost"
    private const val PREF_GAUGE_NIGHT = "gauge_night"

    /** Recording starts after this speed is held for [AUTO_START_HOLD_MS]. */
    private const val AUTO_START_KMH = 5.0
    private const val AUTO_START_HOLD_MS = 2_000L
    /** Below this the car counts as standing (GPS speed jitters a little when parked). */
    private const val STANDING_KMH = 3.0
    /** Standing time kept at the end of an automatically stopped ride. */
    private const val KEEP_AFTER_STOP_MS = 10_000L
    val AUTO_STOP_CHOICES_MIN = listOf(1, 3, 5, 10)

    /**
     * The engine computer no longer answering for this long means the ignition was switched off:
     * the ride ends at once. (Automatic start-stop at a red light keeps the ignition on, so the
     * car keeps answering and the ride goes on.)
     */
    private const val IGNITION_OFF_MS = 4_000L
    /** Same on a slow connection, where waking the engine computer again can take several seconds. */
    private const val IGNITION_OFF_SLOW_MS = 10_000L

    /** In-session reconnect attempts after the link drops, before the session (and ride) ends. */
    private const val RECONNECT_TRIES = 5
    /** Automatic connect attempts while the app is open, before giving up until next open. */
    private const val AUTO_TRIES = 6
    private val AUTO_BACKOFF_MS = longArrayOf(3_000, 5_000, 10_000, 20_000, 30_000)

    private lateinit var app: Context
    lateinit var db: RideDatabase
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _connection = MutableStateFlow(ConnectionStatus())
    val connection: StateFlow<ConnectionStatus> = _connection.asStateFlow()

    private val _live = MutableStateFlow<Map<String, LiveValue>>(emptyMap())
    val live: StateFlow<Map<String, LiveValue>> = _live.asStateFlow()

    /** Full polling cycles (all fast PIDs) per second. */
    private val _pollHz = MutableStateFlow(0.0)
    val pollHz: StateFlow<Double> = _pollHz.asStateFlow()

    private val _recording = MutableStateFlow<RecordingStatus?>(null)
    val recording: StateFlow<RecordingStatus?> = _recording.asStateFlow()

    private val _gps = MutableStateFlow(GpsStatus())
    val gps: StateFlow<GpsStatus> = _gps.asStateFlow()

    /** Incremented whenever the rides table changes, so lists can refresh. */
    private val _ridesVersion = MutableStateFlow(0)
    val ridesVersion: StateFlow<Int> = _ridesVersion.asStateFlow()

    /** Which PIDs this car answers, by PID key. Filled by the probe right after connecting. */
    private val _pidInfo = MutableStateFlow<Map<String, PidInfo>>(emptyMap())
    val pidInfo: StateFlow<Map<String, PidInfo>> = _pidInfo.asStateFlow()

    private val _warmup = MutableStateFlow(WarmupStatus())
    val warmup: StateFlow<WarmupStatus> = _warmup.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _terminal = MutableStateFlow<List<String>>(emptyList())
    val terminal: StateFlow<List<String>> = _terminal.asStateFlow()

    private val _autoConnect = MutableStateFlow(true)
    /** Connect to the last used adapter automatically while the app is open. */
    val autoConnect: StateFlow<Boolean> = _autoConnect.asStateFlow()

    private val _autoStopMinutes = MutableStateFlow(3)
    /** Minutes of standing still before an automatic stop (long enough for red lights). */
    val autoStopMinutes: StateFlow<Int> = _autoStopMinutes.asStateFlow()

    private val _lastShift = MutableStateFlow<GearShift?>(null)
    /** Most recent gear change detected (live, for the Live screen). */
    val lastShift: StateFlow<GearShift?> = _lastShift.asStateFlow()

    private val _dpfRegen = MutableStateFlow(DpfRegenStatus())
    /** DPF regeneration detected from exhaust temperatures (Live warning + notification). */
    val dpfRegen: StateFlow<DpfRegenStatus> = _dpfRegen.asStateFlow()
    private val dpfDetector = DpfRegenDetector()

    private val _rpmLoad = MutableStateFlow(RpmLoadGrid())
    /** Time spent per RPM × load cell since connecting (Live tab map). */
    val rpmLoad: StateFlow<RpmLoadGrid> = _rpmLoad.asStateFlow()
    @Volatile private var lastRpmLoadMs = 0L

    private val _finishedRide = MutableStateFlow<FinishedRide?>(null)
    /** Set when a ride ends; the UI offers "Save to…" and clears it. */
    val finishedRide: StateFlow<FinishedRide?> = _finishedRide.asStateFlow()

    private val _bluetoothOn = MutableStateFlow(false)
    val bluetoothOn: StateFlow<Boolean> = _bluetoothOn.asStateFlow()

    /** Wall-clock time of the next automatic connect attempt, or null if none is scheduled. */
    private val _autoRetryAt = MutableStateFlow<Long?>(null)
    val autoRetryAt: StateFlow<Long?> = _autoRetryAt.asStateFlow()

    /** Set when the user pressed Disconnect/Cancel; auto-connect stays quiet until they connect again. */
    private val _userStopped = MutableStateFlow(false)
    val userStopped: StateFlow<Boolean> = _userStopped.asStateFlow()

    private var autoJob: Job? = null
    @Volatile private var autoFailures = 0
    @Volatile private var currentTransport: ObdTransport? = null

    /** The "turn on Bluetooth?" prompt is shown at most once each time the app comes to the front. */
    var askedToEnableBluetooth = false

    /**
     * True while one of our system prompts (turn on Bluetooth, permissions) is open. Coming back
     * from it is not "opening the app again", so the Bluetooth prompt must not be re-armed then.
     */
    @Volatile var systemPromptOpen = false

    /** When true, every polling command is also written to the terminal log (debugging). */
    @Volatile var logPollingTraffic = false

    private var elm: Elm327? = null
    private var sessionJob: Job? = null
    private var recordJob: Job? = null
    private val pausePolling = AtomicInteger(0)

    private val shiftDetector = GearShiftDetector()
    /** Shifts detected while recording, waiting to be written to the ride. */
    private val pendingShifts = ConcurrentLinkedQueue<GearShift>()

    // Auto-record state; only touched on the main thread.
    @Volatile private var appVisible = false
    private var movingSinceMs: Long? = null
    private var lastMovingMs = 0L
    /** When set, samples after this time are dropped as the ride ends (standing-still tail). */
    @Volatile private var trimRideAfterMs: Long? = null

    @Volatile private var lastLocation: Location? = null
    private var locationListener: LocationListener? = null

    fun init(context: Context) {
        app = context.applicationContext
        db = RideDatabase(app)
        DriveSync.init(app, db)
        scope.launch(Dispatchers.IO) {
            runCatching { db.repairUnfinishedRides() }
            // Rides from before cars were saved: work out their car from the recorded values.
            runCatching { CarLog.ensureRideCars(db) }.onFailure { DebugLog.event("Linking rides to cars failed: ${it.message}") }
            runCatching { CarLog.ensureTurbo(db) }.onFailure { DebugLog.event("Turbo check failed: ${it.message}") }
            _ridesVersion.update { it + 1 }
        }
        _autoConnect.value = prefs().getBoolean(PREF_AUTO_CONNECT, true)
        _autoStopMinutes.value = prefs().getInt(PREF_AUTO_STOP_MIN, 3)
        _rpmStyle.value = prefs().getString(PREF_RPM_STYLE, null)
        _gaugeOptions.value = prefs().let {
            GaugeOptions(it.getString(PREF_GAUGE_EXTRA, null), it.getBoolean(PREF_GAUGE_BOOST, true), it.getBoolean(PREF_GAUGE_NIGHT, true))
        }
        scope.launch(Dispatchers.Main) {
            while (true) {
                delay(1000)
                runCatching { autoRecordTick() }.onFailure { Log.w(TAG, "Auto-record check failed", it) }
            }
        }
        refreshBluetoothState()
        ContextCompat.registerReceiver(
            app,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = refreshBluetoothState()
            },
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED, // System broadcasts are still delivered.
        )
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val lastDeviceAddress: String? get() = prefs().getString(PREF_LAST_DEVICE, null)
    val lastDeviceName: String? get() = prefs().getString(PREF_LAST_DEVICE_NAME, null)

    fun rememberDevice(address: String, name: String) {
        prefs().edit().putString(PREF_LAST_DEVICE, address).putString(PREF_LAST_DEVICE_NAME, name).apply()
    }


    /** When the engine computer last answered (wall clock), for [IGNITION_OFF_MS]. */
    @Volatile private var lastEcuAnswerMs = 0L

    private val _pickedCarId = MutableStateFlow<Long?>(null)
    /**
     * The car the user switched to on the efficiency or climb screens (only offered with more than
     * one car); null = automatic: the connected car, else the car of the latest ride.
     */
    val pickedCarId: StateFlow<Long?> = _pickedCarId.asStateFlow()

    fun pickCar(id: Long) {
        _pickedCarId.value = id
    }

    private val _connectedCar = MutableStateFlow<Car?>(null)
    /** The connected car with what the user set for it (name, red line); the last one after disconnecting. */
    val connectedCar: StateFlow<Car?> = _connectedCar.asStateFlow()

    private fun refreshConnectedCar() {
        _connectedCar.value = runCatching { db.car(_connection.value.carId) }.getOrNull()
    }

    /** Name, car + driver weight and red line of one car; null = automatic. */
    fun setCarDetails(carId: Long, name: String?, massKg: Int?, redline: Int?) {
        scope.launch(Dispatchers.IO) {
            db.setCarDetails(carId, name, massKg, redline)
            refreshConnectedCar()
            _ridesVersion.update { it + 1 }
        }
    }

    private val _rpmStyle = MutableStateFlow<String?>(null)
    /** Chosen look of the rev counter on the Live tab (a `RpmStyle` name); null = never changed. */
    val rpmStyle: StateFlow<String?> = _rpmStyle.asStateFlow()

    fun setRpmStyle(name: String) {
        prefs().edit().putString(PREF_RPM_STYLE, name).apply()
        _rpmStyle.value = name
    }

    private val _gaugeOptions = MutableStateFlow(GaugeOptions())
    val gaugeOptions: StateFlow<GaugeOptions> = _gaugeOptions.asStateFlow()

    fun setGaugeOptions(o: GaugeOptions) {
        prefs().edit().putString(PREF_GAUGE_EXTRA, o.extra).putBoolean(PREF_GAUGE_BOOST, o.boost).putBoolean(PREF_GAUGE_NIGHT, o.nightDim).apply()
        _gaugeOptions.value = o
    }

    private val _boostPeak = MutableStateFlow<Double?>(null)
    /** Highest boost since connecting, bar. */
    val boostPeak: StateFlow<Double?> = _boostPeak.asStateFlow()

    private val _connects = MutableStateFlow(0)
    /** Counts up with every new connection (not when a dropped link comes back): the needle then sweeps once. */
    val connects: StateFlow<Int> = _connects.asStateFlow()
    /** The last [connects] the needle has swept for. Main thread only. */
    var sweptConnect = 0

    fun setAutoStopMinutes(min: Int) {
        prefs().edit().putInt(PREF_AUTO_STOP_MIN, min).apply()
        _autoStopMinutes.value = min
    }

    fun setAutoConnect(on: Boolean) {
        prefs().edit().putBoolean(PREF_AUTO_CONNECT, on).apply()
        _autoConnect.value = on
        if (on) autoFailures = 0
    }

    // ------------------------------------------------------------------ bluetooth / auto-connect

    fun hasBluetoothPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun btAdapter(): BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    fun refreshBluetoothState() {
        _bluetoothOn.value = runCatching { btAdapter()?.isEnabled == true }.getOrDefault(false)
    }

    /** The remembered adapter, if Bluetooth is on and it is still paired. */
    @SuppressLint("MissingPermission")
    fun lastDevice(): BluetoothDevice? {
        val address = lastDeviceAddress ?: return null
        if (!hasBluetoothPermission()) return null
        val adapter = btAdapter()?.takeIf { it.isEnabled } ?: return null
        return runCatching { adapter.bondedDevices.orEmpty().firstOrNull { it.address == address } }.getOrNull()
    }

    /** Connects to the remembered adapter. Returns false if there is none (caller shows the picker). */
    fun connectLast(): Boolean {
        val device = lastDevice() ?: return false
        connect(BluetoothClassicTransport(device))
        return true
    }

    /** Called from the activity's onStart/onStop: auto-connect only runs while the app is on screen. */
    fun setAppVisible(visible: Boolean) {
        appVisible = visible
        if (visible) DriveSync.requestSync() // Rides that could not be uploaded earlier.
        if (visible) {
            RideNotifier.cancel(app)
            // Re-arm the Bluetooth prompt only for a real return to the app, not for coming back
            // from our own system prompt (on some phones that briefly stops the activity).
            if (systemPromptOpen) systemPromptOpen = false else askedToEnableBluetooth = false
        }
        restartAutoConnect(visible)
    }

    private fun restartAutoConnect(run: Boolean) {
        autoJob?.cancel()
        autoJob = null
        _autoRetryAt.value = null
        if (!run) return
        autoFailures = 0
        refreshBluetoothState()
        autoJob = scope.launch { autoConnectLoop() }
    }

    /** Re-evaluates auto-connect after permissions were granted. */
    fun onPermissionsChanged() {
        refreshBluetoothState()
        // Restart auto-connect only. Going through setAppVisible() here re-armed the Bluetooth
        // prompt, so the app asked to turn on Bluetooth twice at every start.
        if (autoJob != null) restartAutoConnect(true)
    }

    private suspend fun autoConnectLoop() {
        while (currentCoroutineContext().isActive) {
            // Wait until we're idle and allowed to try.
            combine(_connection, _autoConnect, _userStopped, _bluetoothOn) { c, auto, stopped, bt ->
                auto && !stopped && bt && (c.state == ConnState.DISCONNECTED || c.state == ConnState.ERROR)
            }.first { it }
            if (lastDeviceAddress == null) return // Never connected before: the user picks once.

            val device = lastDevice() ?: return   // No permission or adapter unpaired.
            connect(BluetoothClassicTransport(device), userInitiated = false)
            val result = _connection.first { it.state != ConnState.CONNECTING }
            if (result.state == ConnState.CONNECTED) {
                autoFailures = 0
                _connection.first { it.state == ConnState.DISCONNECTED || it.state == ConnState.ERROR }
                delay(AUTO_BACKOFF_MS[0])
                continue
            }
            if (result.state != ConnState.ERROR) continue

            autoFailures++
            if (autoFailures >= AUTO_TRIES) {
                _connection.update { it.copy(message = it.message + " – tap Connect to try again") }
                return
            }
            val wait = AUTO_BACKOFF_MS[minOf(autoFailures - 1, AUTO_BACKOFF_MS.size - 1)]
            _autoRetryAt.value = System.currentTimeMillis() + wait
            try {
                delay(wait)
            } finally {
                _autoRetryAt.value = null
            }
        }
    }

    // ------------------------------------------------------------------ connection

    /**
     * Opens a session. [userInitiated] is false for automatic attempts; a manual connect also
     * re-arms auto-connect after the user had pressed Disconnect.
     */
    fun connect(transport: ObdTransport, userInitiated: Boolean = true) {
        if (_connection.value.state == ConnState.CONNECTING || _connection.value.state == ConnState.CONNECTED) return
        if (userInitiated) {
            _userStopped.value = false
            autoFailures = 0
        }
        _autoRetryAt.value = null
        sessionJob?.cancel()
        currentTransport = transport
        _warmup.value = WarmupStatus()
        dpfDetector.reset()
        _dpfRegen.value = DpfRegenStatus()
        _rpmLoad.value = RpmLoadGrid()
        _boostPeak.value = null
        lastRpmLoadMs = 0L
        _connection.value = ConnectionStatus(ConnState.CONNECTING, transport.name, "Opening connection…")
        DebugLog.event("Connect to ${transport.name} (${if (userInitiated) "user" else "auto"})")
        DebugLog.startSetup()
        startService()
        startLocation()

        sessionJob = scope.launch(Dispatchers.IO) {
            var everConnected = false
            var reconnects = 0
            while (true) {
                val e = Elm327(transport)
                try {
                    transport.connect()
                    e.start(this)
                    e.trafficListener = { cmd, resp ->
                        DebugLog.traffic(cmd, resp)
                        if (logPollingTraffic) appendTerminal("> $cmd", resp)
                    }
                    elm = e
                    e.initialize { msg -> _connection.update { it.copy(message = msg) } }
                    // Ask the car for every PID we know once; after a quick reconnect the
                    // previous result is still valid.
                    // The result is saved per car (VIN), so moving the adapter to another car rescans.
                    if (!everConnected) {
                        val car = carKey(transport.name, e)
                        if (loadCachedScan(car)) DebugLog.event("PID scan: using the saved result for this car")
                        else probeAll(e, car, everything = e.isCan)
                    }
                    _connection.value = ConnectionStatus(
                        state = ConnState.CONNECTED,
                        device = transport.name,
                        message = "Connected",
                        protocol = e.protocolName,
                        elmVersion = e.elmVersion,
                        fastMode = e.useResponseCount,
                        supportedPids = e.supportedPids,
                        engine = e.engineType,
                        vin = e.vin,
                        carId = runCatching {
                            db.carFor(e.vin, e.engineType, demo = transport is DemoTransport, signature = signatureOf(e)).also { id ->
                                if (CarIdentity.turboFromPids(e.supportedPids) == true) db.setCarTurbo(id, true)
                            }
                        }.onFailure { DebugLog.event("Car lookup failed: ${it.message}") }.getOrNull(),
                    )
                    refreshConnectedCar()
                    DebugLog.setupDone()
                    DebugLog.event(
                        "Connected: ${e.elmVersion} / ${e.protocolName} / fast mode ${e.useResponseCount} / " +
                            "${e.engineType.label} engine, VIN ${e.vin ?: "not reported"} / " +
                            "${_pidInfo.value.count { it.value.state == PidState.WORKING }} working PIDs"
                    )
                    if (!everConnected) _connects.update { it + 1 }
                    everConnected = true
                    reconnects = 0
                    pollLoop(e)
                } catch (ce: CancellationException) {
                    e.close()
                    throw ce
                } catch (ex: Exception) {
                    ensureActive() // Disconnect() closed the socket under us: it already set the state.
                    Log.w(TAG, "Session error", ex)
                    DebugLog.event("Session error: ${ex.javaClass.simpleName}: ${ex.message}")
                    elm = null
                    e.close()
                    if (ex is IgnitionOffException) {
                        // Engine switched off: end the ride where the car went quiet.
                        if (_recording.value != null) stopRecording(trimAfterMs = ex.lastAnswerMs)
                        endSession(ConnState.ERROR, ex.message ?: "Ignition off")
                        return@launch
                    }
                    // A dropped link (not "car stopped answering") gets a few quick retries so a
                    // short Bluetooth hiccup doesn't end the ride.
                    val linkLost = ex is ObdDisconnectedException || ex is IOException
                    if (everConnected && linkLost && reconnects < RECONNECT_TRIES && _bluetoothOn.value) {
                        reconnects++
                        DebugLog.event("Reconnect attempt $reconnects/$RECONNECT_TRIES")
                        DebugLog.startSetup()
                        _live.value = emptyMap()
                        _pollHz.value = 0.0
                        _connection.update {
                            it.copy(
                                state = ConnState.CONNECTING,
                                reconnecting = true,
                                message = "Connection lost – reconnecting ($reconnects/$RECONNECT_TRIES)…",
                            )
                        }
                        delay(2000)
                        continue
                    }
                    val msg = when {
                        ex is ObdDisconnectedException -> "Connection lost"
                        !_bluetoothOn.value -> "Bluetooth is off"
                        else -> ex.message ?: ex.javaClass.simpleName
                    }
                    endSession(ConnState.ERROR, msg)
                    return@launch
                }
            }
        }
    }

    fun disconnect() {
        DebugLog.event("User pressed Disconnect/Cancel")
        _userStopped.value = true
        sessionJob?.cancel()
        sessionJob = null
        currentTransport?.close() // Aborts a Bluetooth connect() that is still blocking.
        endSession(ConnState.DISCONNECTED, "Disconnected")
    }

    private fun endSession(state: ConnState, message: String) {
        DebugLog.setupDone()
        DebugLog.event("Session ended: $state – $message")
        if (_recording.value != null) stopRecording()
        elm?.close()
        elm = null
        currentTransport = null
        _live.value = emptyMap()
        _pollHz.value = 0.0
        _connection.update { it.copy(state = state, message = message, reconnecting = false) }
        stopLocation()
        // The service watches the connection state and stops itself.
    }

    private fun working(key: String) = _pidInfo.value[key]?.state == PidState.WORKING

    /**
     * Tries every PID in the catalog and records which ones give real values.
     * @param everything also ask for PIDs the car doesn't list as supported (some answer anyway);
     *   too slow to do on every new K-line car, but the Data tab's button does it
     */
    private suspend fun probeAll(e: Elm327, car: String, everything: Boolean = true) {
        _scanning.value = true
        try {
            val out = LinkedHashMap<String, PidInfo>()
            val fresh = HashMap<String, LiveValue>()
            Pids.ALL.forEachIndexed { i, pid ->
                _connection.update { it.copy(message = "Checking which data your car provides… ${i + 1}/${Pids.ALL.size}") }
                val inBitmap = e.supportedPids.isEmpty() || pid.code in e.supportedPids
                if (!inBitmap && !everything) {
                    out[pid.key] = PidInfo(PidState.NOT_SUPPORTED, "not in the car's list")
                    return@forEachIndexed
                }
                val (v, raw) = e.probePid(pid)
                out[pid.key] = when {
                    v != null -> PidInfo(PidState.WORKING, raw).also { fresh[pid.key] = LiveValue(v, System.currentTimeMillis()) }
                    inBitmap -> PidInfo(PidState.NO_DATA, raw)
                    else -> PidInfo(PidState.NOT_SUPPORTED, raw)
                }
            }
            _pidInfo.value = out
            _live.update { it + fresh }
            saveScan(car, out)
        } finally {
            _scanning.value = false
        }
    }

    /**
     * Identifies the car for the saved scan: the VIN if it gives one, else the adapter plus
     * diesel/petrol and the values the car offers (see [CarIdentity.signature]).
     */
    private fun carKey(adapter: String, e: Elm327): String = e.vin ?: "$adapter|${e.engineType.name}|${signatureOf(e)}"

    private fun signatureOf(e: Elm327): String? =
        CarIdentity.signature(e.isCan, e.supportedPids, demo = currentTransport is DemoTransport)

    // The scan result is remembered per car, so the next connect skips the ~20 s scan.
    private fun scanPrefKey(car: String) = "pid_scan_car_" + car

    private fun saveScan(car: String, info: Map<String, PidInfo>) {
        prefs().edit().putString(scanPrefKey(car), info.entries.joinToString(";") { "${it.key}=${it.value.state.name}" }).apply()
    }

    private fun loadCachedScan(car: String): Boolean {
        val raw = prefs().getString(scanPrefKey(car), null) ?: return false
        val cached = raw.split(';').mapNotNull { part ->
            val (k, v) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            val state = runCatching { PidState.valueOf(v) }.getOrNull() ?: return@mapNotNull null
            k to PidInfo(state, if (state == PidState.WORKING) "" else "(from last scan)")
        }.toMap()
        // PIDs added to the app since that scan were never checked: do a full scan instead.
        if (Pids.ALL.any { it.key !in cached }) return false
        _pidInfo.value = cached
        return true
    }

    private fun trackWarmup(coolant: Double) {
        val w = _warmup.value
        if (w.alreadyWarm || w.warmAfterS != null) return
        val now = System.currentTimeMillis()
        if (w.startMs == null) {
            val runS = _live.value[Pids.RUN_TIME.key]?.value
            _warmup.value = when {
                // Engine was already running for a while when we connected.
                coolant >= WARM_COOLANT_C && (runS == null || runS > 60) -> WarmupStatus(alreadyWarm = true)
                // Engine start = now minus run time, if the car reports it.
                else -> WarmupStatus(startMs = now - ((runS ?: 0.0) * 1000).toLong())
            }
            if (coolant < WARM_COOLANT_C) return
        }
        val start = _warmup.value.startMs ?: return
        if (coolant >= WARM_COOLANT_C) _warmup.value = _warmup.value.copy(warmAfterS = (now - start) / 1000)
    }

    /**
     * Checks whether the adapter can talk to the engine computer (DDE, address 0x12) with BMW's
     * extended CAN addressing, which the BMW-only data (injector corrections, DPF…) needs.
     * Every command and answer goes to the terminal log; the adapter is restored afterwards.
     */
    suspend fun bmwLinkTest(): String = withPollingPaused { e ->
        val setup = listOf("ATH1", "ATSH6F1", "ATCEA12", "ATCRA612", "ATFCSH6F1", "ATFCSD1230000", "ATFCSM1")
        val restore = listOf("ATFCSM0", "ATCRA", "ATCEA", "ATSH7DF", "ATH0")
        appendNote("# BMW link test (DDE 0x12, extended addressing)")
        val exchange = mutableListOf<String>()
        fun log(cmd: String, r: List<String>) {
            appendTerminal(cmd, r)
            exchange += "$cmd  →  ${r.joinToString(" | ").ifEmpty { "(empty)" }}"
        }
        var verdict: String
        try {
            val unsupported = setup.filter { cmd ->
                val r = try { e.send(cmd, 1500) } catch (ex: ObdDisconnectedException) { throw ex } catch (ex: ObdException) { listOf("<timeout>") }
                log("> $cmd", r)
                r.any { it.trim() == "?" }
            }
            val ping = try { e.send("3E00", 2000) } catch (ex: ObdDisconnectedException) { throw ex } catch (ex: ObdException) { listOf("<timeout>") }
            log("> 3E00", ping)
            val vin = try { e.send("22F190", 3000) } catch (ex: ObdDisconnectedException) { throw ex } catch (ex: ObdException) { listOf("<timeout>") }
            log("> 22F190", vin)
            val pingOk = ping.joinToString(" ").replace(" ", "").contains("7E00")
            val vinOk = vin.joinToString(" ").replace(" ", "").contains("62F190")
            verdict = when {
                "ATCEA12" in unsupported -> "Adapter does not support extended addressing (ATCEA). BMW engine data is not possible with this adapter."
                pingOk || vinOk -> "Engine computer answered the BMW way" + (if (vinOk) " (VIN read OK)" else "") +
                    ". Injector corrections and other BMW data should be possible."
                else -> "No BMW-style answer from the engine computer. Save a diagnostic report (top of this tab) and send it."
            }
        } finally {
            for (cmd in restore) {
                val r = runCatching { e.send(cmd, 1500) }.getOrElse { listOf("<error>") }
                log("> $cmd", r)
            }
        }
        appendNote("# $verdict")
        DebugLog.bmwTest = (listOf("Verdict: $verdict", "") + exchange).joinToString("\n")
        DebugLog.event("BMW link test: $verdict")
        verdict
    }

    /**
     * Asks the main BMW modules (engine, gearbox, cluster, …) to identify themselves. Read-only:
     * see [BmwModuleScanner]. Every exchange goes to the terminal log and the diagnostic report.
     */
    suspend fun bmwModuleScan(progress: (String) -> Unit): List<BmwModuleResult> = withPollingPaused { e ->
        appendNote("# BMW module scan (read-only: 3E 00 and 22 xx xx only)")
        val exchange = mutableListOf<String>()
        val scanner = BmwModuleScanner(e) { cmd, r ->
            appendTerminal(cmd, r)
            exchange += "$cmd  →  ${r.joinToString(" | ").ifEmpty { "(empty)" }}"
        }
        try {
            val results = scanner.scan(progress)
            val summary = BmwUds.summary(results)
            appendNote("# " + summary.lineSequence().first())
            DebugLog.bmwModules = (listOf(summary, "") + exchange).joinToString("\n")
            DebugLog.event("BMW module scan: ${results.count { it.answered }}/${results.size} modules answered")
            results
        } catch (ex: BmwModuleScanner.NotSupportedException) {
            DebugLog.bmwModules = (listOf("Not possible: ${ex.message}", "") + exchange).joinToString("\n")
            throw ex
        }
    }

    /** Re-runs the PID probe (Data tab button). */
    suspend fun rescanPids() {
        if (_connection.value.state != ConnState.CONNECTED) return
        withPollingPaused { e ->
            val keep = _connection.value
            try {
                probeAll(e, carKey(keep.device, e))
            } finally {
                _connection.update { it.copy(message = keep.message) }
            }
        }
    }

    private suspend fun pollLoop(e: Elm327) {
        var cycle = 0L
        var reprobe = 0
        val failures = HashMap<String, Int>()
        val slowPoller = if (e.isCan) null else SlowPoller()
        lastEcuAnswerMs = System.currentTimeMillis()
        fun checkIgnition() {
            val quiet = System.currentTimeMillis() - lastEcuAnswerMs
            if (quiet >= if (e.isCan) IGNITION_OFF_MS else IGNITION_OFF_SLOW_MS) throw IgnitionOffException(lastEcuAnswerMs)
        }
        shiftDetector.reset()
        var hzWindowStart = SystemClock.elapsedRealtime()
        var hzCycles = 0

        while (currentCoroutineContext().isActive) {
            if (pausePolling.get() > 0) {
                // A diagnostic read is using the link: its time doesn't count as silence.
                lastEcuAnswerMs = System.currentTimeMillis()
                delay(50)
                continue
            }
            val updates = HashMap<String, LiveValue>()
            // Values that share a PID (e.g. rail target/actual in 016D) use one request per cycle.
            val answers = HashMap<String, List<String>?>()
            fun failing(pid: Pid) = (failures[pid.key] ?: 0) >= 5
            val inUse = Pids.ALL.filter { working(it.key) }
            // PIDs that keep failing are only retried occasionally.
            val due = slowPoller?.next(cycle, inUse, ::failing)
                ?: inUse.filter { cycle % it.rate.every == 0L && (!failing(it) || cycle % 50 == 0L) }
            for (pid in due) {
                if (pausePolling.get() > 0) break
                val lines = if (pid.request in answers) answers[pid.request] else e.readRaw(pid.request).also { answers[pid.request] = it }
                val v = lines?.let { ObdParser.decodePid(it, pid) }
                if (v != null) {
                    failures[pid.key] = 0
                    updates[pid.key] = LiveValue(v, System.currentTimeMillis())
                    lastEcuAnswerMs = System.currentTimeMillis()
                } else {
                    checkIgnition()
                    val n = (failures[pid.key] ?: 0) + 1
                    failures[pid.key] = n
                    if (n >= 20) {
                        failures.remove(pid.key)
                        _pidInfo.update { it + (pid.key to PidInfo(PidState.NO_DATA, "stopped answering")) }
                    }
                }
            }
            // Now and then ask again for one PID that gave no data: some (DPF, EGT, oil) only
            // appear once the engine is warm.
            if (cycle % 25 == 24L && pausePolling.get() == 0) {
                val candidates = Pids.ALL.filter { _pidInfo.value[it.key]?.state == PidState.NO_DATA }
                if (candidates.isNotEmpty()) {
                    val pid = candidates[reprobe++ % candidates.size]
                    val v = e.readPid(pid)
                    if (v != null) {
                        lastEcuAnswerMs = System.currentTimeMillis()
                        _pidInfo.update { it + (pid.key to PidInfo(PidState.WORKING)) }
                        updates[pid.key] = LiveValue(v, System.currentTimeMillis())
                    }
                }
            }
            if (cycle % 10 == 0L) {
                e.readVoltage()?.let { updates[DerivedKeys.VOLTAGE] = LiveValue(it, System.currentTimeMillis()) }
            }

            updates[Pids.COOLANT.key]?.let { trackWarmup(it.value) }

            // Voltage comes from the adapter itself, not the car, so it doesn't count as an answer.
            if (updates.keys.all { it == DerivedKeys.VOLTAGE }) checkIgnition()
            if (updates.isNotEmpty()) {
                _live.update { old ->
                    val merged = old + updates
                    // Pressures above atmosphere (the car reports MAP and commanded boost absolute, in bar).
                    val baro = merged[Pids.BARO.key]?.value ?: 1.013
                    val derived = HashMap<String, LiveValue>()
                    merged[Pids.MAP.key]?.takeIf { Pids.MAP.key in updates }?.let {
                        derived[DerivedKeys.BOOST] = LiveValue(it.value - baro, it.timeMs)
                        _boostPeak.update { p -> maxOf(p ?: (it.value - baro), it.value - baro) }
                    }
                    merged[Pids.BOOST_CMD.key]?.takeIf { Pids.BOOST_CMD.key in updates && !it.value.isNaN() }?.let {
                        derived[DerivedKeys.BOOST_TARGET] = LiveValue(it.value - baro, it.timeMs)
                    }
                    derived += fuelValues(merged, updates)
                    merged + derived
                }
                trackGear(updates)
                trackRpmLoad(updates)
                // A petrol catalyst runs at 400–800 °C all the time: no DPF there, no warning.
                if (_connection.value.engine != EngineType.PETROL &&
                    (Pids.CAT_TEMP.key in updates || Pids.DPF_TEMP.key in updates)
                ) trackDpfRegen()
            }

            cycle++
            hzCycles++
            val now = SystemClock.elapsedRealtime()
            if (now - hzWindowStart >= 2000) {
                _pollHz.value = hzCycles * 1000.0 / (now - hzWindowStart)
                hzWindowStart = now
                hzCycles = 0
            }
        }
    }

    /**
     * Air-fuel ratio and fuel use, worked out from this cycle's readings:
     * - AFR from the measured lambda (petrol wide-band O2 sensor).
     * - Petrol fuel flow (L/h) from air flow and lambda, when the car doesn't report a fuel rate.
     * - L/100 km from whichever fuel flow exists (BMW: none, so nothing).
     */
    private fun fuelValues(merged: Map<String, LiveValue>, updates: Map<String, LiveValue>): Map<String, LiveValue> {
        val out = HashMap<String, LiveValue>()
        val now = System.currentTimeMillis()
        fun fresh(key: String) = merged[key]?.takeIf { now - it.timeMs <= Pids.maxAgeMs(key, slowLink = !isCan) }?.value
        val lambda = fresh(Pids.LAMBDA.key) ?: fresh(Pids.LAMBDA_V.key)
        if (lambda != null && (Pids.LAMBDA.key in updates || Pids.LAMBDA_V.key in updates)) {
            out[DerivedKeys.AFR] = LiveValue(lambda * FuelCalc.STOICH_AFR, now)
        }
        // Fuel flow is computed when the air flow was read this cycle.
        if (Pids.MAF.key !in updates) return out
        var litresPerHour = fresh(Pids.FUEL_RATE.key)
        if (litresPerHour == null && _connection.value.engine == EngineType.PETROL) {
            litresPerHour = FuelCalc.litresPerHour(
                mafGs = fresh(Pids.MAF.key),
                lambdaMeasured = lambda,
                lambdaCommanded = fresh(Pids.LAMBDA_CMD.key),
                fuelSys = fresh(Pids.FUEL_SYS.key)?.toInt(),
                pedalPct = fresh(Pids.PEDAL.key),
                rpm = fresh(Pids.RPM.key),
            )?.also { out[DerivedKeys.FUEL_CALC] = LiveValue(it, now) }
        }
        litresPerHour?.let { lh ->
            FuelCalc.litresPer100Km(lh, fresh(Pids.SPEED.key))?.let { out[DerivedKeys.FUEL_L100] = LiveValue(it, now) }
        }
        return out
    }

    /** Pauses the live polling loop while [block] runs, so diagnostics get the adapter quickly. */
    private suspend fun <T> withPollingPaused(block: suspend (Elm327) -> T): T {
        val e = elm ?: throw ObdException("Not connected")
        pausePolling.incrementAndGet()
        try {
            return withContext(Dispatchers.IO) { block(e) }
        } finally {
            pausePolling.decrementAndGet()
        }
    }

    suspend fun <T> runDiagnostics(block: suspend (Diagnostics) -> T): T =
        withPollingPaused { e -> block(Diagnostics(e)) }

    val isCan: Boolean get() = elm?.isCan ?: true

    /** Sends a raw command from the terminal and logs it. */
    suspend fun rawCommand(cmd: String) {
        val c = cmd.trim().uppercase()
        if (c.isEmpty()) return
        try {
            val resp = withPollingPaused { it.send(c, 5000) }
            appendTerminal("> $c", resp)
        } catch (ex: Exception) {
            appendTerminal("> $c", listOf("ERROR: ${ex.message}"))
        }
    }

    fun clearTerminal() {
        _terminal.value = emptyList()
    }

    private fun appendNote(text: String) {
        _terminal.update { (it + text).takeLast(300) }
    }

    private fun appendTerminal(cmd: String, resp: List<String>) {
        _terminal.update { (it + cmd + resp.ifEmpty { listOf("(empty)") }).takeLast(300) }
    }

    // ------------------------------------------------------------------ recording

    /** km/h per 1000 rpm for the Live screen and recording, and gear-change detection. */
    private fun trackGear(updates: Map<String, LiveValue>) {
        val rpm = updates[Pids.RPM.key] ?: return
        val speed = updates[Pids.SPEED.key] ?: return // Both from this cycle, or they don't belong together.
        if (speed.value >= GearShiftDetector.MIN_SPEED_KMH && rpm.value > 0) {
            _live.update { it + (DerivedKeys.KMH_PER_1000 to LiveValue(speed.value * 1000 / rpm.value, speed.timeMs)) }
        }
        val shift = shiftDetector.onReading(speed.timeMs, rpm.value, speed.value) ?: return
        _lastShift.value = shift
        if (_recording.value != null) pendingShifts += shift
        if (logPollingTraffic) {
            appendNote("# Gear shift %s: %.1f → %.1f km/h per 1000 rpm".format(if (shift.direction > 0) "up" else "down", 1000 / shift.fromRatio, 1000 / shift.toRatio))
        }
    }

    /** Adds the time since the last reading to the current RPM × load cell. */
    private fun trackRpmLoad(updates: Map<String, LiveValue>) {
        val rpm = updates[Pids.RPM.key] ?: return
        val load = updates[Pids.LOAD.key] ?: return
        val prev = lastRpmLoadMs
        lastRpmLoadMs = rpm.timeMs
        if (prev == 0L) return
        val dt = ((rpm.timeMs - prev) / 1000.0).coerceIn(0.0, 2.0) // A pause in polling doesn't count.
        _rpmLoad.update { it.plus(rpm.value, load.value, dt) }
    }

    private fun trackDpfRegen() {
        val live = _live.value
        val now = System.currentTimeMillis()
        fun fresh(key: String) = live[key]?.takeIf { now - it.timeMs <= Pids.maxAgeMs(key, slowLink = !isCan) }?.value
        val before = _dpfRegen.value.active
        val status = dpfDetector.onReading(now, fresh(Pids.CAT_TEMP.key), fresh(Pids.DPF_TEMP.key))
        _dpfRegen.value = status
        if (status.active != before) {
            DebugLog.event(
                if (status.active) "DPF regeneration detected (%.0f °C)".format(status.tempC ?: 0.0)
                else "DPF regeneration finished after ${((status.lastEndMs ?: now) - (status.lastStartMs ?: now)) / 1000} s"
            )
        }
    }

    /** Current speed: from the car if fresh, otherwise from GPS. Null when unknown. */
    private fun currentSpeedKmh(): Double? {
        val now = System.currentTimeMillis()
        _live.value[Pids.SPEED.key]?.takeIf { now - it.timeMs <= 3_000 }?.let { return it.value }
        val loc = lastLocation?.takeIf {
            it.hasSpeed() && SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 5_000_000_000L
        } ?: return null
        return loc.speed * 3.6
    }

    /**
     * Runs once a second on the main thread: rides start and stop by themselves (there is no
     * manual START/STOP). A ride starts when the car moves and ends after it has stood still
     * for [autoStopMinutes] or when the connection ends.
     */
    private fun autoRecordTick() {
        val c = _connection.value
        if (c.state != ConnState.CONNECTED) {
            movingSinceMs = null
            return // While reconnecting a running ride just continues.
        }
        val speed = currentSpeedKmh() ?: run { movingSinceMs = null; return }
        val now = System.currentTimeMillis()
        val rec = _recording.value

        if (speed >= STANDING_KMH) lastMovingMs = now
        if (rec == null) {
            if (recordJob != null) return
            if (speed < AUTO_START_KMH) {
                movingSinceMs = null
                return
            }
            val since = movingSinceMs ?: now.also { movingSinceMs = it }
            if (now - since >= AUTO_START_HOLD_MS) {
                DebugLog.event("Auto-record: car is moving (%.0f km/h)".format(speed))
                startRecording()
            }
            return
        }
        // Recording: stop once the car has stood still long enough.
        if (speed >= STANDING_KMH) return
        val standingMs = now - lastMovingMs
        if (standingMs >= _autoStopMinutes.value * 60_000L) {
            DebugLog.event("Auto-record: standing for ${standingMs / 1000} s, stopping")
            stopRecording(trimAfterMs = lastMovingMs + KEEP_AFTER_STOP_MS)
        }
    }

    private fun startRecording() {
        if (_recording.value != null || recordJob != null) return
        val start = System.currentTimeMillis()
        lastMovingMs = start
        trimRideAfterMs = null
        pendingShifts.clear()
        _finishedRide.value = null
        recordJob = scope.launch(Dispatchers.IO) {
            val rideId = db.startRide(start, _connection.value.device, _connection.value.carId)
            _recording.value = RecordingStatus(rideId, start, 0, 0.0)
            _ridesVersion.update { it + 1 }
            DebugLog.event("Recording started: ride $rideId")

            val buffer = ArrayList<Sample>()
            var count = 0
            var distanceKm = 0.0
            var maxSpeed: Double? = null
            var maxRpm: Double? = null
            var lastT = start
            var tick = 0L
            var shifts = 0
            fun writeShifts() {
                if (pendingShifts.isEmpty()) return
                // Samples of the shift may still be in the buffer: write them first.
                db.insertSamples(rideId, buffer)
                buffer.clear()
                while (true) {
                    val sh = pendingShifts.poll() ?: break
                    db.markGearShift(rideId, sh.startMs, sh.endMs, sh.direction, RECORD_INTERVAL_MS / 2)
                    shifts++
                }
            }
            try {
                while (isActive) {
                    tick++
                    val next = start + tick * RECORD_INTERVAL_MS
                    delay((next - System.currentTimeMillis()).coerceAtLeast(0))
                    val now = System.currentTimeMillis()

                    val values = _live.value
                        .filter { (key, v) -> now - v.timeMs <= Pids.maxAgeMs(key, slowLink = !isCan) }
                        .mapValues { it.value.value }
                        .toMutableMap()
                    // 0 = no gear change; real shifts are written over it once confirmed.
                    if (Pids.SPEED.key in values) values[DerivedKeys.GEAR_SHIFT] = 0.0
                    val loc = lastLocation?.takeIf {
                        SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 5_000_000_000L
                    }
                    val sample = Sample(
                        tMs = now,
                        lat = loc?.latitude,
                        lon = loc?.longitude,
                        alt = loc?.takeIf { it.hasAltitude() }?.altitude,
                        gpsSpeedKmh = loc?.takeIf { it.hasSpeed() }?.speed?.times(3.6),
                        gpsAccuracy = loc?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble(),
                        values = values,
                    )
                    values[Pids.SPEED.key]?.let { v ->
                        distanceKm += v * (now - lastT) / 3_600_000.0
                        maxSpeed = maxOf(maxSpeed ?: v, v)
                    }
                    values[Pids.RPM.key]?.let { v -> maxRpm = maxOf(maxRpm ?: v, v) }
                    lastT = now

                    buffer += sample
                    count++
                    writeShifts()
                    if (buffer.size >= 20) {
                        db.insertSamples(rideId, buffer)
                        buffer.clear()
                    }
                    _recording.value = RecordingStatus(rideId, start, count, distanceKm, shifts)
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) {
                    db.insertSamples(rideId, buffer)
                    buffer.clear()
                    writeShifts()
                    var endMs = System.currentTimeMillis()
                    trimRideAfterMs?.let { cut ->
                        db.trimRide(rideId, cut)
                        count = db.sampleCount(rideId)
                        endMs = minOf(endMs, cut)
                    }
                    db.finishRide(rideId, endMs, count, distanceKm, maxSpeed, maxRpm)
                    _recording.value = null
                    recordJob = null
                    _ridesVersion.update { it + 1 }
                    if (count > 0) DriveSync.requestSync()
                    if (count > 0) runCatching { ClimbLog.detect(db, rideId) }
                        .onFailure { DebugLog.event("Climb detection failed: ${it.message}") }
                    if (count > 0) runCatching { ClimbLog.updateEfficiency(db, rideId) }
                        .onFailure { DebugLog.event("Efficiency map update failed: ${it.message}") }
                    if (count > 0) runCatching { CarLog.updateTurbo(db, rideId) }
                        .onFailure { DebugLog.event("Turbo check failed: ${it.message}") }
                    if (count > 0) {
                        val review = runCatching { RideReview.from(db.samples(rideId)) }.getOrNull()
                        val badges = badgesOf(rideId)
                        val done = FinishedRide(rideId, endMs - start, distanceKm, count, shifts, review, badges)
                        _finishedRide.value = done
                        if (!appVisible) RideNotifier.rideSaved(app, done)
                    }
                }
            }
        }
    }

    /**
     * Ends the ride. [trimAfterMs] drops samples after that time (automatic stop: the minutes of
     * standing still that triggered it).
     */
    private fun stopRecording(trimAfterMs: Long? = null) {
        // Already stopping (e.g. engine off, then the session ends): keep the first stop's trim.
        if (recordJob?.isCancelled == true) return
        _recording.value?.let { DebugLog.event("Recording stopped: ride ${it.rideId}, ${it.samples} samples, %.1f km".format(it.distanceKm)) }
        movingSinceMs = null
        trimRideAfterMs = trimAfterMs
        recordJob?.cancel()
    }

    /** Updates the badges and returns those earned with [rideId]. */
    private fun badgesOf(rideId: Long): List<Badge> = runCatching {
        BadgeLog.update(db, _recording.value?.rideId).earned.values.filter { it.rideId == rideId }.map { it.badge }
    }.onFailure { DebugLog.event("Badges failed: ${it.message}") }.getOrDefault(emptyList())

    /** The "ride saved" prompt was answered. */
    fun clearFinishedRide() {
        _finishedRide.value = null
    }

    /** Opened from the "ride saved" notification: offer saving that ride again. */
    fun offerSavingRide(rideId: Long) {
        scope.launch(Dispatchers.IO) {
            val r = db.ride(rideId) ?: return@launch
            val samples = db.samples(rideId)
            val review = RideReview.from(samples)
            _finishedRide.value = FinishedRide(r.id, r.durationMs, r.distanceKm, r.sampleCount, review?.gearShifts ?: 0, review, badgesOf(rideId))
        }
    }

    fun notifyRidesChanged() {
        _ridesVersion.update { it + 1 }
    }

    // ------------------------------------------------------------------ GPS

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        startBarometer()
        if (locationListener != null) return
        if (!hasLocationPermission()) {
            DebugLog.event("GPS: no location permission")
            return
        }
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            DebugLog.event("GPS: location is switched off on the phone")
            _gps.value = GpsStatus(enabled = false)
            return
        }
        val listener = LocationListener { loc ->
            lastLocation = loc
            _gps.value = GpsStatus(
                enabled = true,
                hasFix = true,
                accuracyM = if (loc.hasAccuracy()) loc.accuracy else null,
                lat = loc.latitude,
                lon = loc.longitude,
            )
        }
        locationListener = listener
        _gps.value = GpsStatus(enabled = true, hasFix = false)
        // Location callbacks need a Looper; the main one is fine for 2 updates per second.
        scope.launch(Dispatchers.Main) {
            runCatching {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, RECORD_INTERVAL_MS, 0f, listener, Looper.getMainLooper())
            }.onFailure { Log.w(TAG, "GPS start failed", it) }
        }
    }

    // ------------------------------------------------------------------ phone barometer

    private var baroListener: SensorEventListener? = null

    /**
     * Phone barometer → altitude, while connected. Much more precise than GPS altitude for
     * height changes, which climb detection needs. Smoothed a little (the raw sensor is noisy)
     * and published about twice a second as [DerivedKeys.PHONE_ALT].
     */
    private fun startBarometer() {
        if (baroListener != null) return
        val sm = app.getSystemService(SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PRESSURE) ?: run {
            DebugLog.event("Barometer: this phone has none (climbs use GPS altitude)")
            return
        }
        var smoothHpa = Double.NaN
        var lastPublishMs = 0L
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val hpa = event.values.firstOrNull()?.toDouble() ?: return
                if (hpa !in 300.0..1100.0) return
                smoothHpa = if (smoothHpa.isNaN()) hpa else smoothHpa + 0.2 * (hpa - smoothHpa)
                val now = System.currentTimeMillis()
                if (now - lastPublishMs < RECORD_INTERVAL_MS) return
                lastPublishMs = now
                val alt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, smoothHpa.toFloat()).toDouble()
                _live.update { it + (DerivedKeys.PHONE_ALT to LiveValue(alt, now)) }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        baroListener = listener
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    private fun stopBarometer() {
        val l = baroListener ?: return
        baroListener = null
        app.getSystemService(SensorManager::class.java)?.unregisterListener(l)
    }

    private fun stopLocation() {
        stopBarometer()
        val l = locationListener ?: return
        locationListener = null
        lastLocation = null
        scope.launch(Dispatchers.Main) {
            runCatching { app.getSystemService(LocationManager::class.java)?.removeUpdates(l) }
        }
        _gps.value = GpsStatus()
    }

    // ------------------------------------------------------------------ service

    private fun startService() {
        if (!hasBluetoothPermission() && !hasLocationPermission()) return // Foreground service type would be refused.
        runCatching {
            ContextCompat.startForegroundService(app, Intent(app, ObdService::class.java))
        }.onFailure { Log.w(TAG, "Could not start foreground service", it) }
    }
}

/** The car stopped answering: ignition off. [lastAnswerMs] = its last answer, where the ride ends. */
private class IgnitionOffException(val lastAnswerMs: Long) :
    ObdException("Engine off – the car stopped answering")
