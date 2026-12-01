package org.opentrafficmap.citstogo.bridge

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import org.opentrafficmap.citstogo.CitsApplication
import org.opentrafficmap.citstogo.cam.CamInterval
import org.opentrafficmap.citstogo.data.SessionIntentCodec
import org.opentrafficmap.citstogo.engine.SessionEngine

/** Android lifecycle adapter; all session work and mutable state belong to SessionEngine. */
class CitsBridgeService : Service() {
    private lateinit var engine: SessionEngine
    private lateinit var handler: Handler

    override fun onCreate() {
        super.onCreate()
        handler = Handler(runtime.looper)
        engine = SessionEngine(this, handler, (application as CitsApplication).sessions)
        handler.post {
            try { engine.initialize() } catch (e: Exception) { engine.initializationFailed(e) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = SessionIntentCodec.decode(intent)
        handler.post { engine.handle(command, startId) }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android's dataSync timeout requires a prompt service stop, even during slow document I/O.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { handler.post { engine.taskRemoved() } }
    override fun onDestroy() {
        handler.post { engine.destroy() }
        super.onDestroy()
    }

    companion object {
        // A new service may be created while its predecessor is finalizing a file/spool. Keeping
        // their coordinator tasks on the same Looper orders old cleanup before new initialization.
        private val runtime by lazy { HandlerThread("cits-session-engine").apply { start() } }
        const val ACTION_START = "org.opentrafficmap.citstogo.action.START"
        const val ACTION_AUTO_START = "org.opentrafficmap.citstogo.action.AUTO_START"
        const val ACTION_STOP = "org.opentrafficmap.citstogo.action.STOP"
        const val ACTION_START_PCAP = "org.opentrafficmap.citstogo.action.START_PCAP"
        const val ACTION_STOP_PCAP = "org.opentrafficmap.citstogo.action.STOP_PCAP"
        const val ACTION_START_REPLAY = "org.opentrafficmap.citstogo.action.START_REPLAY"
        const val ACTION_STOP_REPLAY = "org.opentrafficmap.citstogo.action.STOP_REPLAY"
        const val ACTION_SET_MQTT_ENABLED = "org.opentrafficmap.citstogo.action.SET_MQTT_ENABLED"
        const val ACTION_REQUEST_STATUS = "org.opentrafficmap.citstogo.action.REQUEST_STATUS"
        const val ACTION_RECONNECT = "org.opentrafficmap.citstogo.action.RECONNECT"
        const val ACTION_CONFIGURE_CAM = "org.opentrafficmap.citstogo.action.CONFIGURE_CAM"
        const val ACTION_SEND_SREM = "org.opentrafficmap.citstogo.action.SEND_SREM"
        const val ACTION_REVOKE_TX_APPROVAL = "org.opentrafficmap.citstogo.action.REVOKE_TX_APPROVAL"
        const val ACTION_CLEAR_DISCOVERED_STATIONS = "org.opentrafficmap.citstogo.action.CLEAR_DISCOVERED_STATIONS"
        const val ACTION_STATUS = "org.opentrafficmap.citstogo.action.STATUS"
        const val ACTION_USB_PERMISSION = "org.opentrafficmap.citstogo.action.USB_PERMISSION"

        const val EXTRA_CONNECTION_MODE = "connectionMode"
        const val EXTRA_DEVICE_NAME = "deviceName"
        const val EXTRA_MQTT_URI = "mqttUri"
        const val EXTRA_MQTT_ENABLED = "mqttEnabled"
        const val EXTRA_NODE_ID = "nodeId"
        const val EXTRA_MQTT_MAX_QUEUE_LENGTH = "mqttMaxQueueLength"
        const val EXTRA_MQTT_MAX_QUEUE_AGE_MS = "mqttMaxQueueAgeMs"
        const val EXTRA_PCAP_URI = "pcapUri"
        /** Folder of a tree URI an automatic recording names its file in; blank when it records nowhere. */
        const val EXTRA_AUTO_PCAP_TREE_URI = "autoPcapTreeUri"
        const val EXTRA_RUNNING = "running"
        const val EXTRA_USB_STATE = "usbState"
        const val EXTRA_MQTT_STATE = "mqttState"
        const val EXTRA_PACKET_TOPIC = "packetTopic"
        const val EXTRA_PACKETS = "packets"
        const val EXTRA_MQTT_PUBLISHED = "mqttPublished"
        const val EXTRA_MQTT_QUEUED = "mqttQueued"
        const val EXTRA_MQTT_DROPPED = "mqttDropped"
        const val EXTRA_PCAP_RECORDING = "pcapRecording"
        const val EXTRA_PCAP_PACKETS = "pcapPackets"
        const val EXTRA_REPLAYING = "replaying"
        const val EXTRA_REPLAY_PACKETS = "replayPackets"
        const val EXTRA_DISCOVERED_DEVICES = "discoveredDevices"
        const val EXTRA_DISCOVERED_STATIONS = "discoveredStations"
        const val EXTRA_ROAD_SIDE_UNITS = "roadSideUnits"
        const val EXTRA_INCLUDE_ROAD_SIDE_UNITS = "includeRoadSideUnits"
        const val EXTRA_TRUNCATED = "truncated"
        const val EXTRA_TRANSPORT_DROPPED = "transportDropped"
        const val EXTRA_FIRMWARE_STATISTICS = "firmwareStatistics"
        const val EXTRA_BLE_DEBUG_PARAMETERS = "bleDebugParameters"
        const val EXTRA_INTERSECTION_DIAGNOSTICS = "intersectionDiagnostics"
        const val EXTRA_PROTOCOL_ERRORS = "protocolErrors"
        const val EXTRA_LAST_PACKET = "lastPacket"
        const val EXTRA_LAST_ERROR = "lastError"
        const val EXTRA_LOG = "log"
        const val EXTRA_TX_REQUESTED = "txRequested"
        const val EXTRA_TX_SUCCESSFUL = "txSuccessful"
        const val EXTRA_TX_FAILED = "txFailed"
        const val EXTRA_LAST_TX = "lastTx"
        const val EXTRA_CAM_ENABLED = "camEnabled"
        const val EXTRA_CAM_SENT = "camSent"
        const val EXTRA_CAM_STATION_TYPE = "camStationType"
        const val EXTRA_CAM_INTERVAL_MS = "camIntervalMs"
        const val EXTRA_CAM_RANDOMIZE_MAC = "camRandomizeMac"
        const val EXTRA_CAM_RANDOMIZATION_INTERVAL_MS = "camRandomizationIntervalMs"
        const val EXTRA_CAM_VEHICLE_LENGTH_DM = "camVehicleLengthDm"
        const val EXTRA_CAM_VEHICLE_WIDTH_DM = "camVehicleWidthDm"
        const val EXTRA_CAM_TRAILER = "camTrailer"
        const val EXTRA_SREM_STATE = "sremState"
        const val EXTRA_SREM_SUMMARY = "sremSummary"
        const val EXTRA_SREM_REQUEST_ID = "sremRequestId"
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
        const val EXTRA_SREM_UPDATED_AT_MS = "sremUpdatedAtMs"
        const val EXTRA_INTERSECTION_SNAPSHOT = "intersectionSnapshot"
        const val EXTRA_INTERSECTION_SNAPSHOTS = "intersectionSnapshots"
        const val EXTRA_LIVE_MAP_SNAPSHOT = "liveMapSnapshot"
        const val SREM_STATE_QUEUED = "queued"
        const val SREM_STATE_TRANSMITTED = "transmitted"
        const val SREM_STATE_ACKNOWLEDGED = "acknowledged"
        const val SREM_STATE_PROCESSING = "processing"
        const val SREM_STATE_WATCH_OTHER_TRAFFIC = "watchOtherTraffic"
        const val SREM_STATE_GRANTED = "granted"
        const val SREM_STATE_REJECTED = "rejected"
        const val SREM_STATE_UNKNOWN_RESPONSE = "unknownResponse"
        const val SREM_STATE_FAILED = "failed"

        const val PREFS = "cits_to_go"
        const val PREF_NODE_ID = "node_id"
        const val PREF_MQTT_URI = "mqtt_uri"
        const val PREF_MQTT_ENABLED = "mqtt_enabled"
        const val PREF_MQTT_MAX_QUEUE_LENGTH = "mqtt_max_queue_length"
        const val PREF_MQTT_MAX_QUEUE_AGE_MS = "mqtt_max_queue_age_ms"
        const val PREF_DISCOVERED_MAC_ADDRESSES = "discovered_mac_addresses"
        const val PREF_DISCOVERED_STATIONS = "discovered_stations"
        /** Settings owns it, the bridge reads it: it is what unlocks the CAM stress-test range. */
        const val PREF_DEBUG_MENU_ENABLED = "debug_menu_enabled"
        const val PREF_CAM_ENABLED = "cam_enabled"
        const val PREF_CAM_STATION_TYPE = "cam_station_type"
        const val PREF_CAM_INTERVAL_MS = "cam_interval_ms"
        const val PREF_CAM_RANDOMIZE_MAC = "cam_randomize_mac"
        const val PREF_CAM_RANDOMIZATION_INTERVAL_MS = "cam_randomization_interval_ms"
        const val PREF_CAM_VEHICLE_LENGTH_DM = "cam_vehicle_length_dm"
        const val PREF_CAM_VEHICLE_WIDTH_DM = "cam_vehicle_width_dm"
        const val PREF_CAM_TRAILER = "cam_trailer"
        const val PREF_CAM_STATION_ID = "cam_station_id"
        const val PREF_CAM_MAC = "cam_mac"
        const val PREF_SREM_PROFILE = "srem_profile"
        const val PREF_VEHICLE_TYPE = "vehicle_type"
        const val PREF_TX_APPROVED = "tx_approved"
        const val PREF_NOTIFY_STATION_DISCOVERY = "notify_station_discovery"
        const val PREF_NOTIFY_APP_UPDATE = "notify_app_update"
        const val DEFAULT_MQTT_URI = "mqtts://cits1.opentrafficmap.org"
        const val DEFAULT_MQTT_MAX_QUEUE_LENGTH = 100
        const val DEFAULT_MQTT_MAX_QUEUE_AGE_MS = 200L
        /** The standard CAM interval range; [CamInterval] holds the stress-test floor the debug menu unlocks. */
        const val DEFAULT_CAM_INTERVAL_MS = CamInterval.DEFAULT_MS
        const val MIN_CAM_INTERVAL_MS = CamInterval.STANDARD_MIN_MS
        const val MAX_CAM_INTERVAL_MS = CamInterval.MAX_MS
        const val DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS = 60_000
        const val MIN_CAM_RANDOMIZATION_INTERVAL_MS = 1_000
        const val MAX_CAM_RANDOMIZATION_INTERVAL_MS = 600_000
        const val INTERSECTION_MAX_AGE_MS = 30_000L

    }
}
