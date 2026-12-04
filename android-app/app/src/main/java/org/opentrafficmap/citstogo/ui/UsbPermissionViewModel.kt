package org.opentrafficmap.citstogo.ui

import android.app.Application
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.CitsApplication
import org.opentrafficmap.citstogo.transport.PermissionOrigin
import org.opentrafficmap.citstogo.transport.UsbPermissionResult

/** Buffers the OS result until a started Activity can consume it, including during rotation. */
internal class UsbPermissionViewModel(private val app: Application) : AndroidViewModel(app) {
    data class Result(val requestId: Long, val device: UsbDevice?, val granted: Boolean)

    private val broker = (app as CitsApplication).usbPermissions
    /** The broker's id and the caller's id of the prompt this Activity is waiting for. */
    private var pending: Pair<Long, Long>? = null
    private val mutableResult = MutableStateFlow<Result?>(null)
    val result = mutableResult.asStateFlow()
    private val stopObserving = broker.observe(::onResult)

    private fun onResult(result: UsbPermissionResult) {
        val (brokerId, requestId) = pending ?: return
        if (result.id != brokerId || mutableResult.value != null) return
        val usb = app.getSystemService(UsbManager::class.java)
        mutableResult.value = Result(requestId, result.deviceName?.let { usb.deviceList[it] }, result.granted)
    }

    fun request(device: UsbDevice, requestId: Long) {
        clear()
        val brokerId = checkNotNull(broker.request(device, PermissionOrigin.Activity)) { "Another USB request is pending" }
        pending = brokerId to requestId
    }

    fun clear() {
        pending = null
        mutableResult.value = null
    }

    override fun onCleared() {
        stopObserving()
    }
}
