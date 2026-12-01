package org.opentrafficmap.citstogo.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContextWrapper
import android.content.Context.MODE_PRIVATE
import android.content.Context.USB_SERVICE
import android.content.Context.LOCATION_SERVICE
import android.content.Context.NOTIFICATION_SERVICE
import android.content.Context.POWER_SERVICE
import kotlinx.coroutines.*
import org.opentrafficmap.citstogo.bridge.*
import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_STOP
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_USB_PERMISSION
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_QUEUED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_TRANSMITTED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_ACKNOWLEDGED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_PROCESSING
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_WATCH_OTHER_TRAFFIC
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_GRANTED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_REJECTED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_UNKNOWN_RESPONSE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.SREM_STATE_FAILED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREFS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_NODE_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_URI
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_URI
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_MAX_QUEUE_LENGTH
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_MAX_QUEUE_AGE_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_DISCOVERED_MAC_ADDRESSES
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_DISCOVERED_STATIONS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_DEBUG_MENU_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_STATION_TYPE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_RANDOMIZE_MAC
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_VEHICLE_LENGTH_DM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_VEHICLE_WIDTH_DM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_TRAILER
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_STATION_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_MAC
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_SREM_PROFILE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_VEHICLE_TYPE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_TX_APPROVED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_NOTIFY_STATION_DISCOVERY
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_MAX_QUEUE_LENGTH
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_MAX_QUEUE_AGE_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_CAM_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.MIN_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.MAX_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.INTERSECTION_MAX_AGE_MS
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.net.Uri
import android.provider.DocumentsContract
import org.opentrafficmap.citstogo.BuildConfig
import org.opentrafficmap.citstogo.MainActivity
import org.opentrafficmap.citstogo.cam.CamIdentity
import org.opentrafficmap.citstogo.cam.CamInterval
import org.opentrafficmap.citstogo.cam.CamPosition
import org.opentrafficmap.citstogo.cam.ItsG5FrameBuilder
import org.opentrafficmap.citstogo.cam.StationType
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.cam.randomizedCamIdentity
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.intersection.ItsPacket
import org.opentrafficmap.citstogo.intersection.SsemDecoder
import org.opentrafficmap.citstogo.intersection.SsemResponseStatus
import org.opentrafficmap.citstogo.intersection.SsemStatus
import org.opentrafficmap.citstogo.protocol.CitsPacket
import org.opentrafficmap.citstogo.protocol.CtgFrameEncoder
import org.opentrafficmap.citstogo.protocol.CtgInboundFrame
import org.opentrafficmap.citstogo.protocol.FirmwareStatistics
import org.opentrafficmap.citstogo.srem.SremPosition
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.srem.SremRequest
import org.opentrafficmap.citstogo.util.parcelableExtra
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal class SessionEngine(
    private val host: Service,
    private val handler: Handler,
    private val repository: AndroidSessionRepository,
) : ContextWrapper(host.applicationContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var latestStartId = 0
    private var destroyed = false
    private var foreground = false
    private var nextSessionId = 0L
    private var activeSession: SourceSession? = null
    private var connection: ConnectionNode? = null
    private var replay: ReplayNode? = null
    private var recorder: RecorderNode? = null
    private var finalizingRecorder: RecorderNode? = null
    private var completedRecorderState = RecorderState(false, 0, 0, null)
    private lateinit var publisher: MqttPublisherNode
    private val observationMailbox = FrameMailbox(4096, dropOldest = true)
    private val observationScheduled = AtomicBoolean(false)
    private val graph = FrameGraph(FrameSink { frame ->
        observationMailbox.offer(frame)
        scheduleObservationDrain()
    })
    private val drainObservations = Runnable { drainObservationBatch() }
    private val reconnect = Runnable { if (connectionWanted && connection == null) openConnection() }
    private var cachedStations = StationSnapshot()
    private var cachedMap: org.opentrafficmap.citstogo.livemap.LiveMapSnapshot? = null
    private var lastLog = ""

    private val logger = java.util.logging.Logger.getLogger("org.opentrafficmap.citstogo.Bridge")
    private lateinit var usbManager: UsbManager
    private lateinit var locationManager: LocationManager
    private val serial: CtgByteTransport? get() = connection?.connectedTransport
    private val replayWanted: Boolean get() = replay != null
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile private var connectionWanted = false
    @Volatile private var connectionMode = ConnectionMode.USB
    @Volatile private var mqttEnabled = false
    private var mqttEnabledByUser = true
    private var selectedDeviceName: String? = null
    /** Device the service has already shown the USB permission prompt for in this connection. */
    private var permissionRequestedDeviceName: String? = null
    /** Whether the running connection came from a plug-in rather than from the Start button. */
    @Volatile private var autoStartedConnection = false
    /** Ends an automatic capture whose receiver went away for good. See [scheduleAutoUnplugStop]. */
    private val autoUnplugStop = Runnable {
        if (!autoStartedConnection || serial != null) return@Runnable
        publishStatus(AutoRecording.UNPLUGGED_NOTICE)
        stopEverything()
    }
    private var mqttUri = ""
    private var nodeId = ""
    private var mqttMaxQueueLength = DEFAULT_MQTT_MAX_QUEUE_LENGTH
    private var mqttMaxQueueAgeMs = DEFAULT_MQTT_MAX_QUEUE_AGE_MS
    private var lastPacketStatusElapsedMs = 0L
    /** When the last "TX queue is full" status went out; see [TX_QUEUE_FULL_STATUS_INTERVAL_MS]. */
    private var lastTxQueueFullStatusElapsedMs = 0L
    private val nextTxRequestId = AtomicLong(1)
    private val nextSremRequestId = AtomicLong(1)
    private val nextSremSequenceNumber = AtomicLong(1)
    private val pendingTx = ConcurrentHashMap<Long, PendingTx>()
    private val pendingSremRequests = ConcurrentHashMap<Int, PendingSremRequest>()
    private lateinit var baseCamIdentity: CamIdentity
    private lateinit var camIdentity: CamIdentity
    private var camSequenceCounters = ItsG5FrameBuilder.SequenceCounters.randomized()
    @Volatile private var lastLocation: Location? = null
    private var camEnabled = false
    private var camStationType = StationType.PEDESTRIAN
    private var camIntervalMs = DEFAULT_CAM_INTERVAL_MS
    private var camMacRandomizationEnabled = true
    private var camRandomizationIntervalMs = DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS
    private var camVehicleDimensions = VehicleDimensions.UNAVAILABLE
    private var lastCamIdentityRotationElapsedMs = 0L
    private var lastCamGeneratedElapsedMs = 0L
    private var lastCamLocation: Location? = null
    private val intersectionStore = IntersectionStoreNode()
    private var intersectionSnapshots: List<IntersectionSnapshot> = emptyList()
    private val liveMapStore = MapStoreNode()
    private var lastLiveMapSnapshotElapsedMs = 0L

    private var status = BridgeStatus()
    private var replayPackets = 0L
    private var discoveredDevices = 0L
    private var protocolErrors = 0L
    private var txRequested = 0L
    private var txSuccessful = 0L
    private var txFailed = 0L
    private var camSent = 0L
    private var nextStationNotificationId = STATION_NOTIFICATION_ID_BASE
    /** Ids actually posted, so teardown cancels these rather than guessing at a range. */
    private val stationNotificationIds = mutableListOf<Int>()
    private val discoveredMacAddresses = mutableSetOf<String>()

    /** Per-station discovery detail, persisted so the table survives restarts. */
    private val stationStore = StationStoreNode()
    private var storedStationsGeneration = -1L
    private var macAddressesDirty = false
    private var lastStationsPublishedElapsedMs = 0L
    private var stationsPublishForced = true

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (destroyed) return
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    logger.info("USB device attached")
                    val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    if (device != null) handleDiscoveredDevice(device)
                    if (connectionWanted && connectionMode == ConnectionMode.USB && connection == null &&
                        device != null && findDevice(selectedDeviceName)?.deviceName == device.deviceName
                    ) {
                        selectedDeviceName = device.deviceName
                        permissionRequestedDeviceName = null
                        scheduleConnectionReconnect(0)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    logger.info("USB device detached")
                    val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    if (connectionMode == ConnectionMode.USB && (device == null || device.deviceName == selectedDeviceName)) {
                        permissionRequestedDeviceName = null
                        closeSerial("USB device detached")
                        if (connectionWanted && connectionMode == ConnectionMode.USB) {
                            scheduleConnectionReconnect(2_000)
                            scheduleAutoUnplugStop()
                        }
                    }
                }
                ACTION_USB_PERMISSION -> {
                    logger.info("USB permission result: granted=${intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)}")
                    // Either answer ends the wait: granted opens the port right away, denied falls
                    // back to the slow reconnect poll without nagging the user with another prompt.
                    if (connectionWanted && connectionMode == ConnectionMode.USB && connection == null) scheduleConnectionReconnect(0)
                }
            }
        }
    }

    private val locationListener = LocationListener { location ->
        val previous = lastLocation
        if (previous == null || location.time >= previous.time ||
            (location.hasAccuracy() && (!previous.hasAccuracy() || location.accuracy < previous.accuracy))
        ) {
            lastLocation = location
        }
    }

    private val camBroadcaster = object : Runnable {
        override fun run() {
            if (!camEnabled) return
            val elapsedMs = SystemClock.elapsedRealtime()
            val wallClockMs = System.currentTimeMillis()
            rotateCamIdentityIfDue(elapsedMs)
            val sampledLocation = lastLocation?.takeIf {
                it.time in (wallClockMs - MAX_LOCATION_AGE_MS)..(wallClockMs + 1_000L)
            }
            if (sampledLocation == null) {
                handler.postDelayed(this, camTriggerCheckMs)
                return
            }
            if (!camGenerationDue(elapsedMs, sampledLocation)) {
                handler.postDelayed(this, camTriggerCheckMs)
                return
            }
            val referenceTimeMs = sampledLocation.time
            val packet = ItsG5FrameBuilder.camFrame(
                camIdentity,
                camStationType,
                CamPosition.fromLocation(sampledLocation),
                referenceTimeMs,
                camSequenceCounters,
                camVehicleDimensions,
            )
            if (queueTransmit(packet, TxKind.Cam)) {
                lastCamGeneratedElapsedMs = elapsedMs
                lastCamLocation = sampledLocation
            }
            handler.postDelayed(this, camTriggerCheckMs)
        }
    }

    /**
     * How long the broadcaster sleeps next. A fixed 100 ms look would cap it at 10 CAMs per second
     * whatever the interval asks for, so it follows the interval down into the stress-test range.
     */
    private val camTriggerCheckMs: Long get() = CamInterval.triggerCheckMs(camIntervalMs)

    /**
     * The debug menu is the only thing between an interval and the radio, so taking it away has to
     * reach the bridge itself rather than the page: a recreated activity has not yet heard that a CAM
     * is broadcasting, and would leave a sub-standard one running. The broadcaster reads the interval
     * on every tick, so lowering it here is the whole repair.
     */
    private val camPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == PREF_DEBUG_MENU_ENABLED && !prefs.getBoolean(PREF_DEBUG_MENU_ENABLED, false)) handler.post {
            if (destroyed) return@post
            val standard = CamInterval.clamp(camIntervalMs, stressTestEnabled = false)
            if (standard != camIntervalMs) {
                camIntervalMs = standard
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(PREF_CAM_INTERVAL_MS, standard).apply()
                if (camEnabled) publishStatus("CAM interval back to the standard $standard ms")
            }
        }
    }

    /**
     * Applies the CAM privacy mode: while randomization is enabled the station periodically
     * switches to a fresh MAC address, station ID, and randomized transmit sequence counters so
     * receivers cannot correlate successive CAMs into one tracked vehicle trail. The first CAM
     * after enabling already uses a rotated identity so the stored identity is never transmitted.
     */
    private fun rotateCamIdentityIfDue(nowElapsedMs: Long) {
        if (!camMacRandomizationEnabled) return
        if (lastCamIdentityRotationElapsedMs != 0L &&
            nowElapsedMs - lastCamIdentityRotationElapsedMs < camRandomizationIntervalMs
        ) return
        camIdentity = randomizedCamIdentity()
        camSequenceCounters = ItsG5FrameBuilder.SequenceCounters.randomized()
        lastCamIdentityRotationElapsedMs = nowElapsedMs
        lastCamGeneratedElapsedMs = 0L
        lastCamLocation = null
        publishStatus("CAM identity randomized to ${formatMac(camIdentity.macAddress)}")
    }

    private fun camGenerationDue(nowElapsedMs: Long, location: Location?): Boolean {
        val elapsed = nowElapsedMs - lastCamGeneratedElapsedMs
        if (lastCamGeneratedElapsedMs == 0L || elapsed >= camIntervalMs) return true
        if (elapsed < CamInterval.motionTriggerFloorMs(camIntervalMs)) return false
        val previous = lastCamLocation ?: return false
        val current = location ?: return false
        if (previous.distanceTo(current) > 4f) return true
        if (previous.hasSpeed() && current.hasSpeed() &&
            kotlin.math.abs(previous.speed - current.speed) > 0.5f
        ) return true
        if (previous.hasBearing() && current.hasBearing()) {
            val raw = kotlin.math.abs(previous.bearing - current.bearing).mod(360f)
            if (minOf(raw, 360f - raw) > 4f) return true
        }
        return false
    }

    private val maintenance = object : Runnable {
        override fun run() {
            if (destroyed) return
            persistStationsIfDue()
            persistMacAddressesIfDue()
            prunePendingSremRequests()
            publishStatus(null)
            if (foreground) updateNotification()
            handler.postDelayed(this, MAINTENANCE_INTERVAL_MS)
        }
    }

    fun initialize() {
        repository.attach(this)
        usbManager = getSystemService(USB_SERVICE) as UsbManager
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        publisher = MqttPublisherNode(scope, openAndroidMqttSpool(this), BuildConfig.VERSION_NAME, SystemClock::elapsedRealtime)
        nodeId = loadOrCreateNodeId()
        baseCamIdentity = loadOrCreateCamIdentity()
        camIdentity = baseCamIdentity
        loadCamSettings()
        getSharedPreferences(PREFS, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(camPrefsListener)
        loadMqttSettings()
        discoveredMacAddresses.addAll(loadDiscoveredMacAddresses())
        discoveredDevices = discoveredMacAddresses.size.toLong()
        stationStore.restore(getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_DISCOVERED_STATIONS, null))
        stationStore.seedMacAddresses(discoveredMacAddresses)
        storedStationsGeneration = stationStore.generation
        createNotificationChannel()
        registerReceiverCompat(usbReceiver, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        })
        scanKnownUsbDevices()
        publishStatus(null)
    }

    fun initializationFailed(error: Exception) {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(usbReceiver) }
        runCatching { getSharedPreferences(PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(camPrefsListener) }
        if (::publisher.isInitialized) runCatching { publisher.close() }
        scope.cancel()
        releaseWakeLock()
        val message = "Session engine initialization failed: ${error.message ?: error.javaClass.simpleName}"
        val previous = repository.state.value
        repository.publish(this, previous.copy(status = previous.status.copy(lastError = message), logLine = message))
        repository.detach(this)
        host.stopSelf()
    }

    fun handle(command: SessionCommand, startId: Int) {
        if (destroyed) return
        latestStartId = startId
        try {
            when (command) {
                is SessionCommand.Start -> if (command.automatic) autoStartBridge(command.mode, command.deviceName,
                    command.mqttUri, command.nodeId, command.maxQueueLength, command.maxQueueAgeMs,
                    command.mqttEnabled, command.autoRecordTree.orEmpty()) else startBridge(command.mode, command.deviceName,
                    command.mqttUri, command.nodeId, command.maxQueueLength, command.maxQueueAgeMs, command.mqttEnabled)
                SessionCommand.Stop -> { stopEverything(); return }
                is SessionCommand.SetMqttEnabled -> setMqttEnabledByUser(command.enabled)
                is SessionCommand.Record -> startPcap(command.uri)
                SessionCommand.StopRecording -> stopPcap(log = true)
                is SessionCommand.Replay -> startReplay(command)
                SessionCommand.StopReplay -> stopReplay(log = true)
                SessionCommand.Refresh -> publishStatus(null)
                SessionCommand.Reconnect -> resumeInterruptedConnection()
                is SessionCommand.ClearStations -> clearDiscoveredStations(command.includeRoadSideUnits)
                is SessionCommand.ConfigureCam -> configureCam(command.enabled, command.stationType, command.intervalMs,
                    command.randomize, command.randomizationIntervalMs, command.dimensions)
                is SessionCommand.SendSrem -> sendSrem(command)
                SessionCommand.RevokeTxApproval -> revokeTxApproval()
            }
        } catch (e: Exception) {
            if (command is SessionCommand.Start || command is SessionCommand.Replay) stopBridge()
            status = status.copy(lastError = "Session command failed: ${e.message ?: e.javaClass.simpleName}")
            publishStatus(status.lastError)
        }
        reassessLifetime()
    }

    /** Also invoked after asynchronous source completion or sink failure. */
    private fun reassessLifetime() {
        if (destroyed) return
        if (!connectionWanted && !replayWanted && !camEnabled) clearForegroundNotification()
        if (ServiceLifecycle.hasNothingLeftToRun(
                connectionWanted, replayWanted, camEnabled, recorder != null || finalizingRecorder != null,
            )
        ) {
            handler.removeCallbacks(maintenance)
            host.stopSelfResult(latestStartId)
        }
    }

    /**
     * Ends the capture when the user throws the app away.
     *
     * The manifest declares `stopWithTask`, and on a stock platform that is what handles a swipe out
     * of recents: the framework stops the service and `onDestroy` does the teardown. Stock AOSP does
     * not deliver this callback once the flag is set — `cleanUpServices` either stops the service or
     * sends `onTaskRemoved`, never both. It is kept because a task removed behind a customised
     * launcher or vendor firmware is precisely the case where the flag is the one thing that silently
     * stops being honoured, and this costs nothing to have.
     */
    fun taskRemoved() { stopEverything() }

    /**
     * Starts the capture a plug-in asked for. The service, not the activity, decides: it is the only
     * one that still knows a running capture or a replay when the activity was just created and its
     * status is still the default. A start that would disturb either is reported and dropped, leaving
     * what already runs untouched.
     */
    private fun autoStartBridge(
        requestedConnectionMode: ConnectionMode,
        deviceName: String?,
        requestedMqttUri: String,
        requestedNodeId: String,
        requestedMaxQueueLength: Int,
        requestedMaxQueueAgeMs: Long,
        requestedMqttEnabledByUser: Boolean,
        autoPcapTreeUri: String,
    ) {
        if (connectionWanted || replayWanted) {
            publishStatus(AutoRecording.BUSY_NOTICE)
            return
        }
        startBridge(
            requestedConnectionMode,
            deviceName,
            requestedMqttUri,
            requestedNodeId,
            requestedMaxQueueLength,
            requestedMaxQueueAgeMs,
            requestedMqttEnabledByUser,
            autoStarted = true,
        )
        if (AutoRecording.isTreeUri(autoPcapTreeUri)) startAutoPcap(autoPcapTreeUri)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        stopLocationUpdates()
        runCatching { unregisterReceiver(usbReceiver) }
        runCatching { getSharedPreferences(PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(camPrefsListener) }
        try {
            if (connectionWanted || replayWanted || camEnabled || recorder != null) stopBridge()
            finalizingRecorder?.let { old ->
                old.close()
                completedRecorderState = old.state()
                finalizingRecorder = null
            }
            persistStations()
            persistMacAddressesIfDue()
            runCatching { publisher.close() }
            publishStatus(null)
        } finally {
            scope.cancel()
            releaseWakeLock()
            clearForegroundNotification()
            repository.detach(this)
        }
    }

    private fun startBridge(
        requestedConnectionMode: ConnectionMode,
        deviceName: String?,
        requestedMqttUri: String,
        requestedNodeId: String,
        requestedMaxQueueLength: Int,
        requestedMaxQueueAgeMs: Long,
        requestedMqttEnabledByUser: Boolean,
        autoStarted: Boolean = false,
    ) {
        if (connectionWanted || replayWanted || camEnabled) stopBridge()
        closeSerial(null)
        stopReplay(log = false)
        liveMapStore.clear()
        cachedMap = null
        lastLiveMapSnapshotElapsedMs = 0L
        pendingSremRequests.clear()
        connectionMode = requestedConnectionMode
        autoStartedConnection = autoStarted
        handler.removeCallbacks(autoUnplugStop)
        selectedDeviceName = deviceName?.takeIf { it.isNotBlank() }
        permissionRequestedDeviceName = null
        if (requestedNodeId.isNotBlank()) {
            nodeId = requestedNodeId.trim()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_NODE_ID, nodeId).apply()
        }
        updateMqttQueueSettings(requestedMaxQueueLength, requestedMaxQueueAgeMs)
        mqttUri = requestedMqttUri.trim()
        mqttEnabledByUser = requestedMqttEnabledByUser
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_MQTT_ENABLED, mqttEnabledByUser)
            .apply()
        connectionWanted = true
        applyMqttEnablement()
        // The foreground claim belongs to the work, not to the moment the service object happened to
        // be created. Teardown now drops it explicitly, so a start that arrives while an earlier stop
        // is still being torn down would otherwise run a capture with no notification and none of the
        // priority one.
        // An unplugged USB receiver has no connectedDevice foreground prerequisite yet.
        if (hasConnectedDevicePrerequisite()) startInForeground("Starting", ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        updateWakeLock()
        repository.takeArmedRecording()?.let(::startPcap)
        ensureMaintenanceRunning()
        openConnection()
        if (autoStartedConnection && connectionMode == ConnectionMode.USB && connection == null &&
            findDevice(selectedDeviceName) == null
        ) scheduleAutoUnplugStop()
        publishStatus(if (mqttEnabled) "Capture started" else "Capture started without MQTT")
    }

    private fun setMqttEnabledByUser(enabled: Boolean) {
        mqttEnabledByUser = enabled
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_MQTT_ENABLED, enabled)
            .apply()
        if (!connectionWanted) {
            publishStatus(null)
            return
        }
        applyMqttEnablement()
        publishStatus(
            when {
                mqttEnabled -> "MQTT enabled"
                !enabled -> "MQTT disabled"
                else -> "MQTT enabled. Enter a broker URL to connect."
            },
        )
    }

    /**
     * Reconciles the live MQTT connection with the settings. Called when the bridge starts and
     * whenever the setting changes so the toggle takes effect without restarting the capture.
     */
    private fun applyMqttEnablement() {
        mqttEnabled = mqttForwardingEnabled(mqttEnabledByUser, mqttUri)
        publisher.configure(if (mqttEnabled) MqttConfiguration(mqttUri, nodeId, mqttMaxQueueLength, mqttMaxQueueAgeMs) else null)
        graph.setPublisher(if (mqttEnabled) publisher else null)
    }

    private fun stopBridge() {
        connectionWanted = false
        autoStartedConnection = false
        handler.removeCallbacks(autoUnplugStop)
        handler.removeCallbacks(reconnect)
        closeSerial(null)
        stopReplay(log = false)
        graph.deactivate()
        pendingSremRequests.clear()
        if (camEnabled) {
            camEnabled = false
            handler.removeCallbacks(camBroadcaster)
            stopLocationUpdates()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_CAM_ENABLED, false).apply()
        }
        mqttEnabled = false
        graph.setPublisher(null)
        publisher.configure(null)
        updateWakeLock()
        clearForegroundNotification()
        stopPcap(log = false)
        status = status.copy(running = false, usbState = "Stopped", mqttState = "Disabled")
        publishStatus("Capture stopped")
    }

    private fun openConnection() {
        if (destroyed || !connectionWanted || connection != null) return
        when (connectionMode) {
            ConnectionMode.USB -> openUsb()
            ConnectionMode.BLUETOOTH -> openBluetooth()
        }
    }

    /**
     * Gives a capture that is waiting on the user another chance, and tells the interface what is
     * actually happening.
     *
     * The USB grant is asked for once per connection, because the reconnect poll must not nag, and a
     * prompt raised while the app is in the background cannot be shown at all. A receiver that
     * re-enumerated while the phone slept therefore sits at `USB permission required` with nothing
     * left to try, which reads as a dead connection whose only escape is stopping and starting it.
     * The activity sends this as soon as it is looked at again: the prompt is allowed now, the port is
     * reopened without waiting for the next poll, and the status reply replaces whatever the interface
     * remembered from before the screen went off.
     */
    private fun resumeInterruptedConnection() {
        permissionRequestedDeviceName = null
        publishStatus(null)
        if (connectionWanted && connection == null) scheduleConnectionReconnect(0)
    }

    private fun openUsb() {
        val device = findDevice(selectedDeviceName)
        if (device == null) {
            status = status.copy(usbState = "Waiting for USB device")
            publishStatus(null)
            scheduleConnectionReconnect(2_000)
            return
        }
        selectedDeviceName = device.deviceName
        if (!usbManager.hasPermission(device)) {
            status = status.copy(usbState = "USB permission required")
            publishStatus("Grant USB permission in the app")
            requestUsbPermission(device)
            scheduleConnectionReconnect(2_000)
            return
        }
        startConnectionNode(FrameSource.USB, { UsbCdcSerial(usbManager, device) }, { (it as UsbCdcSerial).open() })
    }

    /**
     * Prompts for USB permission from the service so a capture that was started before the grant
     * exists (for example right after plugging in, while the phone is still enumerating) recovers
     * on its own once the user taps Allow. The prompt is shown once per device connection; after a
     * denial the reconnect poll keeps waiting instead of nagging, and an explicit Start press or a
     * fresh attach allows a new prompt again. The result arrives through [usbReceiver].
     */
    private fun requestUsbPermission(device: UsbDevice) {
        if (permissionRequestedDeviceName == device.deviceName) {
            logger.fine("USB permission prompt already requested for ${device.deviceName}; waiting for grant or reattach")
            return
        }
        permissionRequestedDeviceName = device.deviceName
        logger.info("Requesting USB permission from service: ${ConnectionDiagnostics.usb(device, usbManager)}")
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        runCatching {
            usbManager.requestPermission(device, PendingIntent.getBroadcast(this, USB_PERMISSION_REQUEST_CODE, intent, flags))
        }.onFailure { logger.log(java.util.logging.Level.SEVERE, "USB permission request failed", it) }
    }

    private fun openBluetooth() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ||
             checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)) {
            status = status.copy(usbState = "Bluetooth permission required", lastError = "Grant Bluetooth permission in the app")
            publishStatus(status.lastError)
            scheduleConnectionReconnect(2_000)
            return
        }
        startConnectionNode(FrameSource.BLUETOOTH, { BleGattSerial(this) }, { (it as BleGattSerial).connect() })
    }

    private fun startConnectionNode(source: FrameSource, factory: () -> CtgByteTransport, opener: (CtgByteTransport) -> Unit) {
        val token = SourceSession(++nextSessionId, source)
        status = status.copy(usbState = if (source == FrameSource.USB) "Opening USB" else "Searching for CITS-to-go Bluetooth", lastError = "")
        val node = ConnectionNode(scope, token, factory, opener, SystemClock::elapsedRealtime, System::currentTimeMillis,
            onReady = { owner -> handler.post {
                if (destroyed || connection !== owner || !connectionWanted) { owner.close(); return@post }
                activeSession = token
                graph.activate(token)
                handler.removeCallbacks(autoUnplugStop)
                try {
                    promoteConnectedDeviceForeground()
                    status = status.copy(usbState = "Connected: ${owner.connectedTransport?.description()}", lastError = "")
                    owner.startStreaming()
                    publishStatus("${connectionMode.label} connected")
                } catch (e: Exception) { handleSerialError(owner, e) }
            } },
            onFailure = { owner, error -> handler.post { handleSerialError(owner, error) } },
            onFrame = { graph.emit(it) },
            onTx = { owner, result -> handler.post { if (connection === owner && !destroyed) handleTxResult(result) } },
            onProtocolError = { owner, message -> handler.post { if (connection === owner && !destroyed) handleProtocolError(message) } },
            onStatistics = { owner, statistics -> handler.post { if (connection === owner && !destroyed) handleFirmwareStatistics(statistics) } },
        )
        connection = node
        publishStatus(null)
        node.connect()
    }

    private fun closeSerial(message: String?) {
        val old = connection
        connection = null
        if (old != null) {
            graph.deactivate()
            activeSession = null
            observationMailbox.discard()
        }
        old?.close()
        if (old != null && camEnabled) {
            camEnabled = false
            handler.removeCallbacks(camBroadcaster)
            stopLocationUpdates()
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_CAM_ENABLED, false).apply()
        }
        updateWakeLock()
        status = status.copy(firmwareStatistics = null, bleDebugParameters = null)
        if (pendingTx.isNotEmpty()) {
            val pendingSrem = pendingTx.values.firstOrNull { it.kind == TxKind.Srem && it.sremRequestId != null }
            txFailed += pendingTx.size
            pendingTx.clear()
            if (pendingSrem?.sremRequestId != null) {
                pendingSremRequests.remove(pendingSrem.sremRequestId)
                status = status.copy(
                    lastSremState = SREM_STATE_FAILED,
                    lastSremSummary = "SREM transmit canceled: connection lost",
                    lastSremUpdatedAtMs = System.currentTimeMillis(),
                )
            }
        }
        if (message != null) {
            status = status.copy(usbState = if (connectionWanted) "Waiting for ${connectionMode.label} device" else "Stopped")
            publishStatus(message)
        }
    }

    private fun scheduleObservationDrain() {
        if (observationScheduled.compareAndSet(false, true)) handler.post(drainObservations)
    }

    private fun drainObservationBatch(limit: Int = 128) {
        for (i in 0 until limit) {
            val frame = observationMailbox.poll() ?: break
            if (frame.session == activeSession && !destroyed) {
                try { handlePacket(frame) }
                catch (e: Exception) { handleProtocolError("Observation processing failed: ${e.message}") }
            }
        }
        observationScheduled.set(false)
        if (!observationMailbox.isEmpty()) scheduleObservationDrain()
    }

    private fun handleFirmwareStatistics(statistics: FirmwareStatistics) {
        status = status.copy(
            firmwareStatistics = statistics,
            bleDebugParameters = (serial as? BleGattSerial)?.debugParameters(),
        )
        publishStatus(null)
    }

    private fun handlePacket(frame: EngineFrame) {
        val observation = ObservationDecoder.decode(frame)
        val mac = observation.mac
        if (mac != null) {
            if (discoveredMacAddresses.add(mac)) {
                discoveredDevices = discoveredMacAddresses.size.toLong()
                macAddressesDirty = true
                sendStationDiscoveryNotification(mac)
            }
        }
        // Isolate feature failures: no bad station or map record can suppress a sibling store.
        consumeObservation("Station") { stationStore.accept(observation) }
        consumeObservation("Intersection") { intersectionStore.accept(observation) }
        consumeObservation("Map") { liveMapStore.accept(observation) }
        observation.its?.let(::updateSsem)
        status = status.copy(lastPacketSummary = observation.summary)
        if (shouldPublishPacketStatus()) publishStatus("Packet ${observation.summary}")
    }

    private fun startReplay(command: SessionCommand.Replay) {
        if (command.uri.isBlank()) {
            status = status.copy(lastError = "PCAP source missing")
            publishStatus(status.lastError)
            return
        }
        if (connectionWanted || replayWanted || camEnabled) stopBridge()
        if (!command.record) {
            repository.armRecording(null)
            stopPcap(log = false)
        }
        closeSerial(null)
        stopReplay(log = false)
        liveMapStore.clear()
        cachedMap = null
        lastLiveMapSnapshotElapsedMs = 0L
        replayPackets = 0
        if (command.nodeId.isNotBlank()) nodeId = command.nodeId.trim()
        mqttUri = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_MQTT_URI, DEFAULT_MQTT_URI).orEmpty()
        mqttEnabled = command.publish && mqttForwardingEnabled(true, mqttUri)
        publisher.configure(if (mqttEnabled) MqttConfiguration(mqttUri, nodeId, mqttMaxQueueLength, mqttMaxQueueAgeMs) else null)
        graph.setPublisher(if (mqttEnabled) publisher else null)
        val token = SourceSession(++nextSessionId, FrameSource.PCAP)
        val node = ReplayNode(scope, token,
            open = { requireNotNull(contentResolver.openInputStream(Uri.parse(command.uri))) { "Could not open PCAP" } },
            elapsedUs = { SystemClock.elapsedRealtimeNanos() / 1000 }, wallMs = System::currentTimeMillis,
            emit = { graph.emit(it) }, finished = { owner, error -> handler.post {
                if (replay === owner && !destroyed) finishReplay(error)
            } })
        replay = node
        activeSession = token
        graph.activate(token, recordReplay = command.record, publishReplay = command.publish)
        updateWakeLock()
        startInForeground("Replaying PCAP", ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (command.record) repository.takeArmedRecording()?.let(::startPcap)
        ensureMaintenanceRunning()
        status = status.copy(usbState = "Replaying PCAP", lastError = "")
        publishStatus("PCAP replay started")
        node.start()
    }

    private fun finishReplay(error: Exception?) {
        // The producer has completed; process every accepted observation before terminal state.
        drainObservationBatch(Int.MAX_VALUE.coerceAtMost(4096))
        val count = graph.stats().replayed
        stopReplay(log = false)
        stopPcap(log = false)
        status = status.copy(usbState = if (error == null) "Replay complete" else "Replay error",
            replayPackets = count, lastError = error?.let { "PCAP replay failed: ${it.message}" }.orEmpty())
        lastLiveMapSnapshotElapsedMs = 0L
        publishStatus(if (error == null) "PCAP replay complete" else status.lastError)
        reassessLifetime()
    }

    private fun stopReplay(log: Boolean) {
        val old = replay ?: return
        replayPackets = graph.stats().replayed
        replay = null
        graph.deactivate()
        activeSession = null
        observationMailbox.discard()
        old.close()
        graph.setPublisher(null)
        publisher.configure(null)
        mqttEnabled = false
        updateWakeLock()
        status = status.copy(usbState = "Stopped", replaying = false, replayPackets = replayPackets)
        if (log) {
            stopPcap(log = false)
            publishStatus("PCAP replay stopped")
        }
    }

    private inline fun consumeObservation(node: String, consume: () -> Unit) {
        try { consume() }
        catch (e: Exception) { handleProtocolError("$node store failed: ${e.message}") }
    }

    private fun updateSsem(its: ItsPacket) {
        try {
            if (its.messageId == SsemDecoder.MESSAGE_ID_SSEM) {
                SsemDecoder.decode(its, System.currentTimeMillis()).forEach(::handleSsemStatus)
            }
        } catch (_: Exception) { /* Unsupported optional SSEM branches must not affect capture. */ }
    }

    private fun handleSsemStatus(ssem: SsemStatus) {
        prunePendingSremRequests()
        val pending = matchingSremRequest(ssem) ?: return
        val state = when (ssem.responseStatus) {
            SsemResponseStatus.Granted -> SREM_STATE_GRANTED
            SsemResponseStatus.Rejected,
            SsemResponseStatus.MaxPresence,
            SsemResponseStatus.ReserviceLocked -> SREM_STATE_REJECTED
            SsemResponseStatus.Processing -> SREM_STATE_PROCESSING
            SsemResponseStatus.Requested -> SREM_STATE_ACKNOWLEDGED
            SsemResponseStatus.WatchOtherTraffic -> SREM_STATE_WATCH_OTHER_TRAFFIC
            SsemResponseStatus.Unknown,
            SsemResponseStatus.Unsupported -> SREM_STATE_UNKNOWN_RESPONSE
        }
        status = status.copy(
            lastSremState = state,
            lastSremSummary = "SSEM ${ssem.responseStatus.label.lowercase()} for request ${pending.requestId}",
            lastSremRequestId = pending.requestId,
            lastSremIntersectionId = pending.intersectionId,
            lastSremInboundLaneId = pending.inboundLaneId,
            lastSremOutboundLaneId = pending.outboundLaneId,
            lastSremUpdatedAtMs = ssem.receivedAtMs,
            lastError = if (state == SREM_STATE_REJECTED) ssem.responseStatus.label else status.lastError,
        )
        if (state in setOf(SREM_STATE_GRANTED, SREM_STATE_REJECTED)) {
            pendingSremRequests.remove(pending.requestId)
        }
        publishStatus(status.lastSremSummary)
    }

    private fun matchingSremRequest(ssem: SsemStatus): PendingSremRequest? {
        ssem.requestId?.let { requestId ->
            pendingSremRequests[requestId]?.takeIf { it.matches(ssem, requireLaneMatch = false) }?.let {
                return it
            }
        }
        return pendingSremRequests.values
            .filter { it.matches(ssem, requireLaneMatch = true) }
            .maxByOrNull { it.sentAtMs }
    }

    private fun prunePendingSremRequests(nowMs: Long = System.currentTimeMillis()) {
        pendingSremRequests.entries.removeAll { (_, request) ->
            nowMs - request.sentAtMs > PENDING_SREM_MAX_AGE_MS
        }
    }

    private fun queueTransmit(packet: ByteArray, kind: TxKind, sremRequestId: Int? = null): Boolean {
        if (!hasTxApproval()) {
            txFailed += 1
            status = status.copy(lastError = "TX approval is required before transmitting")
            publishStatus(status.lastError)
            return false
        }
        if (packet.isEmpty() || packet.size > CtgFrameEncoder.MAX_PACKET_BYTES) {
            txFailed += 1
            status = status.copy(lastError = "TX packet size ${packet.size} is outside 1..${CtgFrameEncoder.MAX_PACKET_BYTES}")
            publishStatus(status.lastError)
            return false
        }
        if (serial == null) {
            txFailed += 1
            status = status.copy(lastError = "TX requires a connected USB device")
            publishStatus(status.lastError)
            return false
        }
        val requestId = nextTxRequestId.getAndIncrement() and 0xffff_ffffL
        val packetCopy = packet.copyOf()
        val envelope = TxEnvelope(requestId, packetCopy)
        pendingTx[requestId] = PendingTx(packetCopy, kind, sremRequestId)
        if (connection?.transmit(envelope) != true) {
            pendingTx.remove(requestId)
            txFailed += 1
            status = status.copy(lastError = "Android TX queue is full")
            // Whatever filled the queue, a refusal repeats itself at most once a second from here. A
            // CAM stress interval asks for far more transmits than the radio takes, and each refusal
            // used to answer with its own status broadcast — a thousand a second, each rebuilding and
            // logging the whole status, drowning the very screen it is meant to inform. The count and
            // lastError still say it every time, the broadcast only once a second.
            val nowElapsedMs = SystemClock.elapsedRealtime()
            if (nowElapsedMs - lastTxQueueFullStatusElapsedMs >= TX_QUEUE_FULL_STATUS_INTERVAL_MS) {
                lastTxQueueFullStatusElapsedMs = nowElapsedMs
                publishStatus(status.lastError)
            }
            return false
        }
        txRequested += 1
        return true
    }

    private fun handleTxResult(result: CtgInboundFrame.TxResult) {
        val pending = pendingTx.remove(result.requestId) ?: return
        val isCam = pending.kind == TxKind.Cam
        val sremRequestId = pending.sremRequestId
        val summary = "#${result.requestId} ${result.packetLength}B " +
            if (result.successful) "sent" else "failed (ESP 0x${result.status.toString(16)})"
        if (result.successful) {
            txSuccessful += 1
            if (isCam) camSent += 1
            if (sremRequestId != null) {
                status = status.copy(
                    lastSremState = SREM_STATE_TRANSMITTED,
                    lastSremSummary = "SREM transmitted for request $sremRequestId",
                    lastSremUpdatedAtMs = System.currentTimeMillis(),
                )
            }
            val payload = result.packet ?: pending.packet
            activeSession?.let { session ->
                val now = System.currentTimeMillis()
                graph.emit(EngineFrame(session, CitsPacket(result.requestId, now * 1000, 0, 0, 0, 0, 0,
                    payload.size, payload.size, payload), now, FrameDirection.TRANSMITTED))
            }
        } else {
            txFailed += 1
            if (sremRequestId != null) {
                pendingSremRequests.remove(sremRequestId)
                status = status.copy(
                    lastSremState = SREM_STATE_FAILED,
                    lastSremSummary = "SREM transmit failed for request $sremRequestId",
                    lastSremUpdatedAtMs = System.currentTimeMillis(),
                )
            }
        }
        status = status.copy(lastTxSummary = summary, lastError = if (result.successful) "" else summary)
        publishStatus("TX $summary")
    }

    private fun sendSrem(command: SessionCommand.SendSrem) {
        val nowMs = System.currentTimeMillis()
        if (!hasTxApproval()) {
            status = status.copy(
                lastError = "TX approval is required before SREM",
                lastSremState = SREM_STATE_FAILED,
                lastSremSummary = "SREM blocked: TX approval required",
                lastSremUpdatedAtMs = nowMs,
            )
            publishStatus(status.lastError)
            return
        }
        if (serial == null) {
            status = status.copy(
                lastError = "SREM requires a connected USB device",
                lastSremState = SREM_STATE_FAILED,
                lastSremSummary = "SREM blocked: USB disconnected",
                lastSremUpdatedAtMs = nowMs,
            )
            publishStatus(status.lastError)
            return
        }

        val intersectionId = command.intersectionId
        val inboundLaneId = command.inboundLaneId
        val outboundLaneId = command.outboundLaneId
        val latitude = command.latitudeE7
        val longitude = command.longitudeE7
        val positionTimeMs = command.positionTimeMs
        val packageRequestTimeMs = command.packageRequestTimeMs
        val heading = command.heading
        val positionAccurate = command.positionAccurate
        val profileCode = command.profileCode
        val profile = SremProfile.entries.firstOrNull { it.preferenceCode == profileCode }
        val region = command.region
        if (
            intersectionId !in 0..65_535 ||
            inboundLaneId !in 0..255 ||
            outboundLaneId !in 0..255 ||
            latitude !in -900_000_000..900_000_000 ||
            longitude !in -1_800_000_000..1_800_000_000 ||
            heading !in 0..3_600 ||
            profile == null ||
            positionTimeMs !in (nowMs - MAX_LOCATION_AGE_MS)..(nowMs + 1_000L) ||
            packageRequestTimeMs !in (nowMs - 1_000L)..(nowMs + MAX_SREM_ETA_MS + 1_000L)
        ) {
            status = status.copy(
                lastError = "SREM requires a valid intersection, lane pair, and fresh location",
                lastSremState = SREM_STATE_FAILED,
                lastSremSummary = "SREM blocked: invalid request context",
                lastSremUpdatedAtMs = nowMs,
            )
            publishStatus(status.lastError)
            return
        }

        val requestId = ((nextSremRequestId.getAndIncrement() - 1) % 255 + 1).toInt()
        val sequenceNumber = (nextSremSequenceNumber.getAndIncrement() % 128).toInt()
        val request = SremRequest(
            region = region,
            intersectionId = intersectionId,
            requestId = requestId,
            sequenceNumber = sequenceNumber,
            inboundLaneId = inboundLaneId,
            outboundLaneId = outboundLaneId,
            position = SremPosition(latitude, longitude, heading, positionAccurate),
            nowUnixMs = nowMs,
            profile = profile,
            packageRequestUnixMs = packageRequestTimeMs,
        )
        val packet = try {
            ItsG5FrameBuilder.sremFrame(camIdentity, request, camSequenceCounters)
        } catch (e: Exception) {
            status = status.copy(
                lastError = "SREM encode failed: ${e.message}",
                lastSremState = SREM_STATE_FAILED,
                lastSremSummary = "SREM encode failed",
                lastSremUpdatedAtMs = nowMs,
            )
            publishStatus(status.lastError)
            return
        }

        status = status.copy(
            lastSremState = SREM_STATE_QUEUED,
            lastSremSummary = "SREM queued for lane $inboundLaneId -> $outboundLaneId",
            lastSremRequestId = requestId,
            lastSremIntersectionId = intersectionId,
            lastSremInboundLaneId = inboundLaneId,
            lastSremOutboundLaneId = outboundLaneId,
            lastSremUpdatedAtMs = nowMs,
            lastError = "",
        )
        pendingSremRequests[requestId] = PendingSremRequest(
            requestId = requestId,
            sequenceNumber = sequenceNumber,
            stationId = camIdentity.stationId,
            region = region,
            intersectionId = intersectionId,
            inboundLaneId = inboundLaneId,
            outboundLaneId = outboundLaneId,
            sentAtMs = nowMs,
        )
        if (queueTransmit(packet, TxKind.Srem, requestId)) {
            publishStatus("SREM queued")
        } else {
            pendingSremRequests.remove(requestId)
            status = status.copy(
                lastSremState = SREM_STATE_FAILED,
                lastSremSummary = status.lastError.ifBlank { "SREM queue failed" },
                lastSremUpdatedAtMs = System.currentTimeMillis(),
            )
            publishStatus(status.lastError)
        }
    }

    private fun configureCam(
        enabled: Boolean,
        stationType: StationType,
        requestedIntervalMs: Int,
        randomizeIdentity: Boolean,
        requestedRandomizationIntervalMs: Int,
        dimensions: VehicleDimensions,
    ) {
        if (enabled && serial == null) {
            status = status.copy(lastError = "CAM requires a connected receiver")
            publishStatus(status.lastError)
            return
        }
        if (enabled && !hasTxApproval()) {
            camEnabled = false
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_CAM_ENABLED, false)
                .apply()
            status = status.copy(lastError = "TX approval is required before CAM broadcast")
            publishStatus(status.lastError)
            return
        }
        camStationType = if (stationType in StationType.selectable) stationType else StationType.PEDESTRIAN
        // The debug menu is the only way into the sub-standard range, and it is checked here rather
        // than trusted from the page: a stored or forged intent must not broadcast 1000 CAMs per second.
        camIntervalMs = CamInterval.clamp(requestedIntervalMs, camStressTestEnabled())
        camMacRandomizationEnabled = randomizeIdentity
        camRandomizationIntervalMs = requestedRandomizationIntervalMs
            .coerceIn(MIN_CAM_RANDOMIZATION_INTERVAL_MS, MAX_CAM_RANDOMIZATION_INTERVAL_MS)
        camVehicleDimensions = dimensions
        camEnabled = enabled
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_CAM_ENABLED, camEnabled)
            .putInt(PREF_CAM_VEHICLE_LENGTH_DM, dimensions.lengthDm ?: 0)
            .putInt(PREF_CAM_VEHICLE_WIDTH_DM, dimensions.widthDm ?: 0)
            .putInt(PREF_CAM_TRAILER, dimensions.trailer.code)
            .putInt(PREF_CAM_INTERVAL_MS, camIntervalMs)
            .putBoolean(PREF_CAM_RANDOMIZE_MAC, camMacRandomizationEnabled)
            .putInt(PREF_CAM_RANDOMIZATION_INTERVAL_MS, camRandomizationIntervalMs)
            .apply()
        handler.removeCallbacks(camBroadcaster)
        if (camEnabled) {
            if (!startLocationUpdates()) {
                camEnabled = false
                stopLocationUpdates()
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_CAM_ENABLED, false).apply()
                status = status.copy(lastError = "Location permission is required for CAM broadcast")
                publishStatus(status.lastError)
                return
            }
            try { promoteCamForeground() } catch (e: Exception) {
                camEnabled = false
                stopLocationUpdates()
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_CAM_ENABLED, false).apply()
                status = status.copy(lastError = "CAM foreground permission unavailable: ${e.message}")
                publishStatus(status.lastError)
                return
            }
            lastCamGeneratedElapsedMs = 0
            lastCamLocation = null
            // A zero rotation stamp makes the first broadcaster tick start from a fresh identity.
            lastCamIdentityRotationElapsedMs = 0L
            if (!camMacRandomizationEnabled) camIdentity = baseCamIdentity
            handler.post(camBroadcaster)
        } else {
            stopLocationUpdates()
            if (serial != null && foreground) runCatching { promoteConnectedDeviceForeground() }
        }
        publishStatus(if (camEnabled) "CAM broadcast enabled" else "CAM broadcast disabled")
    }

    private fun revokeTxApproval() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_TX_APPROVED, false)
            .putBoolean(PREF_CAM_ENABLED, false)
            .apply()
        handler.removeCallbacks(camBroadcaster)
        if (camEnabled) stopLocationUpdates()
        camEnabled = false
        connection?.clearTx()
        if (pendingTx.isNotEmpty()) {
            pendingTx.values.mapNotNull { it.sremRequestId }.forEach { pendingSremRequests.remove(it) }
            txFailed += pendingTx.size
            pendingTx.clear()
        }
        status = status.copy(lastTxSummary = "", lastError = "")
        publishStatus("TX approval revoked")
    }

    private fun startLocationUpdates(): Boolean {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return false
        runCatching {
            locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { lastLocation = it }
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 100L, 0f, locationListener, handler.looper)
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, 250L, 0f, locationListener, handler.looper)
            }
        }.onFailure {
            status = status.copy(lastError = "Location unavailable: ${it.message}")
            return false
        }
        return true
    }

    private fun stopLocationUpdates() {
        runCatching { locationManager.removeUpdates(locationListener) }
    }

    private fun shouldPublishPacketStatus(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (lastPacketStatusElapsedMs != 0L && now - lastPacketStatusElapsedMs < PACKET_STATUS_INTERVAL_MS) return false
        lastPacketStatusElapsedMs = now
        return true
    }

    /** The map refreshes once per second, so status updates in between leave its snapshot out. */
    private fun liveMapSnapshotDue(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (lastLiveMapSnapshotElapsedMs != 0L && now - lastLiveMapSnapshotElapsedMs < LIVE_MAP_SNAPSHOT_INTERVAL_MS) {
            return false
        }
        lastLiveMapSnapshotElapsedMs = now
        return true
    }

    /**
     * Names a file in the folder chosen on the Settings page and records into it. The document is created
     * here and not in the activity, so a plug-in that the service refuses leaves no empty file behind.
     * The storage provider asks for a MIME type it knows; the PCAP one is tried first, and a provider
     * that turns it down gets the unspecific one, which every provider accepts.
     */
    private fun startAutoPcap(treeUriString: String) {
        val treeUri = Uri.parse(treeUriString)
        val fileName = AutoRecording.fileName(System.currentTimeMillis())
        stopPcap(log = false)
        startRecorder {
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri),
            )
            val document = createInTree(parent, fileName, AutoRecording.MIME_TYPE)
                ?: createInTree(parent, fileName, "application/octet-stream")
                ?: throw java.io.IOException("Could not create auto PCAP in ${AutoRecording.folderLabel(treeUriString)}")
            openPcapOutput(document)
        }
    }

    private fun createInTree(parent: Uri, displayName: String, mimeType: String): Uri? =
        runCatching { DocumentsContract.createDocument(contentResolver, parent, mimeType, displayName) }
            .onFailure { logger.log(java.util.logging.Level.SEVERE, "Auto PCAP create failed", it) }
            .getOrNull()

    private fun startPcap(uriString: String) {
        if (uriString.isBlank()) {
            status = status.copy(lastError = "PCAP destination missing")
            publishStatus(status.lastError)
            return
        }
        stopPcap(log = false)
        if (!connectionWanted && !replayWanted) {
            repository.armRecording(uriString)
            completedRecorderState = RecorderState(false, 0, 0, null)
            publishStatus("PCAP recording armed")
            return
        }
        startRecorder { openPcapOutput(Uri.parse(uriString)) }
    }

    private fun openPcapOutput(uri: Uri): java.io.OutputStream =
        requireNotNull(contentResolver.openOutputStream(uri, "w")) { "Could not open output stream" }

    private fun startRecorder(open: () -> java.io.OutputStream) {
        val node = RecorderNode(scope, open, onFailure = { owner, error -> handler.post {
            if (recorder === owner && !destroyed) {
                stopPcap(log = false)
                status = status.copy(lastError = error)
                publishStatus(error)
                reassessLifetime()
            }
        } }, previousFinalization = finalizingRecorder?.finish())
        recorder = node
        completedRecorderState = RecorderState(false, 0, 0, null)
        graph.setRecorder(node)
        ensureMaintenanceRunning()
        publishStatus("PCAP recording requested")
    }

    private fun stopPcap(log: Boolean) {
        val wasArmed = repository.armedRecordingUri != null
        repository.armRecording(null)
        graph.setRecorder(null)
        val old = recorder
        if (old == null) {
            if (wasArmed && log) publishStatus("PCAP recording disarmed")
            return
        }
        recorder = null
        finalizingRecorder = old
        old.finish().invokeOnCompletion {
            handler.post {
                if (destroyed || finalizingRecorder !== old) return@post
                finalizingRecorder = null
                if (recorder == null && repository.armedRecordingUri == null) {
                    completedRecorderState = old.state()
                    val message = completedRecorderState.error ?: "PCAP recording stopped".takeIf { log }
                    publishStatus(message)
                }
                reassessLifetime()
            }
        }
        if (log) publishStatus(null)
    }

    private fun handleProtocolError(message: String) {
        protocolErrors += 1
        status = status.copy(protocolErrors = protocolErrors, lastError = "Protocol: $message")
        if (protocolErrors % 10L == 1L) publishStatus(status.lastError)
    }

    private fun handleSerialError(owner: ConnectionNode, error: Exception) {
        if (destroyed || connection !== owner) return
        logger.log(java.util.logging.Level.WARNING, "${connectionMode.label} transport failed", error)
        closeSerial(null)
        status = status.copy(usbState = "${connectionMode.label} error", lastError = "Connection failed: ${error.message}")
        publishStatus(status.lastError)
        if (connectionWanted) {
            scheduleConnectionReconnect(2_000)
            if (connectionMode == ConnectionMode.USB && findDevice(selectedDeviceName) == null) scheduleAutoUnplugStop()
        }
    }

    private fun scheduleConnectionReconnect(delayMs: Long) {
        if (!connectionWanted || destroyed) return
        handler.removeCallbacks(reconnect)
        handler.postDelayed(reconnect, delayMs)
    }

    /**
     * Puts an automatic capture on a clock once its receiver has been pulled out. Such a capture belongs
     * to that receiver: with it gone there is nothing left to record, and a foreground service waiting
     * forever for a device the user took along keeps the phone awake and drains its battery. A
     * connection started by hand keeps retrying as it always did — the user who pressed Start knows it
     * is meant to come back. The grace period covers a firmware reset or a cable that re-enumerates,
     * which would otherwise end a recording that was going well.
     */
    private fun scheduleAutoUnplugStop() {
        if (!autoStartedConnection) return
        handler.removeCallbacks(autoUnplugStop)
        handler.postDelayed(autoUnplugStop, AUTO_UNPLUG_STOP_MS)
    }

    private fun findDevice(deviceName: String?): UsbDevice? {
        val devices = usbManager.deviceList.values.toList()
        logger.fine("USB selection: requested=$deviceName attached=${devices.size}")
        devices.forEach { logger.fine("USB candidate: ${ConnectionDiagnostics.usb(it, usbManager)}") }
        if (devices.isEmpty()) {
            logger.fine("No USB devices enumerated; waiting for attach")
            return null
        }
        if (deviceName != null) {
            devices.firstOrNull { it.deviceName == deviceName }?.let {
                logger.fine("Using selected USB device ${it.deviceName}")
                return it
            }
            logger.warning("Selected USB device $deviceName is absent; falling back to available device")
        }
        return (devices.firstOrNull { it.isCitsDevice() } ?: devices.first().takeUnless { autoStartedConnection })?.also {
            logger.info("USB fallback selection: ${ConnectionDiagnostics.usb(it, usbManager)}")
        }
    }

    private fun scanKnownUsbDevices() {
        usbManager.deviceList.values.forEach { handleDiscoveredDevice(it) }
    }

    private fun handleDiscoveredDevice(device: UsbDevice) {
        logger.fine("USB discovery: ${ConnectionDiagnostics.usb(device, usbManager)} recognized=${device.isCitsDevice()}")
        if (!device.isCitsDevice()) return
        val message = "C-ITS device discovered: ${device.discoveryLabel()}"
        publishStatus(message)
    }

    private fun UsbDevice.isCitsDevice(): Boolean = vendorId == ESPRESSIF_VENDOR_ID

    private fun UsbDevice.discoveryLabel(): String {
        val product = listOfNotNull(manufacturerName, productName).joinToString(" ").ifBlank { deviceName }
        return "$product (vid=%04x pid=%04x)".format(vendorId, productId)
    }

    private fun publishStatus(log: String?) {
        if (!log.isNullOrBlank()) {
            lastLog = log
            if (!log.startsWith("Packet ") && !log.startsWith("TX ")) {
                logger.log(if (log == status.lastError) java.util.logging.Level.SEVERE else java.util.logging.Level.INFO, log)
            }
        }
        refreshIntersectionSnapshots()
        val mqtt = publisher.state()
        val graphState = graph.stats()
        val record = recorder?.state() ?: finalizingRecorder?.state()?.copy(active = false, phase = "Finalizing")
            ?: completedRecorderState
        status = status.copy(
            running = connectionWanted || replayWanted, nodeId = nodeId, packetTopic = "its/$nodeId/packet",
            mqttQueued = mqtt.queued, mqttDropped = mqtt.dropped, mqttPublished = mqtt.published,
            mqttState = mqtt.phase, mqttError = mqtt.error.orEmpty(), packets = graphState.received,
            pcapRecording = (recorder != null && record.active) || repository.armedRecordingUri != null,
            pcapPhase = if (repository.armedRecordingUri != null) "Armed" else record.phase, pcapPackets = record.written,
            pcapDropped = record.dropped, pcapError = record.error.orEmpty(),
            observationDropped = observationMailbox.dropped(),
            replaying = replayWanted, replayPackets = if (replayWanted) graphState.replayed else replayPackets, discoveredDevices = discoveredDevices,
            truncated = graphState.truncated, transportDropped = graphState.gaps, protocolErrors = protocolErrors,
            txRequested = txRequested, txSuccessful = txSuccessful, txFailed = txFailed,
            camEnabled = camEnabled, camSent = camSent,
            bleDebugParameters = (serial as? BleGattSerial)?.debugParameters(),
            intersectionDiagnostics = intersectionStore.diagnostics(),
        )
        if (shouldPublishStations()) cachedStations = stationStore.snapshot()
        if (liveMapSnapshotDue()) cachedMap = liveMapStore.snapshot(System.currentTimeMillis())
        repository.publish(this, SessionSnapshot(status, cachedStations, intersectionSnapshots, cachedMap, lastLog))
    }

    private fun refreshIntersectionSnapshots(nowMs: Long = System.currentTimeMillis()) {
        intersectionSnapshots = intersectionStore.snapshot(nowMs, INTERSECTION_MAX_AGE_MS)
    }

    /**
     * The station table rides along with the status broadcast, so it is capped to the most recently
     * active stations and throttled. Clearing the table forces the next broadcast to carry it.
     */
    private fun shouldPublishStations(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (
            !stationsPublishForced &&
            lastStationsPublishedElapsedMs != 0L &&
            now - lastStationsPublishedElapsedMs < STATIONS_PUBLISH_INTERVAL_MS
        ) {
            return false
        }
        stationsPublishForced = false
        lastStationsPublishedElapsedMs = now
        return true
    }

    private fun updateNotification() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(status.summary()))
    }

    private fun sendStationDiscoveryNotification(macAddress: String) {
        // A bridge that has stopped announces nothing, even though its read thread may still be winding
        // down and post one after the teardown has already cleared the shade.
        if (!connectionWanted && !replayWanted) return
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_NOTIFY_STATION_DISCOVERY, true)) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val id = nextStationNotificationId++
        stationNotificationIds += id
        manager.notify(id, buildStationDiscoveryNotification(macAddress))
    }

    private fun hasConnectedDevicePrerequisite(): Boolean = when (connectionMode) {
        ConnectionMode.USB -> findDevice(selectedDeviceName)?.let { usbManager.hasPermission(it) } == true
        ConnectionMode.BLUETOOTH -> Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
             checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED)
    }

    private fun startInForeground(content: String, type: Int) {
        val notification = buildNotification(content)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            host.startForeground(NOTIFICATION_ID, notification, type)
        } else {
            host.startForeground(NOTIFICATION_ID, notification)
        }
        foreground = true
    }

    private fun promoteConnectedDeviceForeground() {
        startInForeground(status.summary(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        updateWakeLock()
    }

    private fun promoteCamForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            host.startForeground(
                NOTIFICATION_ID,
                buildNotification(status.summary()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, CitsBridgeService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("C-ITS to go")
            .setContentText(content)
            .setStyle(Notification.BigTextStyle().bigText(content))
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Stop",
                    stopPi,
                ).build(),
            )
            .build()
    }

    private fun buildStationDiscoveryNotification(macAddress: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this,
            2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val content = "C-ITS station discovered: $macAddress"
        return Notification.Builder(this, STATION_DISCOVERY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("New C-ITS station")
            .setContentText(content)
            .setStyle(Notification.BigTextStyle().bigText(content))
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "C-ITS bridge",
            NotificationManager.IMPORTANCE_LOW,
        )
        channel.description = "Keeps USB serial capture and MQTT forwarding active while the phone is locked."
        manager.createNotificationChannel(channel)
        manager.deleteNotificationChannel(LEGACY_DEVICE_DISCOVERY_CHANNEL_ID)
        val stationDiscoveryChannel = NotificationChannel(
            STATION_DISCOVERY_CHANNEL_ID,
            "C-ITS station discovery",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        stationDiscoveryChannel.description = "Alerts when a new C-ITS station is discovered."
        manager.createNotificationChannel(stationDiscoveryChannel)
    }

    /**
     * Ends everything the bridge can own and leaves no trace of it.
     *
     * The Stop action, a task the user swiped away, a receiver unplugged for good, and a command that
     * started no work all funnel here, so that "stopped" has exactly one meaning: no capture, no
     * replay, no CAM, no broker session, no wake lock, no timer left armed, and nothing in the
     * notification shade. It is safe to call twice, which is what a Stop followed by onDestroy needs.
     */
    private fun stopEverything() {
        handler.removeCallbacks(maintenance)
        handler.removeCallbacks(reconnect)
        handler.removeCallbacks(autoUnplugStop)
        stopBridge()
        reassessLifetime()
    }

    /**
     * Starts the refresh loop that keeps the notification, the stats and the spool moving, if it is not
     * already running.
     *
     * It is normally started once, from onCreate, but stopping removes the callback the loop reposts
     * itself through. Without this, a service that is stopped and started again without being destroyed
     * in between would run a capture behind a notification frozen at its last message.
     */
    private fun ensureMaintenanceRunning() {
        handler.removeCallbacks(maintenance)
        handler.post(maintenance)
    }

    /**
     * Takes the ongoing notification and the discovery alerts down explicitly.
     *
     * The service otherwise trusts the framework to remove a foreground-service notification when the
     * service dies. That is the one thing nobody notices until it fails, because what is left on screen
     * is a STOP button for a bridge that already stopped, which reads exactly like a bridge that
     * refused to.
     */
    private fun clearForegroundNotification() {
        if (foreground) runCatching { host.stopForeground(Service.STOP_FOREGROUND_REMOVE) }
        foreground = false
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.cancel(NOTIFICATION_ID) }
        // Station alerts are dismissible by hand but nothing dismissed them for us, so they used to
        // outlive the capture that raised them. The posted ids are cancelled by name: walking a range
        // from the base would eventually reach the app update notification, which is not ours to take.
        stationNotificationIds.forEach { runCatching { manager.cancel(it) } }
        stationNotificationIds.clear()
    }

    /**
     * Puts the wake lock where the work is, rather than in whichever call happened to start it.
     *
     * Capture and replay share the one non-reference-counted lock, so acquiring and releasing it in
     * pairs lets whichever of the two finishes second put the phone to sleep underneath the one still
     * running. Deriving it from what is active makes the order of teardown irrelevant.
     */
    private fun updateWakeLock() {
        if ((serial != null && foreground) || replayWanted || camEnabled) acquireWakeLock() else releaseWakeLock()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "citstogo:bridge").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun loadOrCreateNodeId(): String {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        prefs.getString(PREF_NODE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val bytes = ByteArray(6)
        SecureRandom().nextBytes(bytes)
        val generated = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(PREF_NODE_ID, generated).apply()
        return generated
    }

    private fun loadOrCreateCamIdentity(): CamIdentity {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val storedId = prefs.getLong(PREF_CAM_STATION_ID, -1L)
        val storedMac = prefs.getString(PREF_CAM_MAC, null)?.let(::parseMac)
        if (storedId in 0..0xffff_ffffL && storedMac != null) {
            return CamIdentity(storedId, storedMac)
        }
        val identity = randomizedCamIdentity()
        prefs.edit()
            .putLong(PREF_CAM_STATION_ID, identity.stationId)
            .putString(PREF_CAM_MAC, formatMac(identity.macAddress))
            .apply()
        return identity
    }

    private fun formatMac(address: ByteArray): String =
        address.joinToString(":") { "%02x".format(it) }

    private fun parseMac(value: String): ByteArray? {
        val parts = value.split(":")
        if (parts.size != 6) return null
        return runCatching { ByteArray(6) { parts[it].toInt(16).toByte() } }.getOrNull()
    }

    /** The debug menu of Settings, which is what allows a CAM interval below the standard's 10 Hz. */
    private fun camStressTestEnabled(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_DEBUG_MENU_ENABLED, false)

    private fun loadCamSettings() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val vehicleTypeCode = when {
            prefs.contains(PREF_VEHICLE_TYPE) ->
                prefs.getInt(PREF_VEHICLE_TYPE, StationType.PEDESTRIAN.code)
            prefs.contains(PREF_SREM_PROFILE) ->
                prefs.getInt(PREF_SREM_PROFILE, StationType.PEDESTRIAN.code)
            else -> prefs.getInt(PREF_CAM_STATION_TYPE, StationType.PEDESTRIAN.code)
        }
        camStationType = StationType.selectableFromCode(vehicleTypeCode)
        camIntervalMs = CamInterval.clamp(
            prefs.getInt(PREF_CAM_INTERVAL_MS, DEFAULT_CAM_INTERVAL_MS),
            prefs.getBoolean(PREF_DEBUG_MENU_ENABLED, false),
        )
        camMacRandomizationEnabled = prefs.getBoolean(PREF_CAM_RANDOMIZE_MAC, true)
        camRandomizationIntervalMs = prefs
            .getInt(PREF_CAM_RANDOMIZATION_INTERVAL_MS, DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS)
            .coerceIn(MIN_CAM_RANDOMIZATION_INTERVAL_MS, MAX_CAM_RANDOMIZATION_INTERVAL_MS)
        camVehicleDimensions = VehicleDimensions(
            lengthDm = prefs.getInt(PREF_CAM_VEHICLE_LENGTH_DM, 0).takeIf { it > 0 },
            widthDm = prefs.getInt(PREF_CAM_VEHICLE_WIDTH_DM, 0).takeIf { it > 0 },
            trailer = VehicleDimensions.Trailer.fromCode(prefs.getInt(PREF_CAM_TRAILER, 0)),
        )
        // Never resume RF transmission merely because the process was recreated.
        camEnabled = false
    }

    private fun loadDiscoveredMacAddresses(): Set<String> =
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .getStringSet(PREF_DISCOVERED_MAC_ADDRESSES, emptySet())
            ?.filterTo(mutableSetOf()) { it.isNotBlank() }
            ?: emptySet()

    private fun storeDiscoveredMacAddresses() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putStringSet(PREF_DISCOVERED_MAC_ADDRESSES, discoveredMacAddresses.toSet())
            .apply()
    }

    /** Writes the discovery table to storage, but only while a packet changed something. */
    private fun persistStationsIfDue() {
        if (stationStore.generation == storedStationsGeneration) return
        persistStations()
    }

    /**
     * Writes the seen-address table on the maintenance tick rather than from the packet that noticed a
     * new station.
     *
     * The table is the whole history, so each write serialises all of it: done per station, that is a
     * growing copy on the thread whose job is to keep the transport drained, and it grows all day in a
     * deployment where receivers rotate their addresses. The counter the interface shows is untouched,
     * since it reads the set in memory, and the teardown path flushes what the tick has not reached.
     */
    private fun persistMacAddressesIfDue() {
        if (!macAddressesDirty) return
        macAddressesDirty = false
        storeDiscoveredMacAddresses()
    }

    private fun persistStations() {
        val json = stationStore.encode()
        storedStationsGeneration = stationStore.generation
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(PREF_DISCOVERED_STATIONS, json)
            .apply()
    }

    /**
     * Forgets every discovered station: the aggregated table, the stored copy, and the address set
     * behind the home screen counter. Packets received afterwards start the table again. Without
     * [includeRoadSideUnits] the road side units stay, because the map shows them from history.
     */
    private fun clearDiscoveredStations(includeRoadSideUnits: Boolean) {
        stationStore.clear(keepRoadSideUnits = !includeRoadSideUnits)
        val kept = stationStore.snapshot().stations.mapTo(HashSet()) { it.macAddress }
        discoveredMacAddresses.retainAll(kept)
        discoveredDevices = discoveredMacAddresses.size.toLong()
        stationsPublishForced = true
        persistStations()
        storeDiscoveredMacAddresses()
        macAddressesDirty = false
        status = status.copy(discoveredDevices = discoveredDevices)
        publishStatus("Discovery table cleared")
    }

    private fun loadMqttSettings() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        mqttEnabledByUser = prefs.getBoolean(PREF_MQTT_ENABLED, true)
        mqttMaxQueueLength = prefs.getInt(PREF_MQTT_MAX_QUEUE_LENGTH, DEFAULT_MQTT_MAX_QUEUE_LENGTH).coerceAtLeast(1)
        mqttMaxQueueAgeMs = prefs.getLong(PREF_MQTT_MAX_QUEUE_AGE_MS, DEFAULT_MQTT_MAX_QUEUE_AGE_MS).coerceAtLeast(0L)
    }

    private fun updateMqttQueueSettings(maxQueueLength: Int, maxQueueAgeMs: Long) {
        mqttMaxQueueLength = maxQueueLength.coerceAtLeast(1)
        mqttMaxQueueAgeMs = maxQueueAgeMs.coerceAtLeast(0L)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putInt(PREF_MQTT_MAX_QUEUE_LENGTH, mqttMaxQueueLength)
            .putLong(PREF_MQTT_MAX_QUEUE_AGE_MS, mqttMaxQueueAgeMs)
            .apply()
    }

    private fun hasTxApproval(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_TX_APPROVED, false)

    private fun registerReceiverCompat(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter, null, handler)
        }
    }

    private companion object {
        /** Minimum time between status broadcasts that include the station table. */
        private const val STATIONS_PUBLISH_INTERVAL_MS = 1_000L

        private const val CHANNEL_ID = "cits_bridge"
        private const val STATION_DISCOVERY_CHANNEL_ID = "cits_station_discovery"
        private const val LEGACY_DEVICE_DISCOVERY_CHANNEL_ID = "cits_device_discovery"
        private const val NOTIFICATION_ID = 2301
        private const val STATION_NOTIFICATION_ID_BASE = 2400
        /** How long an automatic capture waits for a receiver that was pulled out before it ends. */
        private const val AUTO_UNPLUG_STOP_MS = 10_000L
        /** Distinct from the activity's permission prompt codes 20..22. */
        private const val USB_PERMISSION_REQUEST_CODE = 23
        private const val MAX_LOCATION_AGE_MS = 5_000L
        private const val MAX_SREM_ETA_MS = 60_000L
        private const val PENDING_SREM_MAX_AGE_MS = 60_000L
        private const val MAINTENANCE_INTERVAL_MS = 2_000L
        private const val PACKET_STATUS_INTERVAL_MS = 100L
        /** How often a persistently full TX queue may repeat itself in a status broadcast. */
        private const val TX_QUEUE_FULL_STATUS_INTERVAL_MS = 1_000L
        private const val LIVE_MAP_SNAPSHOT_INTERVAL_MS = 1_000L
        private const val ESPRESSIF_VENDOR_ID = 0x303A
    }

    private data class PendingTx(val packet: ByteArray, val kind: TxKind, val sremRequestId: Int?)
    private data class PendingSremRequest(
        val requestId: Int,
        val sequenceNumber: Int,
        val stationId: Long,
        val region: Int?,
        val intersectionId: Int,
        val inboundLaneId: Int,
        val outboundLaneId: Int,
        val sentAtMs: Long,
    ) {
        fun matches(ssem: SsemStatus, requireLaneMatch: Boolean): Boolean {
            if (ssem.requesterStationId != null && ssem.requesterStationId != stationId) return false
            if (ssem.requestId != null && ssem.requestId != requestId) return false
            if (ssem.requestSequenceNumber != null && ssem.requestSequenceNumber != sequenceNumber) return false
            if (ssem.intersectionKey.id != intersectionId) return false
            if (ssem.intersectionKey.region != null && region != null && ssem.intersectionKey.region != region) return false
            if (requireLaneMatch || ssem.inboundLaneId != null) {
                if (ssem.inboundLaneId != null && ssem.inboundLaneId != inboundLaneId) return false
            }
            if (requireLaneMatch || ssem.outboundLaneId != null) {
                if (ssem.outboundLaneId != null && ssem.outboundLaneId != outboundLaneId) return false
            }
            return true
        }
    }

    private enum class TxKind {
        Cam,
        Srem,
    }
}
