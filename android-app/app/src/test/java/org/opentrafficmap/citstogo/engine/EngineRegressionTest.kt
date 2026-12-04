package org.opentrafficmap.citstogo.engine

import org.junit.Test

class EngineRegressionTest {
    @Test fun routing() = EngineScenarios.routing()
    @Test fun overflow() = EngineScenarios.overflow()
    @Test fun mailboxGauge() = EngineScenarios.mailboxGauge()
    @Test fun recorderProbeConservesFrames() = EngineScenarios.recorderProbeConservesFrames()
    @Test fun recordingAndReplay() = EngineScenarios.recordingAndReplay()
    @Test fun recorderFailure() = EngineScenarios.recorderFailure()
    @Test fun recorderReplacementWaitsForFinalization() = EngineScenarios.recorderReplacementWaitsForFinalization()
    @Test fun garbageIsNotAReceiver() = EngineScenarios.garbageIsNotAReceiver()
    @Test fun firstFrameVerifiesOnceThenSilenceFails() = EngineScenarios.firstFrameVerifiesOnceThenSilenceFails()
    @Test fun cancelOpeningConnection() = EngineScenarios.cancelOpeningConnection()
    @Test fun replacementWaitsForNativeClose() = EngineScenarios.replacementWaitsForNativeClose()
    @Test fun cancelOpeningReplay() = EngineScenarios.cancelOpeningReplay()
}
