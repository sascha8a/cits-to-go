package org.opentrafficmap.citstogo.transport

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.io.IOException
import java.util.logging.Logger

class UsbCdcSerial(
    private val usbManager: UsbManager,
    val device: UsbDevice,
    logId: String = ConnectionDiagnostics.nextId().toString(),
) : CtgByteTransport {
    private val logger = Logger.getLogger("org.opentrafficmap.citstogo.USB.$logId")
    private var openedNanos = 0L
    private var receivedFirstBytes = false
    private var reportedEmptyRead = false
    private var wroteFirstBytes = false
    @Volatile private var connection: UsbDeviceConnection? = null
    @Volatile private var inEndpoint: UsbEndpoint? = null
    @Volatile private var outEndpoint: UsbEndpoint? = null
    private var controlInterfaceId: Int? = null
    private val claimedInterfaces = mutableListOf<UsbInterface>()

    override fun description(): String = "${device.deviceName} vid=%04x pid=%04x".format(device.vendorId, device.productId)

    @Synchronized
    fun open(baudRate: Int = 921_600) {
        logger.info("Opening ${description()}; baud=$baudRate interfaces=${device.interfaceCount} permission=${usbManager.hasPermission(device)}")
        openedNanos = System.nanoTime()
        val conn = usbManager.openDevice(device) ?: run {
            logger.severe("UsbManager.openDevice returned null; permission=${usbManager.hasPermission(device)} attached=${usbManager.deviceList.containsKey(device.deviceName)}")
            throw LinkException(LinkFailure.OpenDenied, "Unable to open USB device")
        }
        logger.fine("UsbManager.openDevice succeeded after ${sinceOpenMs()} ms")
        connection = conn

        val interfaces = (0 until device.interfaceCount).map { i ->
            val intf = device.getInterface(i)
            val endpoints = (0 until intf.endpointCount).map(intf::getEndpoint)
            logger.fine("Interface index=$i id=${intf.id} class=${intf.interfaceClass} subclass=${intf.interfaceSubclass} endpoints=${intf.endpointCount}")
            endpoints.forEach { logger.fine("  Endpoint address=${it.address} type=${it.type} direction=${it.direction} maxPacket=${it.maxPacketSize}") }
            UsbInterfaceInfo(
                index = i,
                interfaceClass = intf.interfaceClass,
                hasBulkIn = endpoints.any { it.isBulk(UsbConstants.USB_DIR_IN) },
                hasBulkOut = endpoints.any { it.isBulk(UsbConstants.USB_DIR_OUT) },
            )
        }
        val selected = UsbSerialInterfaces.select(interfaces) ?: run {
            logger.severe("No interface with bulk IN and OUT endpoints; not a serial device")
            close()
            throw LinkException(LinkFailure.NotSerial, "USB device has no serial interface")
        }
        // Forcing a claim detaches the kernel driver. That is fine for the receiver, but on another device it
        // would take the hardware away from Android (seen with USB WiFi chips and DAB receivers on head units).
        val force = UsbSupport.of(device.vendorId, device.productId).automatic
        val data = device.getInterface(selected.data)
        try {
            claim(conn, data, force)
        } catch (e: IOException) {
            close()
            throw e
        }
        val endpoints = (0 until data.endpointCount).map(data::getEndpoint)
        inEndpoint = endpoints.first { it.isBulk(UsbConstants.USB_DIR_IN) }
        outEndpoint = endpoints.first { it.isBulk(UsbConstants.USB_DIR_OUT) }
        selected.control?.let { index ->
            val control = device.getInterface(index)
            // Line coding and DTR/RTS are optional for the data stream, so a refused control claim is not fatal.
            if (runCatching { claim(conn, control, force) }.isSuccess) {
                // Claimed either way: the flasher drives DTR/RTS itself through setControlLines.
                controlInterfaceId = control.id
                if (UsbSupport.of(device.vendorId, device.productId).needsLineSetup) {
                    configureCdcAcm(conn, control.id, baudRate)
                }
            }
        }
        logger.info(
            "USB ready; data=${data.id} IN=${inEndpoint?.address} OUT=${outEndpoint?.address} " +
                "control=$controlInterfaceId forced=$force claimed=${claimedInterfaces.map { it.id }} of ${device.interfaceCount}",
        )
    }

    private fun sinceOpenMs() = (System.nanoTime() - openedNanos) / 1_000_000

    private fun claim(conn: UsbDeviceConnection, intf: UsbInterface, force: Boolean) {
        if (!conn.claimInterface(intf, force)) {
            val reason = if (force) "claim failed" else "it is in use by another driver"
            logger.warning("Could not claim USB interface ${intf.id} (class=${intf.interfaceClass}, force=$force): $reason")
            throw LinkException(LinkFailure.InterfaceBusy, "Could not claim USB interface ${intf.id}: $reason")
        }
        claimedInterfaces += intf
    }

    private fun UsbEndpoint.isBulk(direction: Int) =
        type == UsbConstants.USB_ENDPOINT_XFER_BULK && this.direction == direction

    override fun read(buffer: ByteArray, timeoutMs: Int): Int {
        val conn = connection ?: throw IOException("USB serial is not open")
        val endpoint = inEndpoint ?: throw IOException("USB serial has no input endpoint")
        val result = conn.bulkTransfer(endpoint, buffer, buffer.size, timeoutMs)
        if (result > 0 && !receivedFirstBytes) {
            receivedFirstBytes = true
            logger.info("First USB bytes received after ${sinceOpenMs()} ms: count=$result; awaiting valid CTG frame")
        } else if (result <= 0 && !reportedEmptyRead) {
            reportedEmptyRead = true
            logger.fine("First empty USB read: result=$result timeoutMs=$timeoutMs (Android does not distinguish timeout from transfer failure)")
        }
        return result.coerceAtLeast(0)
    }

    @Synchronized
    override fun writeAll(buffer: ByteArray, timeoutMs: Int) {
        val conn = connection ?: throw IOException("USB serial is not open")
        val endpoint = outEndpoint ?: throw IOException("USB serial has no output endpoint")
        var offset = 0
        while (offset < buffer.size) {
            val length = minOf(buffer.size - offset, endpoint.maxPacketSize.coerceAtLeast(1) * 16)
            val written = conn.bulkTransfer(endpoint, buffer, offset, length, timeoutMs)
            if (written <= 0) {
                logger.warning("USB write failed: result=$written offset=$offset bytes=${buffer.size} timeoutMs=$timeoutMs")
                throw IOException("USB serial write timed out at $offset/${buffer.size}")
            }
            offset += written
        }
        if (!wroteFirstBytes && buffer.isNotEmpty()) {
            wroteFirstBytes = true
            logger.info("First USB write completed: bytes=${buffer.size}")
        }
    }

    @Synchronized
    fun setControlLines(dtr: Boolean, rts: Boolean) {
        val conn = connection ?: throw IOException("USB serial is not open")
        val interfaceId = controlInterfaceId ?: throw IOException("USB serial has no control interface")
        val value = (if (dtr) 1 else 0) or (if (rts) 2 else 0)
        val result = conn.controlTransfer(0x21, 0x22, value, interfaceId, null, 0, 1_000)
        logger.fine("USB control lines DTR=$dtr RTS=$rts result=$result")
        if (result < 0) throw IOException("Unable to set USB serial control lines")
    }

    private fun configureCdcAcm(conn: UsbDeviceConnection, interfaceId: Int, baudRate: Int) {
        val lineCoding = byteArrayOf(
            (baudRate and 0xff).toByte(),
            ((baudRate ushr 8) and 0xff).toByte(),
            ((baudRate ushr 16) and 0xff).toByte(),
            ((baudRate ushr 24) and 0xff).toByte(),
            0,
            0,
            8,
        )
        val codingResult = conn.controlTransfer(0x21, 0x20, 0, interfaceId, lineCoding, lineCoding.size, 1000)
        val linesResult = conn.controlTransfer(0x21, 0x22, 3, interfaceId, null, 0, 1000)
        logger.fine("CDC setup interface=$interfaceId baud=$baudRate lineCodingResult=$codingResult controlLinesResult=$linesResult")
        if (codingResult != lineCoding.size || linesResult < 0) {
            logger.warning("CDC setup incomplete: lineCodingResult=$codingResult controlLinesResult=$linesResult")
        }
    }

    @Synchronized
    override fun close() {
        val conn = connection
        if (conn != null) {
            logger.info("Closing USB transport after ${sinceOpenMs()} ms; receivedBytes=$receivedFirstBytes wroteBytes=$wroteFirstBytes")
            claimedInterfaces.forEach { runCatching { conn.releaseInterface(it) } }
            runCatching { conn.close() }
        }
        claimedInterfaces.clear()
        connection = null
        inEndpoint = null
        outEndpoint = null
        controlInterfaceId = null
    }
}
