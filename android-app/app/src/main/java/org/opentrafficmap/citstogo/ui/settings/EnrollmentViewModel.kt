package org.opentrafficmap.citstogo.ui.settings

import android.app.Application
import android.hardware.usb.UsbDevice
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentrafficmap.citstogo.CitsApplication
import org.opentrafficmap.citstogo.transport.BluetoothEnrollment

internal sealed class EnrollmentState(val message: String) {
    data object Idle : EnrollmentState("")
    data object BluetoothPermission : EnrollmentState("Bluetooth permission is required to enroll this phone.")
    data object UsbPermission : EnrollmentState("USB permission is required to enroll this phone.")
    data object Enrolling : EnrollmentState("Enrolling this phone… Keep USB connected.")
    data object Complete : EnrollmentState("Bluetooth enrollment complete. This phone can now connect securely.")
    class Failed(reason: String) : EnrollmentState(reason)

    val busy get() = this == BluetoothPermission || this == UsbPermission || this == Enrolling
}

internal class EnrollmentViewModel(private val app: Application) : AndroidViewModel(app) {
    private val current = MutableStateFlow<EnrollmentState>(EnrollmentState.Idle)
    val state = current.asStateFlow()

    fun awaitBluetooth() { current.value = EnrollmentState.BluetoothPermission }
    fun awaitUsb() { current.value = EnrollmentState.UsbPermission }
    fun fail(reason: String) { current.value = EnrollmentState.Failed(reason) }

    fun enroll(device: UsbDevice) {
        if (current.value == EnrollmentState.Enrolling) return
        if ((app as CitsApplication).sessions.state.value.runtime.receiverBusy) {
            fail("Stop the active connection before enrollment.")
            return
        }
        current.value = EnrollmentState.Enrolling
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { BluetoothEnrollment(app).enroll(device) }
                current.value = EnrollmentState.Complete
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(enrollmentErrorMessage(e))
            }
        }
    }

    private fun enrollmentErrorMessage(error: Throwable): String {
        val detail = error.message?.trim().orEmpty()
        return when {
            detail.contains("turned off", ignoreCase = true) -> "Turn on Bluetooth, then try again."
            detail.contains("not supported", ignoreCase = true) -> "Bluetooth is not supported on this phone."
            detail.contains("scanner unavailable", ignoreCase = true) -> "Bluetooth scanning is unavailable. Turn Bluetooth off and on, then retry."
            detail.contains("timed out", ignoreCase = true) -> "Enrollment timed out. Keep USB connected and the device nearby, then retry."
            detail.contains("rejected", ignoreCase = true) || detail.contains("pairing", ignoreCase = true) -> "Bluetooth pairing failed or was cancelled. Retry enrollment."
            detail.contains("Firmware refused", ignoreCase = true) -> "The device refused enrollment. Reconnect USB and try again."
            detail.contains("acknowledge", ignoreCase = true) -> "The device did not acknowledge enrollment. Check the USB connection and firmware."
            detail.contains("USB", ignoreCase = true) -> "USB enrollment failed. Reconnect the device and try again."
            detail.isNotBlank() -> "Enrollment failed: $detail"
            else -> "Bluetooth enrollment failed. Try again."
        }
    }

}
