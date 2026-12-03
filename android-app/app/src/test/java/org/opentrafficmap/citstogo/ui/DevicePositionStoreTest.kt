package org.opentrafficmap.citstogo.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DevicePositionStoreTest {
    private fun fix(timeMs: Long, accuracyM: Float?) = DevicePosition(0, 0, accuracyM, null, 0, false, timeMs)

    @Test
    fun newerFixReplacesTheCurrentOne() {
        val store = DevicePositionStore()
        store.update(fix(1_000L, 3f))
        store.update(fix(2_000L, 50f))
        assertEquals(fix(2_000L, 50f), store.position.value)
    }

    @Test
    fun olderFixReplacesOnlyWhenMoreAccurate() {
        val store = DevicePositionStore()
        store.update(fix(2_000L, 20f))
        store.update(fix(1_000L, 30f))
        assertEquals(fix(2_000L, 20f), store.position.value)
        store.update(fix(1_500L, 5f))
        assertEquals(fix(1_500L, 5f), store.position.value)
        store.update(fix(1_000L, null))
        assertEquals(fix(1_500L, 5f), store.position.value)
    }
}
