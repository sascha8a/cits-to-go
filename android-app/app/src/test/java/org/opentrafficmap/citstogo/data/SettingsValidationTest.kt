package org.opentrafficmap.citstogo.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsValidationTest {
    @Test
    fun queueLengthFallsBackOrClampsAndPreservesValidInput() {
        assertEquals(MqttSettings.DEFAULT_QUEUE_LENGTH, MqttSettings.parseQueueLength(""))
        assertEquals(1, MqttSettings.parseQueueLength("-1"))
        assertEquals(150, MqttSettings.parseQueueLength(" 150 "))
    }

    @Test
    fun queueAgeUsesFractionalSecondsAndRejectsNonFiniteInput() {
        assertEquals(251L, MqttSettings.parseQueueAge("0.2506"))
        assertEquals(0L, MqttSettings.parseQueueAge("-0.5"))
        assertEquals(MqttSettings.DEFAULT_QUEUE_AGE_MS, MqttSettings.parseQueueAge("Infinity"))
    }

    @Test
    fun randomizationClampsBeforeConvertingSecondsToMilliseconds() {
        assertEquals(1_000, CamSettings.parseRandomizationSeconds("0"))
        assertEquals(600_000, CamSettings.parseRandomizationSeconds(Long.MAX_VALUE.toString()))
        assertEquals(CamSettings.DEFAULT_RANDOMIZATION_MS, CamSettings.parseRandomizationSeconds(""))
    }
}
