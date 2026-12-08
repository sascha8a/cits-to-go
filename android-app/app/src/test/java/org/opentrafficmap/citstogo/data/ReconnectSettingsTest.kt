package org.opentrafficmap.citstogo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReconnectSettingsTest {
    @Test fun defaultsPollEverySecondAndGiveUpAfterThirtySeconds() {
        val settings = ReconnectSettings()
        assertEquals(1_000L, settings.retryIntervalMs)
        assertEquals(30_000L, settings.giveUpMs)
    }

    @Test fun zeroOrLessGiveUpMeansNever() {
        assertNull(ReconnectSettings(giveUpSeconds = 0).giveUpMs)
        assertEquals(0, ReconnectSettings.normalizeGiveUp(-5))
    }

    @Test fun shortGiveUpPeriodIsRaisedToTheMinimum() {
        assertEquals(5, ReconnectSettings.normalizeGiveUp(1))
        assertEquals(5, ReconnectSettings.normalizeGiveUp(4))
        assertEquals(6, ReconnectSettings.normalizeGiveUp(6))
    }

    @Test fun retryIntervalIsAtLeastOneSecond() {
        assertEquals(1, ReconnectSettings.normalizeRetryInterval(0))
        assertEquals(1, ReconnectSettings.normalizeRetryInterval(-3))
        assertEquals(10, ReconnectSettings.normalizeRetryInterval(10))
    }

    @Test fun emptyOrNonNumericInputKeepsTheCurrentValue() {
        assertEquals(7, ReconnectSettings.parseRetryInterval("", 7))
        assertEquals(7, ReconnectSettings.parseRetryInterval("abc", 7))
        assertEquals(12, ReconnectSettings.parseRetryInterval(" 12 ", 7))
        assertEquals(0, ReconnectSettings.parseGiveUp("0", 30))
    }
}
