package org.opentrafficmap.citstogo.ui

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opentrafficmap.citstogo.util.parcelableExtra

/** Buffers the OS result until a started Activity can consume it, including during rotation. */
internal class UsbPermissionViewModel(private val app: Application) : AndroidViewModel(app) {
    data class Result(val requestId: Long, val device: UsbDevice?, val granted: Boolean)

    private var pendingId: Long? = null
    private val mutableResult = MutableStateFlow<Result?>(null)
    val result = mutableResult.asStateFlow()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val id = intent.getLongExtra(EXTRA_REQUEST_ID, -1)
            if (pendingId != id || mutableResult.value != null) {
                logger.info("Ignoring USB permission result for request $id; pending=$pendingId")
                return
            }
            val result = Result(
                requestId = id,
                device = intent.parcelableExtra(UsbManager.EXTRA_DEVICE),
                granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false),
            )
            logger.info("USB permission result: request=$id device=${result.device?.deviceName} granted=${result.granted}")
            mutableResult.value = result
        }
    }

    init {
        ContextCompat.registerReceiver(app, receiver, IntentFilter(ACTION_USB_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun request(device: UsbDevice, requestId: Long) {
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(app.packageName)
            .putExtra(EXTRA_REQUEST_ID, requestId)
        val flags = PendingIntent.FLAG_ONE_SHOT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        pendingId = requestId
        logger.info("Requesting USB permission from activity: request=$requestId device=${device.deviceName}")
        try {
            val callback = PendingIntent.getBroadcast(app, requestId.toInt(), intent, flags)
            app.getSystemService(UsbManager::class.java).requestPermission(device, callback)
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "USB permission request $requestId failed", e)
            clear()
            throw e
        }
    }

    fun clear() {
        pendingId = null
        mutableResult.value = null
    }

    override fun onCleared() {
        app.unregisterReceiver(receiver)
    }

    private companion object {
        val logger: Logger = Logger.getLogger("org.opentrafficmap.citstogo.USB")
        const val ACTION_USB_PERMISSION = "org.opentrafficmap.citstogo.action.UI_USB_PERMISSION"
        const val EXTRA_REQUEST_ID = "requestId"
    }
}
