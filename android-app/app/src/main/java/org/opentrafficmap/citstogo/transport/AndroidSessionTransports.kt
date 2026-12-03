package org.opentrafficmap.citstogo.transport

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import java.util.logging.Level
import java.util.logging.Logger
import org.opentrafficmap.citstogo.pcap.AutoRecording
import org.opentrafficmap.citstogo.util.parcelableExtra

internal class UsbReceiverDevice(internal val device: UsbDevice) {
    val name get() = device.deviceName
    val isCitsReceiver get() = AutoRecording.isReceiver(device.vendorId)
    val label: String
        get() {
            val product = listOfNotNull(device.manufacturerName, device.productName).joinToString(" ").ifBlank { name }
            return "$product (vid=%04x pid=%04x)".format(device.vendorId, device.productId)
        }
}

internal sealed interface UsbEvent {
    data class Attached(val device: UsbReceiverDevice?) : UsbEvent
    data class Detached(val deviceName: String?) : UsbEvent
    data class PermissionResult(val deviceName: String?) : UsbEvent
}

internal data class TransportOpening(val create: () -> CtgByteTransport, val open: (CtgByteTransport) -> Unit)

/** Android hardware access only. Source choice, retry, and permission-prompt policy live in the engine. */
internal class AndroidSessionTransports(private val context: Context) {
    private val usb by lazy { context.getSystemService(UsbManager::class.java) }
    private val logger = Logger.getLogger(javaClass.name)

    fun usbDevices(): List<UsbReceiverDevice> = usb.deviceList.values.map { device ->
        logger.fine("USB candidate: ${ConnectionDiagnostics.usb(device, usb)}")
        UsbReceiverDevice(device)
    }

    fun hasUsbPermission(receiver: UsbReceiverDevice): Boolean = usb.hasPermission(receiver.device)

    fun hasBluetoothPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED)

    fun usbOpening(receiver: UsbReceiverDevice): TransportOpening =
        TransportOpening({ UsbCdcSerial(usb, receiver.device) }, { (it as UsbCdcSerial).open() })

    fun bluetoothOpening(): TransportOpening =
        TransportOpening({ BleGattSerial(context) }, { (it as BleGattSerial).connect() })

    fun bluetoothDiagnostics(transport: CtgByteTransport?) =
        (transport as? BleGattSerial)?.debugParameters()

    fun requestUsbPermission(receiver: UsbReceiverDevice) {
        logger.info("Requesting USB permission from service: ${ConnectionDiagnostics.usb(receiver.device, usb)}")
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        runCatching {
            usb.requestPermission(receiver.device, PendingIntent.getBroadcast(context, USB_PERMISSION_REQUEST_CODE, intent, flags))
        }.onFailure { logger.log(Level.WARNING, "USB permission request failed", it) }
    }

    fun observeUsb(handler: Handler, onEvent: (UsbEvent) -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                val event = when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> UsbEvent.Attached(device?.let(::UsbReceiverDevice))
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> UsbEvent.Detached(device?.deviceName)
                    ACTION_USB_PERMISSION -> {
                        logger.info("USB permission result: granted=${intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)}")
                        UsbEvent.PermissionResult(device?.deviceName)
                    }
                    else -> return
                }
                onEvent(event)
            }
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter, null, handler)
        }
        return { context.unregisterReceiver(receiver) }
    }

    private companion object {
        const val USB_PERMISSION_REQUEST_CODE = 23
        const val ACTION_USB_PERMISSION = "org.opentrafficmap.citstogo.action.USB_PERMISSION"
    }
}
