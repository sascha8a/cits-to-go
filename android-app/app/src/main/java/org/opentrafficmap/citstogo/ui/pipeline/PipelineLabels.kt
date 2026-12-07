package org.opentrafficmap.citstogo.ui.pipeline

import androidx.annotation.StringRes
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.CamPhase
import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.data.NodePhase
import org.opentrafficmap.citstogo.data.NodeStatus
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.data.ReplayPhase
import org.opentrafficmap.citstogo.data.StageId
import org.opentrafficmap.citstogo.data.WriterPhase
import org.opentrafficmap.citstogo.gnss.GnssFixStatus

@StringRes internal fun PipelineNodeId.titleRes(): Int = when (this) {
    PipelineNodeId.Firmware -> R.string.pipeline_node_firmware
    PipelineNodeId.Source -> R.string.pipeline_node_source
    PipelineNodeId.Graph -> R.string.pipeline_node_graph
    PipelineNodeId.Observations -> R.string.pipeline_node_observations
    PipelineNodeId.Recorder -> R.string.pipeline_node_recorder
    PipelineNodeId.Mqtt -> R.string.pipeline_node_mqtt
    PipelineNodeId.Gnss -> R.string.pipeline_node_gnss
    PipelineNodeId.Tx -> R.string.pipeline_node_tx
}

@StringRes internal fun NodeStatus.labelRes(): Int = when (this) {
    NodeStatus.Idle -> R.string.pipeline_status_idle
    NodeStatus.Starting -> R.string.pipeline_status_starting
    NodeStatus.Running -> R.string.pipeline_status_running
    NodeStatus.Degraded -> R.string.pipeline_status_degraded
    NodeStatus.Failed -> R.string.pipeline_status_failed
}

/** The node's own phase wording when it has one; reuses the existing session labels where they exist. */
@StringRes internal fun NodePhase.labelRes(): Int? = when (this) {
    is WriterPhase -> when (this) {
        WriterPhase.Opening -> R.string.recording_opening
        WriterPhase.Recording -> R.string.recording_active
        WriterPhase.Finalizing -> R.string.recording_finalizing
        WriterPhase.Stopped -> R.string.pipeline_writer_stopped
        WriterPhase.Failed -> R.string.recording_failed
    }
    is BrokerPhase -> when (this) {
        BrokerPhase.Disabled -> R.string.broker_disabled
        BrokerPhase.Connecting -> R.string.broker_connecting
        BrokerPhase.Connected -> R.string.broker_connected
        BrokerPhase.Reconnecting -> R.string.broker_reconnecting
    }
    is ReplayPhase -> when (this) {
        ReplayPhase.Opening -> R.string.replay_opening
        ReplayPhase.Playing -> R.string.replay_playing
        ReplayPhase.Complete -> R.string.replay_complete
        ReplayPhase.Failed -> R.string.replay_failed
    }
    is GnssFixStatus -> when (this) {
        GnssFixStatus.Idle -> R.string.pipeline_gnss_idle
        GnssFixStatus.NoPermission -> R.string.pipeline_gnss_no_permission
        GnssFixStatus.LocationOff -> R.string.pipeline_gnss_location_off
        GnssFixStatus.Searching -> R.string.pipeline_gnss_searching
        GnssFixStatus.Fixed -> R.string.pipeline_gnss_fixed
        GnssFixStatus.Stale -> R.string.pipeline_gnss_stale
    }
    is CamPhase -> when (this) {
        CamPhase.Disabled -> R.string.pipeline_cam_disabled
        CamPhase.AwaitingLocation -> R.string.pipeline_cam_awaiting_location
        CamPhase.Broadcasting -> R.string.pipeline_cam_broadcasting
    }
    is LinkState -> when (this) {
        LinkState.WaitingForDevice -> R.string.pipeline_link_waiting_device
        is LinkState.WaitingForPermission -> R.string.pipeline_link_waiting_permission
        is LinkState.Opening -> R.string.pipeline_link_opening
        is LinkState.Connected -> if (verified) R.string.pipeline_link_receiving else R.string.pipeline_link_connected
        is LinkState.Retry -> R.string.pipeline_link_retry
        is LinkState.Failed -> R.string.pipeline_link_failed
    }
    else -> null
}

@StringRes internal fun QueueName.labelRes(): Int = when (this) {
    QueueName.FirmwareUsb -> R.string.pipeline_queue_firmware_usb
    QueueName.FirmwareBle -> R.string.pipeline_queue_firmware_ble
    QueueName.BleInput -> R.string.pipeline_queue_ble_input
    QueueName.Mailbox -> R.string.pipeline_queue_mailbox
    QueueName.RecorderChannel -> R.string.pipeline_queue_recorder
    QueueName.MqttIngress -> R.string.pipeline_queue_mqtt_ingress
    QueueName.TxChannel -> R.string.pipeline_queue_tx
}

@StringRes internal fun OverflowPolicy.labelRes(): Int = when (this) {
    OverflowPolicy.DropOldest -> R.string.pipeline_policy_drop_oldest
    OverflowPolicy.DropNewest -> R.string.pipeline_policy_drop_newest
    OverflowPolicy.Reject -> R.string.pipeline_policy_reject
    OverflowPolicy.Disconnect -> R.string.pipeline_policy_disconnect
    OverflowPolicy.EvictOldest -> R.string.pipeline_policy_evict_oldest
}

@StringRes internal fun StageId.labelRes(): Int = when (this) {
    StageId.Frame -> R.string.pipeline_stage_frame
    StageId.Decoder -> R.string.pipeline_stage_decoder
    StageId.Stations -> R.string.pipeline_stage_stations
    StageId.Intersections -> R.string.pipeline_stage_intersections
    StageId.Map -> R.string.pipeline_stage_map
    StageId.Srem -> R.string.pipeline_stage_srem
}
