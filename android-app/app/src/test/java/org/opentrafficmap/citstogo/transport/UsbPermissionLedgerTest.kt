package org.opentrafficmap.citstogo.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbPermissionLedgerTest {
    private var now = 0L
    private val ledger = UsbPermissionLedger({ now }, firstId = 100)

    @Test fun onlyOnePromptIsOpenAtATime() {
        assertEquals(100L, ledger.begin("a", PermissionOrigin.Engine))
        assertTrue(ledger.busy)
        assertNull(ledger.begin("b", PermissionOrigin.Activity))
        ledger.answer(100, "a", true)
        assertFalse(ledger.busy)
        assertEquals(101L, ledger.begin("b", PermissionOrigin.Activity))
    }

    @Test fun answersAreMatchedById() {
        val id = ledger.begin("a", PermissionOrigin.Activity)!!
        assertNull(ledger.answer(id + 1, "a", true))
        assertEquals(
            UsbPermissionResult(id, PermissionOrigin.Activity, "a", granted = true, answered = true),
            ledger.answer(id, null, true),
        )
        assertNull(ledger.answer(id, "a", true))
        assertNull(ledger.expire(id))
    }

    @Test fun anUnansweredPromptExpiresAsRefused() {
        val id = ledger.begin("a", PermissionOrigin.Engine)!!
        now = UsbPermissionLedger.TIMEOUT_MS
        assertFalse(ledger.busy)
        assertEquals(
            UsbPermissionResult(id, PermissionOrigin.Engine, "a", granted = false, answered = false),
            ledger.expire(id),
        )
        assertNull(ledger.answer(id, "a", true))
    }

    @Test fun detachAndCancelFreeThePrompt() {
        ledger.begin("a", PermissionOrigin.Engine)
        ledger.detached("b")
        assertTrue(ledger.busy)
        ledger.detached("a")
        assertFalse(ledger.busy)
        val id = ledger.begin("a", PermissionOrigin.Engine)!!
        ledger.cancel(id)
        assertFalse(ledger.busy)
    }
}
