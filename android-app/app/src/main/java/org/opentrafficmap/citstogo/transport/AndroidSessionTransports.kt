package org.opentrafficmap.citstogo.transport

import android.Manifest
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
    val candidate get() = UsbCandidate(name, device.vendorId, device.productId)
    val label: String
        get() {
            val product = listOfNotNull(device.manufacturerName, device.productName).joinToString(" ").ifBlank { name }
            return "$product (vid=%04x pid=%04x)".format(device.vendorId, device.productId)
        }
}

internal sealed interface UsbEvent {
    data class Attached(val device: UsbReceiverDevice?) : UsbEvent
    data class Detached(val deviceName: String?) : UsbEvent
    data class PermissionResult(val deviceName: String?, val granted: Boolean, val answered: Boolean) : UsbEvent
}

/** [create] takes the label that tags the attempt's log lines. */
internal data class TransportOpening(val create: (String) -> CtgByteTransport, val open: (CtgByteTransport) -> Unit)

/** Android hardware access only. Source choice, retry, and permission-prompt policy live in the engine. */
internal class AndroidSessionTransports(
    private val context: Context,
    private val permissions: UsbPermissionBroker,
) {
    private val usb by lazy { context.getSystemService(UsbManager::class.java) }
    private val usbLogger = Logger.getLogger("org.opentrafficmap.citstogo.USB")

    fun usbDevices(): List<UsbReceiverDevice> = usb.deviceList.values.map(::UsbReceiverDevice)

    fun describeUsb(receiver: UsbReceiverDevice): String = ConnectionDiagnostics.usbDetail(receiver.device, usb)

    fun hasUsbPermission(receiver: UsbReceiverDevice): Boolean = usb.hasPermission(receiver.device)

    fun hasBluetoothPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED)

    fun usbOpening(receiver: UsbReceiverDevice): TransportOpening =
        TransportOpening({ logId -> UsbCdcSerial(usb, receiver.device, logId) }, { (it as UsbCdcSerial).open() })

    fun bluetoothOpening(): TransportOpening =
        TransportOpening({ logId -> BleGattSerial(context, logId) }, { (it as BleGattSerial).connect() })

    fun bluetoothDiagnostics(transport: CtgByteTransport?) =
        (transport as? BleGattSerial)?.debugParameters()

    fun usbPermissionPromptFree(): Boolean = !permissions.busy

    fun requestUsbPermission(receiver: UsbReceiverDevice) {
        runCatching { permissions.request(receiver.device, PermissionOrigin.Engine) }
            .onFailure { usbLogger.log(Level.WARNING, "USB permission request failed", it) }
    }

    fun observeUsb(handler: Handler, onEvent: (UsbEvent) -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = intent.parcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                usbLogger.info("USB broadcast: ${intent.action?.substringAfterLast('.')} device=${device?.deviceName}" +
                    (device?.let { " vid=%04x pid=%04x".format(it.vendorId, it.productId) } ?: ""))
                val event = when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> UsbEvent.Attached(device?.let(::UsbReceiverDevice))
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> UsbEvent.Detached(device?.deviceName)
                    else -> return
                }
                onEvent(event)
            }
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // Every origin: a grant given from the UI also wakes a waiting link.
        val stopPermissions = permissions.observe { result ->
            handler.post { onEvent(UsbEvent.PermissionResult(result.deviceName, result.granted, result.answered)) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter, null, handler)
        }
        return {
            stopPermissions()
            context.unregisterReceiver(receiver)
        }
    }
}
