package org.opentrafficmap.citstogo.engine

import android.app.PendingIntent
import android.app.Service
import android.content.ContextWrapper
import android.content.Context.MODE_PRIVATE
import android.content.Context.USB_SERVICE
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import org.opentrafficmap.citstogo.util.sourceLabel
import org.opentrafficmap.citstogo.util.brokerLabel
import org.opentrafficmap.citstogo.util.recordingLabel
import org.opentrafficmap.citstogo.bridge.*
import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_USB_PERMISSION
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREFS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_NODE_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_URI
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_URI
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_MAX_QUEUE_LENGTH
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_MQTT_MAX_QUEUE_AGE_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_DISCOVERED_MAC_ADDRESSES
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_DISCOVERED_STATIONS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_CAM_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_TX_APPROVED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.PREF_NOTIFY_STATION_DISCOVERY
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_MAX_QUEUE_LENGTH
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_MAX_QUEUE_AGE_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.INTERSECTION_MAX_AGE_MS
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.net.Uri
import android.provider.DocumentsContract
import org.opentrafficmap.citstogo.BuildConfig
import org.opentrafficmap.citstogo.cam.ItsG5FrameBuilder
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.protocol.CitsPacket
import org.opentrafficmap.citstogo.protocol.CtgFrameEncoder
import org.opentrafficmap.citstogo.protocol.CtgInboundFrame
import org.opentrafficmap.citstogo.protocol.FirmwareStatistics
import org.opentrafficmap.citstogo.util.parcelableExtra
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

internal class SessionEngine(
    private val host: Service,
    private val handler: Handler,
    private val repository: AndroidSessionRepository,
) : ContextWrapper(host.applicationContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var latestStartId = 0
    private var destroyed = false
    private val resources = ForegroundResources(host)
    private val sources = SourceLifecycle()
    private var nextSessionId = 0L
    private val activeSession: SourceSession?
        get() = when (val source = sources.state.value) {
            is SourceState.Live -> connection?.session?.takeIf { (source.link as? LinkState.Connected)?.attempt == it.id }
            is SourceState.Replay -> replay?.session?.takeIf { source.replaying && it.id == source.generation }
            SourceState.Idle -> null
        }
    private var connection: ConnectionNode? = null
    private var replay: ReplayNode? = null
    private var recorder: RecorderNode? = null
    private val finalizingRecorders = linkedSetOf<RecorderNode>()
    private var completedRecorderState = RecorderState()
    private var publisher: MqttPublisherNode? = null
    private var publisherStartupError: String? = null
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
    private val cam: CamController = CamController(this, handler, getSharedPreferences(PREFS, MODE_PRIVATE),
        connected = { sources.state.value.connected }, hasTxApproval = ::hasTxApproval,
        updateForeground = { reconcileHost() }, transmit = { queueTransmit(it, TxKind.Cam) },
        publishStatus = ::publishStatus, reportError = ::reportError)
    private val camEnabled get() = cam.enabled
    private val serial: CtgByteTransport? get() = connection?.connectedTransport
    private val replayWanted: Boolean get() = sources.state.value.replaying

    private val connectionWanted get() = sources.live != null
    private val connectionMode get() = sources.live?.intent?.mode ?: ConnectionMode.USB
    private var forwarding = ForwardingPolicy.Disabled
    private var mqttEnabledByUser = true
    private var selectedDeviceName: String? = null
    /** Device the service has already shown the USB permission prompt for in this connection. */
    private var permissionRequestedDeviceName: String? = null
    /** Whether the running connection came from a plug-in rather than from the Start button. */
    private val autoStartedConnection get() = sources.live?.intent?.automatic == true
    /** Ends an automatic capture whose receiver went away for good. See [scheduleAutoUnplugStop]. */
    private val autoUnplugStop = Runnable {
        if (sources.state.value.shouldStopAfterUnplug) stopEverything(AutoRecording.UNPLUGGED_NOTICE)
    }
    private var mqttUri = ""
    private var nodeId = ""
    private var mqttMaxQueueLength = DEFAULT_MQTT_MAX_QUEUE_LENGTH
    private var mqttMaxQueueAgeMs = DEFAULT_MQTT_MAX_QUEUE_AGE_MS
    private var lastPacketStatusElapsedMs = 0L
    /** When the last "TX queue is full" status went out; see [TX_QUEUE_FULL_STATUS_INTERVAL_MS]. */
    private var lastTxQueueFullStatusElapsedMs = 0L
    private var nextTxRequestId = 1L
    private val srem: SremController = SremController(
        connected = { sources.state.value.connected }, hasTxApproval = ::hasTxApproval,
        stationId = { cam.identity.stationId }, encode = { ItsG5FrameBuilder.sremFrame(cam.identity, it, cam.sequenceCounters) },
        transmit = { packet, id -> queueTransmit(packet, TxKind.Srem, id) }, lastError = { lastError },
        publishStatus = ::publishStatus, reportError = ::reportError,
    )
    private val pendingTx = mutableMapOf<Long, PendingTx>()
    private val intersectionStore = IntersectionStoreNode()
    private var intersectionSnapshots: List<IntersectionSnapshot> = emptyList()
    private val liveMapStore = MapStoreNode()
    private var lastLiveMapSnapshotElapsedMs = 0L

    private var lastError = ""
    private var lastTxSummary = ""
    private var lastPacketSummary = ""
    private var firmwareStatistics: FirmwareStatistics? = null
    private var recorderObserver: Job? = null

    private fun reportError(message: String) {
        lastError = message
        publishStatus(message)
    }

    /** Wake the coordinator for lifecycle transitions; never post one task per packet counter. */
    private fun observePhase(phase: StateFlow<*>, ownsNode: () -> Boolean): Job = scope.launch {
        phase.collect { handler.post { if (!destroyed && ownsNode()) publishStatus(null) } }
    }
    private var replayPackets = 0L
    private var discoveredDevices = 0L
    private var protocolErrors = 0L
    private var txRequested = 0L
    private var txSuccessful = 0L
    private var txFailed = 0L
    private var camSent = 0L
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
                    val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    if (sources.live?.link == LinkState.WaitingForPermission &&
                        connectionMode == ConnectionMode.USB && device?.deviceName == selectedDeviceName
                    ) scheduleConnectionReconnect(0)
                }
            }
        }
    }

    private val maintenance = object : Runnable {
        override fun run() {
            if (destroyed) return
            persistStationsIfDue()
            persistMacAddressesIfDue()
            srem.prunePendingSremRequests()
            publishStatus(null)
            resources.updateNotification(::notificationSummary)
            handler.postDelayed(this, MAINTENANCE_INTERVAL_MS)
        }
    }

    fun initialize() {
        repository.attach(this)
        usbManager = getSystemService(USB_SERVICE) as UsbManager
        try {
            val node = MqttPublisherNode(scope, openAndroidMqttSpool(this), BuildConfig.VERSION_NAME, SystemClock::elapsedRealtime)
            publisher = node
            observePhase(node.broker) { publisher === node }
        } catch (e: Exception) {
            publisherStartupError = "MQTT spool unavailable: ${e.message ?: e.javaClass.simpleName}"
            logger.log(java.util.logging.Level.WARNING, publisherStartupError, e)
        }
        nodeId = loadOrCreateNodeId()
        cam.initialize()
        observePhase(cam.phase) { true }
        loadMqttSettings()
        discoveredMacAddresses.addAll(loadDiscoveredMacAddresses())
        discoveredDevices = discoveredMacAddresses.size.toLong()
        stationStore.restore(getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_DISCOVERED_STATIONS, null))
        stationStore.seedMacAddresses(discoveredMacAddresses)
        storedStationsGeneration = stationStore.generation
        resources.createChannels()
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
        cam.close()
        runCatching { publisher?.close() }
        scope.cancel()
        resources.releaseWakeLock()
        val message = "Session engine initialization failed: ${error.message ?: error.javaClass.simpleName}"
        val previous = repository.state.value
        repository.publish(this, previous.copy(runtime = previous.runtime.copy(lastError = message), logLine = message))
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
                is SessionCommand.ConfigureCam -> cam.configure(command.enabled, command.stationType, command.intervalMs,
                    command.randomize, command.randomizationIntervalMs, command.dimensions)
                is SessionCommand.SendSrem -> srem.send(command)
                SessionCommand.RevokeTxApproval -> revokeTxApproval()
            }
        } catch (e: Exception) {
            if (command is SessionCommand.Start || command is SessionCommand.Replay) stopBridge()
            lastError = "Session command failed: ${e.message ?: e.javaClass.simpleName}"
            publishStatus(lastError)
        }
        reassessLifetime()
    }

    /** Also invoked after asynchronous source completion or sink failure. */
    private fun reassessLifetime() {
        if (destroyed) return
        val policy = hostPolicy()
        try {
            resources.apply(policy, ::notificationSummary)
        } catch (e: RuntimeException) {
            resources.releaseWakeLock()
            resources.clear()
            reportError("Could not update foreground service: ${e.message ?: e.javaClass.simpleName}")
        }
        if (!policy.keepService) {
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
    fun taskRemoved() { if (!destroyed) stopEverything() }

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
        runCatching { unregisterReceiver(usbReceiver) }
        cam.close()
        try {
            if (connectionWanted || replayWanted || camEnabled || recorder != null) stopBridge()
            finalizingRecorders.lastOrNull()?.let { old ->
                old.close()
                completedRecorderState = old.state()
                finalizingRecorders.clear()
            }
            runCatching { persistStations(); persistMacAddressesIfDue() }
                .onFailure { logger.log(java.util.logging.Level.WARNING, "Could not persist discovery state", it) }
            runCatching { publisher?.close() }
            publishStatus(null)
        } finally {
            scope.cancel()
            resources.releaseWakeLock()
            resources.clear()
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
        sources.start(CaptureIntent(requestedConnectionMode, autoStarted))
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
        applyMqttEnablement()
        // The foreground claim belongs to the work, not to the moment the service object happened to
        // be created. Teardown now drops it explicitly, so a start that arrives while an earlier stop
        // is still being torn down would otherwise run a capture with no notification and none of the
        // priority one.
        // An unplugged USB receiver has no connectedDevice foreground prerequisite yet.
        reconcileHost()
        repository.takeArmedRecording()?.let(::startPcap)
        ensureMaintenanceRunning()
        openConnection()
        if (autoStartedConnection && connectionMode == ConnectionMode.USB && connection == null &&
            findDevice(selectedDeviceName) == null
        ) scheduleAutoUnplugStop()
        publishStatus(if (forwarding != ForwardingPolicy.Disabled && publisher != null) "Capture started" else "Capture started without MQTT")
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
                forwarding != ForwardingPolicy.Disabled -> publisherStartupError ?: "MQTT enabled"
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
        configurePublisher(if (mqttForwardingEnabled(mqttEnabledByUser, mqttUri)) ForwardingPolicy.Live else ForwardingPolicy.Disabled)
    }

    private fun configurePublisher(policy: ForwardingPolicy) {
        forwarding = policy
        val config = if (policy == ForwardingPolicy.Disabled) null else MqttConfiguration(mqttUri, nodeId, mqttMaxQueueLength, mqttMaxQueueAgeMs)
        if (config == null) graph.setPublisher(null)
        publisher?.configure(config)
        if (config != null) graph.setPublisher(publisher)
    }

    private fun stopBridge() {
        sources.stop()
        handler.removeCallbacks(autoUnplugStop)
        handler.removeCallbacks(reconnect)
        closeSerial(null)
        stopReplay(log = false)
        graph.deactivate()
        if (camEnabled) cam.stop()
        configurePublisher(ForwardingPolicy.Disabled)
        resources.releaseWakeLock()
        resources.clear()
        stopPcap(log = false)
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
            sources.waiting(LinkState.WaitingForDevice)
            publishStatus(null)
            scheduleConnectionReconnect(2_000)
            return
        }
        selectedDeviceName = device.deviceName
        if (!usbManager.hasPermission(device)) {
            sources.waiting(LinkState.WaitingForPermission)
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
            sources.waiting(LinkState.WaitingForPermission)
            lastError = "Grant Bluetooth permission in the app"
            publishStatus(lastError)
            scheduleConnectionReconnect(2_000)
            return
        }
        startConnectionNode(FrameSource.BLUETOOTH, { BleGattSerial(this) }, { (it as BleGattSerial).connect() })
    }

    private fun startConnectionNode(source: FrameSource, factory: () -> CtgByteTransport, opener: (CtgByteTransport) -> Unit) {
        val token = SourceSession(++nextSessionId, source)
        sources.opening(token.id)
        lastError = ""
        val node = ConnectionNode(scope, token, factory, opener, SystemClock::elapsedRealtime, System::currentTimeMillis,
            onReady = { owner -> handler.post {
                if (destroyed || connection !== owner) {
                    owner.close()
                    return@post
                }
                try {
                    val transport = checkNotNull(owner.connectedTransport)
                    if (!sources.connected(token.id, transport.description())) return@post
                    graph.activate(token)
                    reconcileHost()
                    handler.removeCallbacks(autoUnplugStop)
                    lastError = ""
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
            sources.waiting(LinkState.WaitingForDevice)
            graph.deactivate()
            observationMailbox.discard()
        }
        if (old != null) srem.cancel("SREM canceled: connection lost")
        old?.close()
        if (old != null && camEnabled) cam.stop()
        resources.releaseWakeLock()
        if (resources.work == ForegroundWork.LocationAndDevice) {
            runCatching { reconcileHost() }.onFailure { resources.clear() }
        }
        firmwareStatistics = null
        if (pendingTx.isNotEmpty()) {
            txFailed += pendingTx.size
            pendingTx.clear()
        }
        if (message != null) {
            sources.waiting(LinkState.WaitingForDevice)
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
        firmwareStatistics = statistics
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
        observation.its?.let(srem::observe)
        lastPacketSummary = observation.summary
        if (shouldPublishPacketStatus()) publishStatus("Packet ${observation.summary}")
    }

    private fun startReplay(command: SessionCommand.Replay) {
        if (command.uri.isBlank()) {
            lastError = "PCAP source missing"
            publishStatus(lastError)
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
        configurePublisher(if (command.publish && mqttForwardingEnabled(true, mqttUri)) ForwardingPolicy.Replay else ForwardingPolicy.Disabled)
        val token = SourceSession(++nextSessionId, FrameSource.PCAP)
        val node = ReplayNode(scope, token,
            open = { requireNotNull(contentResolver.openInputStream(Uri.parse(command.uri))) { "Could not open PCAP" } },
            elapsedUs = { SystemClock.elapsedRealtimeNanos() / 1000 }, wallMs = System::currentTimeMillis,
            emit = { graph.emit(it) }, finished = { owner, error -> handler.post {
                if (replay === owner && !destroyed) finishReplay(error)
            } }, opened = { owner -> handler.post {
                if (!destroyed && replay === owner && sources.replayPhase(owner.session.id, ReplayPhase.Playing)) publishStatus(null)
            } })
        sources.replay(token.id)
        replay = node
        graph.activate(token, recordReplay = command.record, publishReplay = command.publish)
        reconcileHost()
        if (command.record) repository.takeArmedRecording()?.let(::startPcap)
        ensureMaintenanceRunning()
        lastError = ""
        publishStatus("PCAP replay started")
        node.start()
    }

    private fun finishReplay(error: Exception?) {
        // The producer has completed; process every accepted observation before terminal state.
        drainObservationBatch(Int.MAX_VALUE.coerceAtMost(4096))
        val generation = replay?.session?.id ?: return
        if (!sources.replayPhase(generation, if (error == null) ReplayPhase.Complete else ReplayPhase.Failed)) return
        stopReplay(log = false)
        stopPcap(log = false)
        lastError = error?.let { "PCAP replay failed: ${it.message}" }.orEmpty()
        lastLiveMapSnapshotElapsedMs = 0L
        publishStatus(if (error == null) "PCAP replay complete" else lastError)
        reassessLifetime()
    }

    private fun stopReplay(log: Boolean) {
        val old = replay ?: return
        replayPackets = graph.stats().replayed
        if (replayWanted) sources.stop()
        replay = null
        graph.deactivate()
        observationMailbox.discard()
        old.close()
        configurePublisher(ForwardingPolicy.Disabled)
        reconcileHost()
        if (log) {
            stopPcap(log = false)
            publishStatus("PCAP replay stopped")
        }
    }

    private inline fun consumeObservation(node: String, consume: () -> Unit) {
        try { consume() }
        catch (e: Exception) { handleProtocolError("$node store failed: ${e.message}") }
    }

    private fun queueTransmit(packet: ByteArray, kind: TxKind, sremRequestId: Int? = null): Boolean {
        if (!hasTxApproval()) {
            txFailed += 1
            lastError = "TX approval is required before transmitting"
            publishStatus(lastError)
            return false
        }
        if (packet.isEmpty() || packet.size > CtgFrameEncoder.MAX_PACKET_BYTES) {
            txFailed += 1
            lastError = "TX packet size ${packet.size} is outside 1..${CtgFrameEncoder.MAX_PACKET_BYTES}"
            publishStatus(lastError)
            return false
        }
        if (!sources.state.value.connected) {
            txFailed += 1
            lastError = "TX requires a connected USB device"
            publishStatus(lastError)
            return false
        }
        val requestId = nextTxRequestId++ and 0xffff_ffffL
        val packetCopy = packet.copyOf()
        val envelope = TxEnvelope(requestId, packetCopy)
        pendingTx[requestId] = PendingTx(packetCopy, kind, sremRequestId)
        if (connection?.transmit(envelope) != true) {
            pendingTx.remove(requestId)
            txFailed += 1
            lastError = "Android TX queue is full"
            // Whatever filled the queue, a refusal repeats itself at most once a second from here. A
            // CAM stress interval asks for far more transmits than the radio takes, and each refusal
            // used to answer with its own status broadcast — a thousand a second, each rebuilding and
            // logging the whole status, drowning the very screen it is meant to inform. The count and
            // lastError still say it every time, the broadcast only once a second.
            val nowElapsedMs = SystemClock.elapsedRealtime()
            if (nowElapsedMs - lastTxQueueFullStatusElapsedMs >= TX_QUEUE_FULL_STATUS_INTERVAL_MS) {
                lastTxQueueFullStatusElapsedMs = nowElapsedMs
                publishStatus(lastError)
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
        sremRequestId?.let { srem.txResult(it, result.successful) }
        val summary = "#${result.requestId} ${result.packetLength}B " +
            if (result.successful) "sent" else "failed (ESP 0x${result.status.toString(16)})"
        if (result.successful) {
            txSuccessful += 1
            if (isCam) camSent += 1

            val payload = result.packet ?: pending.packet
            activeSession?.let { session ->
                val now = System.currentTimeMillis()
                graph.emit(EngineFrame(session, CitsPacket(result.requestId, now * 1000, 0, 0, 0, 0, 0,
                    payload.size, payload.size, payload), now, FrameDirection.TRANSMITTED))
            }
        } else {
            txFailed += 1

        }
        lastTxSummary = summary
        lastError = if (result.successful) "" else summary
        publishStatus("TX $summary")
    }

    private fun revokeTxApproval() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_TX_APPROVED, false)
            .apply()
        cam.stop()
        srem.cancel("SREM canceled: approval revoked")
        connection?.clearTx()
        if (pendingTx.isNotEmpty()) {
            txFailed += pendingTx.size
            pendingTx.clear()
        }
        lastTxSummary = ""
        lastError = ""
        runCatching { reconcileHost() }.onFailure { resources.clear() }
        publishStatus("TX approval revoked")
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
            lastError = "PCAP destination missing"
            publishStatus(lastError)
            return
        }
        stopPcap(log = false)
        if (!connectionWanted && !replayWanted) {
            repository.armRecording(uriString)
            completedRecorderState = RecorderState()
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
                lastError = error
                publishStatus(error)
                reassessLifetime()
            }
        } }, previousFinalization = finalizingRecorders.lastOrNull()?.finish())
        recorder = node
        recorderObserver = observePhase(node.phase) { recorder === node }
        completedRecorderState = RecorderState()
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
        recorderObserver?.cancel()
        recorderObserver = null
        recorder = null
        finalizingRecorders.add(old)
        old.finish().invokeOnCompletion {
            handler.post {
                if (destroyed || !finalizingRecorders.remove(old)) return@post
                if (recorder == null && finalizingRecorders.isEmpty() && repository.armedRecordingUri == null) {
                    completedRecorderState = old.state()
                    val message = completedRecorderState.error ?: "PCAP recording stopped".takeIf { log }
                    publishStatus(message)
                } else publishStatus(null)
                reassessLifetime()
            }
        }
        if (log) publishStatus(null)
    }

    private fun handleProtocolError(message: String) {
        protocolErrors += 1
        lastError = "Protocol: $message"
        if (protocolErrors % 10L == 1L) publishStatus(lastError)
    }

    private fun handleSerialError(owner: ConnectionNode, error: Exception) {
        if (destroyed || connection !== owner) return
        logger.log(java.util.logging.Level.WARNING, "${connectionMode.label} transport failed", error)
        closeSerial(null)
        lastError = "Connection failed: ${error.message}"
        sources.waiting(LinkState.Retry(lastError))
        publishStatus(lastError)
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
                logger.log(if (log == lastError) java.util.logging.Level.SEVERE else java.util.logging.Level.INFO, log)
            }
        }
        refreshIntersectionSnapshots()
        val mqtt = publisher?.state() ?: PublisherState(error = publisherStartupError)
        val graphState = graph.stats()
        val runtime = SessionRuntime(
            source = sources.state.value,
            recording = recordingState(),
            publisher = mqtt.copy(forwarding = forwarding),
            capture = CaptureMetrics(
                packets = graphState.received, replayPackets = if (replayWanted) graphState.replayed else replayPackets,
                truncated = graphState.truncated, transportDropped = graphState.gaps,
                observationDropped = observationMailbox.dropped(), protocolErrors = protocolErrors,
                discoveredDevices = discoveredDevices, firmwareStatistics = firmwareStatistics,
                bleDebugParameters = (serial as? BleGattSerial)?.debugParameters(),
                intersectionDiagnostics = intersectionStore.diagnostics(), lastPacketSummary = lastPacketSummary,
            ),
            tx = TransmissionState(txRequested, txSuccessful, txFailed, cam.phase.value, camSent, lastTxSummary),
            srem = srem.state.value, lastError = lastError, nodeId = nodeId,
        )
        if (shouldPublishStations()) cachedStations = stationStore.snapshot()
        if (liveMapSnapshotDue()) cachedMap = liveMapStore.snapshot(System.currentTimeMillis())
        repository.publish(this, SessionSnapshot(runtime, cachedStations, intersectionSnapshots, cachedMap, lastLog))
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

    private fun sendStationDiscoveryNotification(macAddress: String) {
        if (!sources.state.value.active) return
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_NOTIFY_STATION_DISCOVERY, true)) return
        resources.stationDiscovered(macAddress)
    }

    private fun hasConnectedDevicePrerequisite(): Boolean = when (connectionMode) {
        ConnectionMode.USB -> findDevice(selectedDeviceName)?.let { usbManager.hasPermission(it) } == true
        ConnectionMode.BLUETOOTH -> Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
             checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED)
    }

    private fun notificationSummary(): String {
        return listOfNotNull(
            sourceLabel(sources.state.value), brokerLabel(publisher?.broker?.value?.phase ?: BrokerPhase.Disabled),
            recordingLabel(recordingState()), "CAM active".takeIf { camEnabled },
        ).joinToString(" | ")
    }

    private fun recordingState() = RecordingState(
        armed = repository.armedRecordingUri != null,
        currentWriter = recorder?.state(),
        finalizingWriters = finalizingRecorders.map { it.state() },
        lastResult = completedRecorderState,
    )

    private fun hostPolicy(): HostPolicy {
        val source = sources.state.value
        // An established connected-device service can wait for re-enumeration without a wake lock.
        val eligible = connectionWanted && (resources.work == ForegroundWork.ConnectedDevice || hasConnectedDevicePrerequisite())
        return HostPolicy.forSession(source, eligible, camEnabled, recorder != null || finalizingRecorders.isNotEmpty())
    }

    private fun reconcileHost() = resources.apply(hostPolicy(), ::notificationSummary)

    /**
     * Ends everything the bridge can own and leaves no trace of it.
     *
     * The Stop action, a task the user swiped away, a receiver unplugged for good, and a command that
     * started no work all funnel here, so that "stopped" has exactly one meaning: no capture, no
     * replay, no CAM, no broker session, no wake lock, no timer left armed, and nothing in the
     * notification shade. It is safe to call twice, which is what a Stop followed by onDestroy needs.
     */
    private fun stopEverything(message: String = "Capture stopped") {
        handler.removeCallbacks(maintenance)
        handler.removeCallbacks(reconnect)
        handler.removeCallbacks(autoUnplugStop)
        stopBridge()
        publishStatus(message)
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

    private fun loadOrCreateNodeId(): String {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        prefs.getString(PREF_NODE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val bytes = ByteArray(6)
        SecureRandom().nextBytes(bytes)
        val generated = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(PREF_NODE_ID, generated).apply()
        return generated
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

        /** How long an automatic capture waits for a receiver that was pulled out before it ends. */
        private const val AUTO_UNPLUG_STOP_MS = 10_000L
        /** Distinct from the activity's permission prompt codes 20..22. */
        private const val USB_PERMISSION_REQUEST_CODE = 23
        private const val MAINTENANCE_INTERVAL_MS = 2_000L
        private const val PACKET_STATUS_INTERVAL_MS = 100L
        /** How often a persistently full TX queue may repeat itself in a status broadcast. */
        private const val TX_QUEUE_FULL_STATUS_INTERVAL_MS = 1_000L
        private const val LIVE_MAP_SNAPSHOT_INTERVAL_MS = 1_000L
        private const val ESPRESSIF_VENDOR_ID = 0x303A
    }

    private data class PendingTx(val packet: ByteArray, val kind: TxKind, val sremRequestId: Int?)
    private enum class TxKind {
        Cam,
        Srem,
    }
}
