package org.opentrafficmap.citstogo.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentrafficmap.citstogo.data.BrokerPhase
import org.opentrafficmap.citstogo.data.CamPhase
import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.data.NodeStatus
import org.opentrafficmap.citstogo.data.ReplayPhase
import org.opentrafficmap.citstogo.data.WriterPhase
import org.opentrafficmap.citstogo.transport.LinkFailure

class NodePhaseStatusTest {
    @Test fun phasesMapToCommonStatus() {
        assertEquals(NodeStatus.Degraded, BrokerPhase.Reconnecting.status)
        assertEquals(NodeStatus.Idle, BrokerPhase.Disabled.status)
        assertEquals(NodeStatus.Running, WriterPhase.Finalizing.status)
        assertEquals(NodeStatus.Failed, WriterPhase.Failed.status)
        assertEquals(NodeStatus.Idle, ReplayPhase.Complete.status)
        assertEquals(NodeStatus.Starting, CamPhase.AwaitingLocation.status)
        assertEquals(NodeStatus.Running, LinkState.Connected(1, "USB").status)
        assertEquals(NodeStatus.Degraded, LinkState.Retry(LinkFailure.IoError, "x", 0).status)
        assertEquals(NodeStatus.Failed, LinkState.Failed(LinkFailure.NoDevice, "x").status)
    }

}
