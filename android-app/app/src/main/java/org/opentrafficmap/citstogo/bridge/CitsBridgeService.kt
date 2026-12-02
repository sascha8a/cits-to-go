package org.opentrafficmap.citstogo.bridge

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.opentrafficmap.citstogo.CitsApplication
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionIntentCodec
import org.opentrafficmap.citstogo.engine.ForegroundResources
import org.opentrafficmap.citstogo.engine.SessionEngine
import org.opentrafficmap.citstogo.engine.SessionRunQueue

/** Android lifecycle adapter; all session work and mutable state belong to SessionEngine. */
class CitsBridgeService : Service() {
    private sealed interface Event {
        data class Command(val command: SessionCommand, val startId: Int) : Event
        data object TaskRemoved : Event
    }

    private val events = Channel<Event>(Channel.UNLIMITED)
    @Volatile private var stopping = false

    override fun onCreate() {
        super.onCreate()
        val handler = Handler(runtime.looper)
        val app = application as CitsApplication
        runs.launch(CoroutineScope(handler.asCoroutineDispatcher())) {
            if (stopping) return@launch
            val engine = SessionEngine(
                handler, app.sessions, app.settings, app.stationHistory, ForegroundResources(this),
                AndroidSessionTransports(app), AndroidPcapDocuments(app.contentResolver), AndroidCamLocation(app),
            )
            try {
                val (history, spool) = withContext(Dispatchers.IO) {
                    app.stationHistory.restore() to runCatching { openAndroidMqttSpool(app) }
                }
                if (stopping) {
                    withContext(Dispatchers.IO) { runCatching { spool.getOrNull()?.close() } }
                    return@launch
                }
                engine.initialize(history, spool)
            } catch (e: Exception) {
                engine.destroy(initializationError = e)
                return@launch
            }
            try {
                for (event in events) {
                    if (stopping) break
                    when (event) {
                        is Event.Command -> engine.handle(event.command, event.startId)
                        Event.TaskRemoved -> engine.taskRemoved()
                    }
                    yield() // Let node and platform events already on the Handler run between commands.
                }
            } finally {
                engine.destroy()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = SessionIntentCodec.decode(intent)
        events.trySend(Event.Command(command, startId))
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android's dataSync timeout requires a prompt service stop, even during slow document I/O.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { events.trySend(Event.TaskRemoved) }
    override fun onDestroy() {
        stopping = true
        events.close()
        super.onDestroy()
    }

    companion object {
        // Each run has its own Handler on the shared coordinator thread. The queue also orders
        // runs across suspension while an old service finishes its workers.
        private val runtime by lazy { HandlerThread("cits-session-engine").apply { start() } }
        private val runs = SessionRunQueue()
        const val ACTION_START = "org.opentrafficmap.citstogo.action.START"
        const val ACTION_AUTO_START = "org.opentrafficmap.citstogo.action.AUTO_START"
        const val ACTION_STOP = "org.opentrafficmap.citstogo.action.STOP"
        const val ACTION_START_PCAP = "org.opentrafficmap.citstogo.action.START_PCAP"
        const val ACTION_STOP_PCAP = "org.opentrafficmap.citstogo.action.STOP_PCAP"
        const val ACTION_START_REPLAY = "org.opentrafficmap.citstogo.action.START_REPLAY"
        const val ACTION_STOP_REPLAY = "org.opentrafficmap.citstogo.action.STOP_REPLAY"
        const val ACTION_REQUEST_STATUS = "org.opentrafficmap.citstogo.action.REQUEST_STATUS"
        const val ACTION_RECONNECT = "org.opentrafficmap.citstogo.action.RECONNECT"
        const val ACTION_CONFIGURE_CAM = "org.opentrafficmap.citstogo.action.CONFIGURE_CAM"
        const val ACTION_SEND_SREM = "org.opentrafficmap.citstogo.action.SEND_SREM"
        const val ACTION_REVOKE_TX_APPROVAL = "org.opentrafficmap.citstogo.action.REVOKE_TX_APPROVAL"
        const val ACTION_CLEAR_DISCOVERED_STATIONS = "org.opentrafficmap.citstogo.action.CLEAR_DISCOVERED_STATIONS"
        const val ACTION_USB_PERMISSION = "org.opentrafficmap.citstogo.action.USB_PERMISSION"

        const val EXTRA_CONNECTION_MODE = "connectionMode"
        const val EXTRA_DEVICE_NAME = "deviceName"
        const val EXTRA_PCAP_URI = "pcapUri"
        /** Folder of a tree URI an automatic recording names its file in; blank when it records nowhere. */
        const val EXTRA_AUTO_PCAP_TREE_URI = "autoPcapTreeUri"
        const val EXTRA_INCLUDE_ROAD_SIDE_UNITS = "includeRoadSideUnits"
        const val EXTRA_CAM_ENABLED = "camEnabled"
        const val EXTRA_CAM_STATION_TYPE = "camStationType"
        const val EXTRA_CAM_INTERVAL_MS = "camIntervalMs"
        const val EXTRA_CAM_RANDOMIZE_MAC = "camRandomizeMac"
        const val EXTRA_CAM_RANDOMIZATION_INTERVAL_MS = "camRandomizationIntervalMs"
        const val EXTRA_CAM_VEHICLE_LENGTH_DM = "camVehicleLengthDm"
        const val EXTRA_CAM_VEHICLE_WIDTH_DM = "camVehicleWidthDm"
        const val EXTRA_CAM_TRAILER = "camTrailer"
        const val EXTRA_SREM_REGION = "sremRegion"
        const val EXTRA_SREM_INTERSECTION_ID = "sremIntersectionId"
        const val EXTRA_SREM_INBOUND_LANE_ID = "sremInboundLaneId"
        const val EXTRA_SREM_OUTBOUND_LANE_ID = "sremOutboundLaneId"
        const val EXTRA_SREM_LATITUDE_E7 = "sremLatitudeE7"
        const val EXTRA_SREM_LONGITUDE_E7 = "sremLongitudeE7"
        const val EXTRA_SREM_POSITION_TIME_MS = "sremPositionTimeMs"
        const val EXTRA_SREM_PACKAGE_REQUEST_TIME_MS = "sremPackageRequestTimeMs"
        const val EXTRA_SREM_HEADING = "sremHeading"
        const val EXTRA_SREM_POSITION_ACCURATE = "sremPositionAccurate"
        const val EXTRA_SREM_PROFILE = "sremProfile"
        const val SREM_STATE_QUEUED = "queued"
        const val SREM_STATE_TRANSMITTED = "transmitted"
        const val SREM_STATE_ACKNOWLEDGED = "acknowledged"
        const val SREM_STATE_PROCESSING = "processing"
        const val SREM_STATE_WATCH_OTHER_TRAFFIC = "watchOtherTraffic"
        const val SREM_STATE_GRANTED = "granted"
        const val SREM_STATE_REJECTED = "rejected"
        const val SREM_STATE_UNKNOWN_RESPONSE = "unknownResponse"
        const val SREM_STATE_FAILED = "failed"

        const val INTERSECTION_MAX_AGE_MS = 30_000L

    }
}
