package crazydude.com.telemetry.service

import android.Manifest
import android.annotation.TargetApi
import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.*
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import crazydude.com.telemetry.BuildConfig
import crazydude.com.telemetry.R
import crazydude.com.telemetry.api.Fr24Client
import crazydude.com.telemetry.api.HttpsTrafficAccount
import crazydude.com.telemetry.ingestion.Fr24Source
import crazydude.com.telemetry.ingestion.HttpsTrafficSource
import crazydude.com.telemetry.ingestion.PilotLocationSource
import crazydude.com.telemetry.ingestion.ReplaySession
import crazydude.com.telemetry.ingestion.SampleAssembler
import crazydude.com.telemetry.ingestion.TrafficPoller
import crazydude.com.telemetry.ingestion.ZoneSource
import crazydude.com.telemetry.ingestion.ZoneStore
import crazydude.com.telemetry.logger.RcFrameThrottle
import crazydude.com.telemetry.manager.AtzList
import crazydude.com.telemetry.manager.FlightPlanManager
import crazydude.com.telemetry.manager.HttpsTrafficStore
import crazydude.com.telemetry.manager.PreferenceManager
import crazydude.com.telemetry.manager.TerrainMonitor
import crazydude.com.telemetry.operation.Command
import crazydude.com.telemetry.operation.Flight
import crazydude.com.telemetry.operation.FlightOperation
import crazydude.com.telemetry.operation.LinkStatus
import crazydude.com.telemetry.operation.Sample
import crazydude.com.telemetry.operation.TrafficSource
import crazydude.com.telemetry.operation.monitors.AircraftMonitor
import crazydude.com.telemetry.operation.monitors.LinkMonitor
import crazydude.com.telemetry.operation.monitors.TrafficFreshnessMonitor
import crazydude.com.telemetry.operation.monitors.VectoringMonitor
import crazydude.com.telemetry.operation.monitors.ZoneMonitor
import crazydude.com.telemetry.operation.processors.FreshnessProcessor
import crazydude.com.telemetry.operation.processors.TerrainProcessor
import crazydude.com.telemetry.operation.processors.TrackProcessor
import crazydude.com.telemetry.operation.processors.TrafficProcessor
import crazydude.com.telemetry.output.Alerts
import crazydude.com.telemetry.output.CsvRecorder
import crazydude.com.telemetry.protocol.decoder.DataDecoder
import crazydude.com.telemetry.protocol.pollers.BluetoothDataPoller
import crazydude.com.telemetry.protocol.pollers.BluetoothLeDataPoller
import crazydude.com.telemetry.protocol.pollers.DataPoller
import crazydude.com.telemetry.protocol.pollers.FileDataPoller
import crazydude.com.telemetry.protocol.pollers.UsbDataPoller
import crazydude.com.telemetry.protocol.sniffer.SerialLink
import crazydude.com.telemetry.ui.MapsActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Hosts everything but the screens, from app start until stopped from its notification:
 * Ingestion (the link, replay, the traffic sources, the phone's position), the [FlightOperation], and
 * the outputs that work without a screen (alerts, CSV recording). Runs in the foreground, so it
 * goes on with the app closed: traffic warnings keep coming.
 */
class DataService : Service() {

    private enum class LinkKind { NONE, BT, BLE, USB, FILE }

    private lateinit var preferenceManager: PreferenceManager
    lateinit var terrainMonitor: TerrainMonitor
        private set
    lateinit var operation: FlightOperation
        private set
    private lateinit var alerts: Alerts
    private lateinit var fr24: TrafficPoller
    private lateinit var httpsTraffic: TrafficPoller
    private lateinit var httpsTrafficStore: HttpsTrafficStore
    /** The account [httpsTraffic] was started with. */
    private var httpsTrafficAccount: HttpsTrafficAccount? = null
    private lateinit var pilot: PilotLocationSource
    private lateinit var zones: ZoneSource
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val uiExecutor = Executor { mainHandler.post(it) }
    private val alertsExecutor = Executors.newSingleThreadExecutor()
    private val dataBinder = DataBinder()

    @Volatile
    private var dataPoller: DataPoller? = null
    private var linkKind = LinkKind.NONE
    private var lastDevice: BluetoothDevice? = null
    /** The USB device of the live flight, to find it again after the link was lost. */
    private var usbDevice: UsbDeviceId? = null
    /** How long a live flight whose link is lost is kept; debug builds can shorten it. */
    private var lostFlightLimitMs = LinkMonitor.LOST_FLIGHT_LIMIT_MS
    /** The connection of [dataPoller]: only its link callbacks count. */
    @Volatile
    private var current: Connection? = null
    /** The live flight's .tlm, continued when its link is found again. */
    private var liveLog: File? = null
    @Volatile
    private var connectedOnce = false
    /** A screen shows the terrain readouts. */
    private var terrainOnScreen = false
    /** A live flight is open (between [startLiveFlight] and [endLiveFlight]). */
    private var liveFlight = false
    private var csv: CsvRecorder? = null

    /** The replay being played, null when none. */
    var replay: ReplaySession? = null
        private set

    private var notification: Notification? = null
    private var debugReceiver: BroadcastReceiver? = null
    private var debugFile: File? = null
    private var debugPosition = 0L
    private var debugDurationMs = 0L

    private val assembler = SampleAssembler({ operation.submit(it) }, object : SampleAssembler.LinkListener {
        override fun onConnected() {
            connectedOnce = true
            operation.submit(Sample.Link(LinkStatus.CONNECTED))
        }

        override fun onDisconnected() {
            current = null
            dataPoller = null
            // the flight goes on: only the user ends it (or a link lost for too long)
            operation.submit(Sample.Link(LinkStatus.LOST))
        }

        override fun onConnectionFailed() {
            current = null
            dataPoller = null
            operation.submit(Sample.Link(LinkStatus.FAILED))
            // a first connection that never came up is no flight; a failed reconnection is
            if (!connectedOnce) endLiveFlight()
        }

        override fun onProtocolDetected(name: String) = operation.submit(Sample.Protocol(name))
    }, restarts = false)

    /**
     * What one connection reports. Its telemetry goes to the assembler; its link callbacks count
     * only while it is the [current] connection: one closed or replaced may still report.
     */
    private inner class Connection : DataDecoder.Listener by assembler {
        override fun onConnected() {
            if (current === this) assembler.onConnected()
        }

        override fun onDisconnected() {
            if (current === this) assembler.onDisconnected()
        }

        override fun onConnectionFailed() {
            if (current === this) assembler.onConnectionFailed()
        }
    }

    /** A new connection: from now on what it reports counts, what the previous one reports not. */
    private fun newConnection(): Connection = Connection().also { current = it }

    /** Closes the connection, if any, without hearing from it again. */
    private fun closeConnection() {
        val poller = dataPoller
        current = null
        dataPoller = null
        poller?.disconnect()
    }

    private val terrainListener = object : TerrainMonitor.Listener {
        override fun onTerrainState(state: TerrainMonitor.State) = operation.submit(Sample.Terrain(state))
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            operation.submit(Sample.Heartbeat(System.currentTimeMillis()))
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "fr24_enabled") applyFr24Setting()
        if (key == "https_traffic_enabled") applyHttpsTrafficSetting()
        if (key == "utm_zones_enabled") applyZonesSetting()
        if (key == "utm_zones_enabled" || key == "utm_atz_enabled" || key == "utm_atz_distance_km") applyAtzSetting()
        if (key != null && key.startsWith("vectoring_")) applyVectoringSetting()
    }

    private val httpsTrafficListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // new tokens after a refused login: the connection test in the settings got through
        if (key == HttpsTrafficStore.KEY_ACCOUNT) applyHttpsTrafficSetting()
        if (key == HttpsTrafficStore.KEY_TOKENS && httpsTraffic.rejected && httpsTrafficStore.hasTokens()) {
            stopHttpsTraffic()
            applyHttpsTrafficSetting()
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferenceManager = PreferenceManager(this)
        terrainMonitor = TerrainMonitor(applicationContext, preferenceManager)
        operation = FlightOperation(
            listOf(
                TrackProcessor(), FreshnessProcessor(), TerrainProcessor(terrainMonitor, uiExecutor),
                TrafficProcessor { TrafficProcessor.staleAfterMs(preferenceManager.getFr24PollIntervalSec()) }
            ),
            listOf(
                LinkMonitor({ lostFlightLimitMs }) { canReconnect() },
                AircraftMonitor(
                    { preferenceManager.getFr24WarningDistanceM() },
                    { preferenceManager.getFr24WarningAltCeilingM() },
                    { trafficIntervalMs() }
                ),
                TrafficFreshnessMonitor(),
                ZoneMonitor(),
                VectoringMonitor()
            )
        )
        alerts = Alerts(this, preferenceManager)
        operation.subscribeEvents(alertsExecutor) { alerts.onEvent(it) }
        operation.subscribeCommands(uiExecutor) { onCommand(it) }

        pilot = PilotLocationSource(this) { operation.submit(it) }
        pilot.start()
        fr24 = trafficPoller(TrafficSource.FR24)
        httpsTraffic = trafficPoller(TrafficSource.HTTPS)
        httpsTrafficStore = HttpsTrafficStore(this)
        applyFr24Setting()
        applyHttpsTrafficSetting()
        httpsTrafficStore.registerListener(httpsTrafficListener)
        zones = ZoneSource(ZoneStore(File(filesDir, "utm")), { operation.submit(it) })
        applyZonesSetting()
        applyAtzSetting()
        listenForNetwork()
        preferenceManager.registerListener(settingsListener)
        reloadFlightPlans()
        applyVectoringSetting()

        startInForeground()
        mainHandler.post(heartbeat)

        if (BuildConfig.DEBUG) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    onDebugCommand(intent)
                }
            }
            registerReceiver(receiver, IntentFilter(DEBUG_ACTION))
            debugReceiver = receiver
        }
    }

    private fun startInForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel("bt_channel", "Telemetry", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, DataService::class.java).setAction(ACTION_STOP), 0)
        notification = NotificationCompat.Builder(this, "bt_channel")
            .setContentTitle("Telemetry is running")
            .setContentText("Traffic warnings continue with the app closed")
            .setContentIntent(PendingIntent.getActivity(this, -1, Intent(this, MapsActivity::class.java), 0))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .addAction(0, "Stop", stop)
            .build()
        startForeground(1, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopEverything()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /** The notification's Stop: no link, no replay, no traffic; the service ends once no screen is bound. */
    private fun stopEverything() {
        disconnect()
        closeReplay()
        fr24.stop()
        stopHttpsTraffic()
        pilot.stop()
        stopForeground(true)
        stopSelf()
        sendBroadcast(Intent(ACTION_STOPPED).setPackage(packageName))
    }

    private fun applyFr24Setting() {
        if (!preferenceManager.isFr24Enabled()) return fr24.stop()
        if (fr24.running) return
        val client = Fr24Client()
        fr24.start { pilot ->
            Fr24Source.fetch(client, pilot, trafficRadiusM(), preferenceManager.getFr24DisplayAltCeilingM())
        }
    }

    /** Runs only with a complete account; a changed account starts it over. A refused one is not tried again. */
    private fun applyHttpsTrafficSetting() {
        if (!preferenceManager.isHttpsTrafficEnabled()) return stopHttpsTraffic()
        val account = httpsTrafficStore.loadAccount()
        if (account.problem() != null) return stopHttpsTraffic()
        if (httpsTraffic.running && account == httpsTrafficAccount) return
        httpsTrafficAccount = account
        val client = HttpsTrafficSource.client(account, httpsTrafficStore)
        httpsTraffic.start { pilot ->
            HttpsTrafficSource.toAircraft(client.fetch(pilot, trafficRadiusM()), preferenceManager.getFr24DisplayAltCeilingM())
        }
    }

    private fun stopHttpsTraffic() {
        httpsTraffic.stop()
        httpsTrafficAccount = null
    }

    /** Why the HTTPS source brings nothing, in words; null: it does, or it is off. */
    val httpsTrafficError: String?
        get() = httpsTraffic.error

    private fun trafficPoller(source: TrafficSource) = TrafficPoller(
        source, { trafficIntervalMs() }, { operation.read { _, environment -> environment.pilot } },
        { operation.submit(it) }, { Log.d("Traffic", "${source.displayName}: $it") }
    )

    private fun trafficIntervalMs() = preferenceManager.getFr24PollIntervalSec() * 1000L

    private fun trafficRadiusM() = preferenceManager.getFr24RadiusKm() * 1000.0

    private fun applyZonesSetting() {
        if (preferenceManager.isUtmZonesEnabled()) zones.start() else zones.stop()
    }

    private var atzShownKm: Int? = null

    /** The ATZ circles, again only when switched on or off or their radius changed. */
    private fun applyAtzSetting() {
        val km = if (preferenceManager.isAtzEnabled()) preferenceManager.getAtzDistanceKm() else null
        if (km == atzShownKm) return
        atzShownKm = km
        operation.submit(Sample.Atz(if (km != null) AtzList.zones(km) else emptyList()))
    }

    private fun applyVectoringSetting() {
        operation.submit(Sample.Vectoring(preferenceManager.getVectoringConfig()))
    }

    /** A zone download that failed is tried again as soon as a network comes up. */
    private fun listenForNetwork() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                zones.onNetworkAvailable()
            }
        }
        try {
            val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            manager.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            // without it a failed download waits for its next retry
        }
    }

    /** Settings may have changed (the settings screen was closed). */
    fun reloadSettings() {
        applyFr24Setting()
        applyHttpsTrafficSetting()
        applyZonesSetting()
        applyAtzSetting()
        reloadFlightPlans()
        applyVectoringSetting()
        pilot.start()  // the location permission may have been granted since
    }

    fun reloadFlightPlans() {
        operation.submit(Sample.FlightPlans(FlightPlanManager(this).getPlans()))
    }

    /** Whether a screen shows the terrain readouts. */
    fun setTerrainActive(active: Boolean) {
        terrainOnScreen = active
        updateTerrain()
    }

    /**
     * The terrain readouts are calculated while a screen shows them, and through a live flight
     * whether a screen is on or not: vectoring speaks the line of sight.
     */
    private fun updateTerrain() {
        val listener = if (terrainOnScreen || liveFlight) terrainListener else null
        if (terrainMonitor.listener !== listener) terrainMonitor.listener = listener
    }

    private fun canReconnect(): Boolean =
        preferenceManager.getReconnectionEnabled() && (linkKind == LinkKind.BT || linkKind == LinkKind.BLE)

    private fun onCommand(command: Command) {
        when (command) {
            is Command.Reconnect -> {
                val device = lastDevice ?: return
                if (dataPoller != null || !isConnected()) return
                connect(device, linkKind == LinkKind.BLE, newSession = false)
            }
            is Command.EndLostFlight -> endLostFlight()
        }
    }

    // --- Link ---

    /** A live flight starts: the replay, if any, ends. */
    private fun startLiveFlight() {
        closeReplay()
        operation.openFlight(Flight.Kind.LIVE)
        connectedOnce = false
        startCsv()
        liveFlight = true
        updateTerrain()
    }

    private fun endLiveFlight() {
        operation.closeFlight()
        afterLiveFlight()
    }

    /** What a live flight had open, closed once the flight is over. */
    private fun afterLiveFlight() {
        csv?.close()
        csv = null
        liveFlight = false
        updateTerrain()
    }

    /**
     * Ends the live flight whose link has been lost for too long, as a disconnect would. Asked by
     * the link monitor, and checked again here before anything is cleared: nothing is done unless
     * no connection is being made, and the flight is still lost (checked as it is closed, so that
     * no reconnection can come in between).
     */
    private fun endLostFlight(): Boolean {
        if (dataPoller != null) return false
        val limitMs = lostFlightLimitMs
        val ended = operation.closeFlightIf { flight, nowMs -> LinkMonitor.lostTooLong(flight, nowMs, limitMs) }
        if (!ended) return false
        afterLiveFlight()
        operation.submit(Sample.Link(LinkStatus.DISCONNECTED))
        return true
    }

    /**
     * @param newSession false when the link is found again after it was lost (automatic
     * reconnection): the flight goes on
     */
    @TargetApi(Build.VERSION_CODES.JELLY_BEAN_MR2)
    fun connect(device: BluetoothDevice, isBle: Boolean, newSession: Boolean = true) {
        closeConnection()
        if (newSession) startLiveFlight()
        lastDevice = device
        linkKind = if (isBle) LinkKind.BLE else LinkKind.BT
        try {
            val logFile = createLogFile()
            dataPoller = if (!isBle) {
                val socket = device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805F9B34FB"))
                BluetoothDataPoller(socket, newConnection(), logFile)
            } else {
                BluetoothLeDataPoller(this, device, newConnection(), logFile)
            }
        } catch (e: IOException) {
            Toast.makeText(this, "Failed to connect to bluetooth", Toast.LENGTH_LONG).show()
        }
    }

    /** Opens the USB serial port; a new flight starts only once it is open. */
    fun connect(serialPort: UsbSerialPort, connection: UsbDeviceConnection) {
        if (!openUsb(serialPort, connection)) {
            // nothing was connected: no flight
            operation.submit(Sample.Link(LinkStatus.FAILED))
            return
        }
        closeConnection()
        startLiveFlight()
        linkKind = LinkKind.USB
        usbDevice = UsbDeviceId(serialPort.driver.device)
        dataPoller = UsbDataPoller(newConnection(), serialPort, createLogFile())
    }

    /**
     * Opens the USB serial port of the live flight again after its link was lost: the flight goes
     * on. If it cannot be opened, the link stays lost.
     */
    fun reconnect(serialPort: UsbSerialPort, connection: UsbDeviceConnection) {
        if (endLostFlight()) {
            // lost for too long (the heartbeat had not seen it yet): a new flight
            connect(serialPort, connection)
            return
        }
        if (linkKind != LinkKind.USB || dataPoller != null || !isLost()) {
            connection.close()
            return
        }
        if (!openUsb(serialPort, connection)) {
            operation.submit(Sample.Link(LinkStatus.FAILED))
            return
        }
        dataPoller = UsbDataPoller(newConnection(), serialPort, continueLogFile())
    }

    private fun openUsb(serialPort: UsbSerialPort, connection: UsbDeviceConnection): Boolean =
        try {
            UsbDataPoller.openPort(serialPort, connection, preferenceManager.getUsbSerialBaudrate())
            true
        } catch (e: IOException) {
            Log.w(TAG, e.message ?: "Cannot open the USB serial port")
            false
        }

    /**
     * Whether the user can connect the lost link again (the Reconnect button): on USB and the
     * debug link. Bluetooth reconnects on its own, if at all.
     */
    fun canReconnectByHand(): Boolean = linkKind == LinkKind.USB || linkKind == LinkKind.FILE

    /** The USB device to open again, while the live flight's USB link is lost; null otherwise. */
    fun lostUsbDevice(): UsbDeviceId? = if (linkKind == LinkKind.USB && isLost()) usbDevice else null

    /** Whether the live flight's link is lost (or a reconnection failed since). */
    private fun isLost(): Boolean = operation.read { flight, _ ->
        flight?.kind == Flight.Kind.LIVE && (flight.link == LinkStatus.LOST || flight.link == LinkStatus.FAILED)
    }

    /** The user ends the flight: at once, the connection (if any) is closed after. */
    fun disconnect() {
        if (!isConnected()) return
        val poller = dataPoller
        current = null  // what it still reports is not heard
        dataPoller = null
        operation.submit(Sample.Link(LinkStatus.DISCONNECTED))
        endLiveFlight()
        poller?.disconnect()
    }

    /** Whether a live flight is open (its link may be lost for now). */
    fun isConnected(): Boolean = operation.read { flight, _ -> flight?.kind == Flight.Kind.LIVE }

    private fun createLogFile(): OutputStream? {
        liveLog = null
        if (!preferenceManager.isLoggingEnabled() || !canWriteLogs()) return null
        val dir = Environment.getExternalStoragePublicDirectory("TelemetryLogs")
        dir.mkdirs()
        val file = File(dir, "${SimpleDateFormat("yyyy-MM-dd HH-mm-ss").format(Date())}.tlm")
        liveLog = file
        // RC channels frames come at the packet rate and would fill most of the log
        return RcFrameThrottle(FileOutputStream(file), preferenceManager.getLogRcChannelsRate())
    }

    /** The live flight's .tlm goes on after its link was found again: one file for the flight. */
    private fun continueLogFile(): OutputStream? {
        val file = liveLog ?: return createLogFile()
        if (!preferenceManager.isLoggingEnabled() || !canWriteLogs()) return null
        return RcFrameThrottle(FileOutputStream(file, true), preferenceManager.getLogRcChannelsRate())
    }

    private fun startCsv() {
        csv?.close()
        csv = null
        if (!preferenceManager.isCSVLoggingEnabled() || !canWriteLogs()) return
        val dir = Environment.getExternalStoragePublicDirectory("TelemetryLogs")
        dir.mkdirs()
        val file = File(dir, "${SimpleDateFormat("yyyy-MM-dd HH-mm-ss").format(Date())}.csv")
        try {
            csv = CsvRecorder.open(file) { operation.read { flight, _ -> flight?.values?.copy() } }
        } catch (e: IOException) {
        }
    }

    private fun canWriteLogs() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The USB serial port of the current connection, to send commands to the receiver; null when not on USB. */
    fun usbSerialLink(): SerialLink? = dataPoller as? UsbDataPoller

    /**
     * The sniffer receiver now follows another pilot's link: what comes next is another
     * aircraft, nothing known about the last one applies to it.
     */
    fun onSnifferLinkChanged() {
        operation.submit(Sample.Restart)
    }

    // --- Replay ---

    fun startReplay(file: File) {
        closeReplay()
        replay = ReplaySession(file, operation, preferenceManager, mainHandler).also { it.start() }
    }

    fun closeReplay() {
        replay?.close()
        replay = null
    }

    // --- Debug ---

    /**
     * Debug builds only: a live connection played from a recorded log, to test everything behind
     * the connection without a radio.
     *
     *     adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd connect \
     *         --es file "2026-11-02 15-57-26.tlm" --ei duration 120
     *     adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd drop
     *     adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd reconnect
     *     adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd disconnect
     *     adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd lostlimit --ei seconds 60
     *     adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd trafficauth --es url "http://127.0.0.1:8080"
     *     adb shell am broadcast -a jauler.telemetry.debug.LINK --es cmd say --es text "Heading zero four five"
     *
     * connect starts the log from its beginning, or from --ei from <percent>; drop loses the link
     * like a radio going out of range (the flight goes on), reconnect continues where drop left
     * off, disconnect is the user's disconnect. duration is the time to play the whole file in, s.
     */
    private fun onDebugCommand(intent: Intent) {
        when (intent.getStringExtra("cmd")) {
            "connect" -> {
                val name = intent.getStringExtra("file") ?: return
                debugFile = File(Environment.getExternalStoragePublicDirectory("TelemetryLogs"), name)
                debugDurationMs = intent.getIntExtra("duration", 120) * 1000L
                closeConnection()
                startLiveFlight()
                linkKind = LinkKind.FILE
                val from = debugFile!!.length() * intent.getIntExtra("from", 0) / 100
                dataPoller = FileDataPoller(newConnection(), debugFile!!, from, debugDurationMs)
            }
            "drop" -> {
                val poller = dataPoller as? FileDataPoller ?: return
                debugPosition = poller.position
                poller.disconnect()
            }
            "reconnect" -> reconnectDebugLink()
            "disconnect" -> disconnect()
            // how long a lost flight is kept, to try out its end without waiting an hour
            "lostlimit" -> lostFlightLimitMs = intent.getIntExtra("seconds", 3600) * 1000L
            // a mock login server on the phone (or behind adb reverse) for the HTTPS traffic source
            "trafficauth" -> {
                HttpsTrafficSource.debugAuthUrl = intent.getStringExtra("url")
                stopHttpsTraffic()
                applyHttpsTrafficSetting()
            }
            // speaks the text as the alerts do, to try out how a wording sounds
            "say" -> intent.getStringExtra("text")?.let { text -> alertsExecutor.execute { alerts.say(text) } }
        }
    }

    /** The debug link continues where it was dropped (debug builds: the Reconnect button too). */
    fun reconnectDebugLink() {
        val file = debugFile ?: return
        if (endLostFlight()) return  // lost for too long
        if (linkKind != LinkKind.FILE || dataPoller != null || !isLost()) return
        dataPoller = FileDataPoller(newConnection(), file, debugPosition, debugDurationMs)
    }

    /** A USB device as it is found again: by its vendor and product. */
    data class UsbDeviceId(val vendorId: Int, val productId: Int) {
        constructor(device: UsbDevice) : this(device.vendorId, device.productId)

        fun matches(device: UsbDevice) = device.vendorId == vendorId && device.productId == productId
    }

    inner class DataBinder : Binder() {
        fun getService(): DataService = this@DataService
    }

    override fun onBind(intent: Intent): IBinder? = dataBinder

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(heartbeat)
        preferenceManager.unregisterListener(settingsListener)
        debugReceiver?.let { unregisterReceiver(it) }
        debugReceiver = null
        closeConnection()
        csv?.close()
        replay?.close()
        httpsTrafficStore.unregisterListener(httpsTrafficListener)
        fr24.release()
        httpsTraffic.release()
        pilot.stop()
        zones.release()
        networkCallback?.let {
            (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it)
        }
        networkCallback = null
        terrainMonitor.destroy()
        alerts.release()
        alertsExecutor.shutdown()
    }

    companion object {
        private const val TAG = "DataService"
        const val DEBUG_ACTION = "jauler.telemetry.debug.LINK"
        const val ACTION_STOP = "jauler.telemetry.STOP"
        /** Sent when the user stopped everything from the notification. */
        const val ACTION_STOPPED = "jauler.telemetry.STOPPED"
    }
}
