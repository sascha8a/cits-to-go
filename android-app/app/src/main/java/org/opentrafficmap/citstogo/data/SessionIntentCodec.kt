package org.opentrafficmap.citstogo.data

import android.content.Context
import android.content.Intent
import org.opentrafficmap.citstogo.bridge.CitsBridgeService
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_AUTO_START
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_CLEAR_DISCOVERED_STATIONS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_CONFIGURE_CAM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_RECONNECT
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_REQUEST_STATUS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_REVOKE_TX_APPROVAL
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_SEND_SREM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_SET_MQTT_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_START
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_START_PCAP
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_START_REPLAY
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_STOP
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_STOP_PCAP
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.ACTION_STOP_REPLAY
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_CAM_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_MAX_QUEUE_AGE_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.DEFAULT_MQTT_MAX_QUEUE_LENGTH
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_AUTO_PCAP_TREE_URI
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_RANDOMIZATION_INTERVAL_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_RANDOMIZE_MAC
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_STATION_TYPE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_TRAILER
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_VEHICLE_LENGTH_DM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CAM_VEHICLE_WIDTH_DM
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_CONNECTION_MODE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_DEVICE_NAME
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_INCLUDE_ROAD_SIDE_UNITS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_MQTT_ENABLED
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_MQTT_MAX_QUEUE_AGE_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_MQTT_MAX_QUEUE_LENGTH
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_MQTT_URI
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_NODE_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_PCAP_URI
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_HEADING
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_INBOUND_LANE_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_INTERSECTION_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_LATITUDE_E7
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_LONGITUDE_E7
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_OUTBOUND_LANE_ID
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_PACKAGE_REQUEST_TIME_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_POSITION_ACCURATE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_POSITION_TIME_MS
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_PROFILE
import org.opentrafficmap.citstogo.bridge.CitsBridgeService.Companion.EXTRA_SREM_REGION
import org.opentrafficmap.citstogo.bridge.ConnectionMode
import org.opentrafficmap.citstogo.cam.StationType
import org.opentrafficmap.citstogo.cam.VehicleDimensions

/** Android launch boundary only. No Intent or serialized feature data in the engine or ViewModels. */
internal object SessionIntentCodec {
    fun encode(context: Context, command: SessionCommand): Intent = Intent(context, CitsBridgeService::class.java).apply {
        when (command) {
            is SessionCommand.Start -> {
                action = if (command.automatic) ACTION_AUTO_START else ACTION_START
                putExtra(EXTRA_CONNECTION_MODE, command.mode.wireValue)
                putExtra(EXTRA_DEVICE_NAME, command.deviceName)
                putExtra(EXTRA_MQTT_URI, command.mqttUri)
                putExtra(EXTRA_NODE_ID, command.nodeId)
                putExtra(EXTRA_MQTT_MAX_QUEUE_LENGTH, command.maxQueueLength)
                putExtra(EXTRA_MQTT_MAX_QUEUE_AGE_MS, command.maxQueueAgeMs)
                putExtra(EXTRA_MQTT_ENABLED, command.mqttEnabled)
                putExtra(EXTRA_AUTO_PCAP_TREE_URI, command.autoRecordTree)
            }
            SessionCommand.Stop -> action = ACTION_STOP
            SessionCommand.Reconnect -> action = ACTION_RECONNECT
            SessionCommand.Refresh -> action = ACTION_REQUEST_STATUS
            is SessionCommand.SetMqttEnabled -> { action = ACTION_SET_MQTT_ENABLED; putExtra(EXTRA_MQTT_ENABLED, command.enabled) }
            is SessionCommand.Record -> { action = ACTION_START_PCAP; putExtra(EXTRA_PCAP_URI, command.uri) }
            SessionCommand.StopRecording -> action = ACTION_STOP_PCAP
            is SessionCommand.Replay -> {
                action = ACTION_START_REPLAY; putExtra(EXTRA_PCAP_URI, command.uri); putExtra(EXTRA_NODE_ID, command.nodeId)
                putExtra("recordReplay", command.record); putExtra("publishReplay", command.publish)
            }
            SessionCommand.StopReplay -> action = ACTION_STOP_REPLAY
            is SessionCommand.ClearStations -> { action = ACTION_CLEAR_DISCOVERED_STATIONS; putExtra(EXTRA_INCLUDE_ROAD_SIDE_UNITS, command.includeRoadSideUnits) }
            is SessionCommand.ConfigureCam -> {
                action = ACTION_CONFIGURE_CAM
                putExtra(EXTRA_CAM_ENABLED, command.enabled); putExtra(EXTRA_CAM_STATION_TYPE, command.stationType.code)
                putExtra(EXTRA_CAM_INTERVAL_MS, command.intervalMs); putExtra(EXTRA_CAM_RANDOMIZE_MAC, command.randomize)
                putExtra(EXTRA_CAM_RANDOMIZATION_INTERVAL_MS, command.randomizationIntervalMs)
                putExtra(EXTRA_CAM_VEHICLE_LENGTH_DM, command.dimensions.lengthDm ?: 0)
                putExtra(EXTRA_CAM_VEHICLE_WIDTH_DM, command.dimensions.widthDm ?: 0)
                putExtra(EXTRA_CAM_TRAILER, command.dimensions.trailer.code)
            }
            is SessionCommand.SendSrem -> {
                action = ACTION_SEND_SREM
                putExtra(EXTRA_SREM_REGION, command.region ?: -1); putExtra(EXTRA_SREM_INTERSECTION_ID, command.intersectionId)
                putExtra(EXTRA_SREM_INBOUND_LANE_ID, command.inboundLaneId); putExtra(EXTRA_SREM_OUTBOUND_LANE_ID, command.outboundLaneId)
                putExtra(EXTRA_SREM_LATITUDE_E7, command.latitudeE7); putExtra(EXTRA_SREM_LONGITUDE_E7, command.longitudeE7)
                putExtra(EXTRA_SREM_POSITION_TIME_MS, command.positionTimeMs); putExtra(EXTRA_SREM_PACKAGE_REQUEST_TIME_MS, command.packageRequestTimeMs)
                putExtra(EXTRA_SREM_HEADING, command.heading); putExtra(EXTRA_SREM_POSITION_ACCURATE, command.positionAccurate)
                putExtra(EXTRA_SREM_PROFILE, command.profileCode)
            }
            SessionCommand.RevokeTxApproval -> action = ACTION_REVOKE_TX_APPROVAL
        }
    }
    fun decode(intent: Intent?): SessionCommand {
        return with(intent ?: return SessionCommand.Refresh) {
        when (action) {
            ACTION_START, ACTION_AUTO_START -> SessionCommand.Start(
                ConnectionMode.fromWireValue(getStringExtra(EXTRA_CONNECTION_MODE)), getStringExtra(EXTRA_DEVICE_NAME),
                getStringExtra(EXTRA_MQTT_URI).orEmpty(), getStringExtra(EXTRA_NODE_ID).orEmpty(),
                getIntExtra(EXTRA_MQTT_MAX_QUEUE_LENGTH, DEFAULT_MQTT_MAX_QUEUE_LENGTH), getLongExtra(EXTRA_MQTT_MAX_QUEUE_AGE_MS, DEFAULT_MQTT_MAX_QUEUE_AGE_MS),
                getBooleanExtra(EXTRA_MQTT_ENABLED, true), action == ACTION_AUTO_START, getStringExtra(EXTRA_AUTO_PCAP_TREE_URI),
            )
            ACTION_STOP -> SessionCommand.Stop
            ACTION_RECONNECT -> SessionCommand.Reconnect
            ACTION_SET_MQTT_ENABLED -> SessionCommand.SetMqttEnabled(getBooleanExtra(EXTRA_MQTT_ENABLED, true))
            ACTION_START_PCAP -> SessionCommand.Record(getStringExtra(EXTRA_PCAP_URI).orEmpty())
            ACTION_STOP_PCAP -> SessionCommand.StopRecording
            ACTION_START_REPLAY -> SessionCommand.Replay(getStringExtra(EXTRA_PCAP_URI).orEmpty(), getStringExtra(EXTRA_NODE_ID).orEmpty(), getBooleanExtra("recordReplay", false), getBooleanExtra("publishReplay", false))
            ACTION_STOP_REPLAY -> SessionCommand.StopReplay
            ACTION_CLEAR_DISCOVERED_STATIONS -> SessionCommand.ClearStations(getBooleanExtra(EXTRA_INCLUDE_ROAD_SIDE_UNITS, true))
            ACTION_CONFIGURE_CAM -> SessionCommand.ConfigureCam(
                getBooleanExtra(EXTRA_CAM_ENABLED, false), StationType.selectableFromCode(getIntExtra(EXTRA_CAM_STATION_TYPE, StationType.PEDESTRIAN.code)),
                getIntExtra(EXTRA_CAM_INTERVAL_MS, DEFAULT_CAM_INTERVAL_MS), getBooleanExtra(EXTRA_CAM_RANDOMIZE_MAC, true),
                getIntExtra(EXTRA_CAM_RANDOMIZATION_INTERVAL_MS, DEFAULT_CAM_RANDOMIZATION_INTERVAL_MS),
                VehicleDimensions(getIntExtra(EXTRA_CAM_VEHICLE_LENGTH_DM, 0).takeIf { it > 0 }, getIntExtra(EXTRA_CAM_VEHICLE_WIDTH_DM, 0).takeIf { it > 0 }, VehicleDimensions.Trailer.fromCode(getIntExtra(EXTRA_CAM_TRAILER, 0))),
            )
            ACTION_SEND_SREM -> SessionCommand.SendSrem(
                getIntExtra(EXTRA_SREM_REGION, -1).takeIf { it >= 0 }, getIntExtra(EXTRA_SREM_INTERSECTION_ID, -1),
                getIntExtra(EXTRA_SREM_INBOUND_LANE_ID, -1), getIntExtra(EXTRA_SREM_OUTBOUND_LANE_ID, -1),
                getIntExtra(EXTRA_SREM_LATITUDE_E7, 900_000_001), getIntExtra(EXTRA_SREM_LONGITUDE_E7, 1_800_000_001),
                getLongExtra(EXTRA_SREM_POSITION_TIME_MS, 0), getLongExtra(EXTRA_SREM_PACKAGE_REQUEST_TIME_MS, 0),
                getIntExtra(EXTRA_SREM_HEADING, -1), getBooleanExtra(EXTRA_SREM_POSITION_ACCURATE, false), getIntExtra(EXTRA_SREM_PROFILE, -1),
            )
            ACTION_REVOKE_TX_APPROVAL -> SessionCommand.RevokeTxApproval
            else -> SessionCommand.Refresh
        }
    }
    }
}
