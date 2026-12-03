package org.opentrafficmap.citstogo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.NodeStatus
import org.opentrafficmap.citstogo.data.OverflowPolicy
import org.opentrafficmap.citstogo.data.PipelineEdge
import org.opentrafficmap.citstogo.data.PipelineNodeId
import org.opentrafficmap.citstogo.data.PipelineNodeState
import org.opentrafficmap.citstogo.data.QueueGauge
import org.opentrafficmap.citstogo.data.QueueName
import org.opentrafficmap.citstogo.data.StageId
import org.opentrafficmap.citstogo.protocol.ItsPacketType
import org.opentrafficmap.citstogo.ui.pipeline.MessageTypeUi
import org.opentrafficmap.citstogo.ui.pipeline.PipelineEdgeUi
import org.opentrafficmap.citstogo.ui.pipeline.StageUi
import org.opentrafficmap.citstogo.ui.pipeline.PipelineNodeUi
import org.opentrafficmap.citstogo.ui.pipeline.PipelinePage
import org.opentrafficmap.citstogo.ui.pipeline.PipelineUiState
import org.opentrafficmap.citstogo.ui.pipeline.pipelineNodeTag
import org.opentrafficmap.citstogo.ui.theme.CitsTheme

class PipelinePageUiTest {
    @get:Rule val compose = createComposeRule()

    private fun show(state: PipelineUiState) {
        compose.setContent {
            CitsTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { PipelinePage(state) }
            }
        }
    }

    private val ingress = QueueGauge(QueueName.MqttIngress, 3_000, 4_096, policy = OverflowPolicy.DropOldest)

    private val running = PipelineUiState(
        sessionActive = true,
        nodes = listOf(
            PipelineNodeUi(PipelineNodeState(PipelineNodeId.Source, status = NodeStatus.Running, emitted = 120)),
            PipelineNodeUi(PipelineNodeState(PipelineNodeId.Graph, status = NodeStatus.Running, emitted = 240)),
            PipelineNodeUi(PipelineNodeState(PipelineNodeId.Observations, status = NodeStatus.Running,
                queues = listOf(QueueGauge(QueueName.Mailbox, 3, 4096, policy = OverflowPolicy.DropOldest)))),
            PipelineNodeUi(PipelineNodeState(PipelineNodeId.Mqtt, BrokerPhase.Reconnecting, dropped = 12,
                queues = listOf(ingress), error = "Broker unreachable")),
        ),
        edges = listOf(PipelineEdgeUi(PipelineEdge(PipelineNodeId.Source, PipelineNodeId.Graph, 120), perSecond = 40.0)),
    )

    @Test fun showsNodesPhasesAndQueues() {
        show(running)
        compose.onNodeWithText("Frame graph").assertIsDisplayed()
        compose.onNodeWithText("40.0 pkt/s · 120", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(pipelineNodeTag(PipelineNodeId.Mqtt)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("MQTT reconnecting").assertIsDisplayed()
        compose.onNodeWithTag("pipeline_queue_MqttIngress").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("MQTT ingress").assertIsDisplayed()
        compose.onNodeWithText("3000 / 4096").assertIsDisplayed()
    }

    @Test fun tappingNodeRevealsError() {
        show(running)
        compose.onNodeWithTag(pipelineNodeTag(PipelineNodeId.Mqtt)).performScrollTo().performClick()
        compose.onNodeWithText("Error: Broker unreachable").assertIsDisplayed()
    }

    @Test fun expandingObservationsShowsStagesAndMessageTypes() {
        val observations = PipelineNodeUi(
            PipelineNodeState(PipelineNodeId.Observations, status = NodeStatus.Running),
            stages = listOf(StageUi(StageId.Decoder, perSecond = 50.0, averageMicros = 120.0, worstMicros = 2_400.0),
                StageUi(StageId.Map, failed = 3)),
            messages = listOf(MessageTypeUi(ItsPacketType.CAM, 1_200, perSecond = 48.0)),
        )
        show(PipelineUiState(sessionActive = true, nodes = listOf(observations)))
        compose.onNodeWithTag(pipelineNodeTag(PipelineNodeId.Observations)).performClick()
        compose.onNodeWithText("Processing per frame").assertIsDisplayed()
        compose.onNodeWithText("120 µs").assertIsDisplayed()
        compose.onNodeWithText("2.4 ms").assertIsDisplayed()
        compose.onNodeWithText("Map store").assertIsDisplayed()
        compose.onNodeWithText("CAM").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("48.0/s · 1,200").assertIsDisplayed()
    }

    @Test fun idleShowsHint() {
        show(PipelineUiState(nodes = listOf(PipelineNodeUi(PipelineNodeState(PipelineNodeId.Graph)))))
        compose.onNodeWithText("No capture or replay is running", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Idle").assertIsDisplayed()
    }
}
