package org.opentrafficmap.citstogo.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Level
import java.util.logging.Logger
import org.opentrafficmap.citstogo.util.parcelableExtra

/**
 * The only place that asks Android for USB permission, for the UI and the session engine alike, so that two
 * prompts never compete. Lives as long as the process. Results are delivered on the main thread.
 */
internal class UsbPermissionBroker(private val context: Context) {
    private val logger = Logger.getLogger("org.opentrafficmap.citstogo.USB")
    private val usb by lazy { context.getSystemService(UsbManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    // Ids start at the clock so a PendingIntent left over from an earlier process cannot match.
    private val ledger = UsbPermissionLedger(SystemClock::elapsedRealtime, firstId = System.currentTimeMillis())
    private val observers = CopyOnWriteArrayList<(UsbPermissionResult) -> Unit>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                device?.let { ledger.detached(it.deviceName) }
                return
            }
            if (intent.action != ACTION_USB_PERMISSION) return
            val id = intent.getLongExtra(EXTRA_REQUEST_ID, -1)
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            val result = ledger.answer(id, device?.deviceName, granted)
            if (result == null) logger.info("Ignoring USB permission result for stale request $id; granted=$granted")
            else deliver(result)
        }
    }

    init {
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(ACTION_USB_PERMISSION).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    val busy: Boolean get() = ledger.busy

    /** Returns the function that stops observing. */
    fun observe(observer: (UsbPermissionResult) -> Unit): () -> Unit {
        observers += observer
        return { observers -= observer }
    }

    /** Shows the system prompt. Null while another prompt is open; may throw [RuntimeException]. */
    fun request(device: UsbDevice, origin: PermissionOrigin): Long? {
        val id = ledger.begin(device.deviceName, origin) ?: run {
            logger.info("USB permission for ${device.deviceName} not requested by $origin: another prompt is open")
            return null
        }
        logger.info("Requesting USB permission: request=$id origin=$origin ${ConnectionDiagnostics.usb(device, usb)}")
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName).putExtra(EXTRA_REQUEST_ID, id)
        val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        try {
            usb.requestPermission(device, PendingIntent.getBroadcast(context, id.toInt(), intent, flags))
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "USB permission request $id failed", e)
            ledger.cancel(id)
            throw e
        }
        main.postDelayed({ ledger.expire(id)?.let(::deliver) }, UsbPermissionLedger.TIMEOUT_MS)
        return id
    }

    private fun deliver(result: UsbPermissionResult) {
        logger.info(
            "USB permission result: request=${result.id} origin=${result.origin} device=${result.deviceName} " +
                "granted=${result.granted} answered=${result.answered}",
        )
        observers.forEach { it(result) }
    }

    private companion object {
        const val ACTION_USB_PERMISSION = "org.opentrafficmap.citstogo.action.USB_PERMISSION"
        const val EXTRA_REQUEST_ID = "requestId"
    }
}
