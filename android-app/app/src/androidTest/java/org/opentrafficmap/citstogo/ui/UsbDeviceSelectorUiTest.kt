package org.opentrafficmap.citstogo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.opentrafficmap.citstogo.ui.home.USB_CONFIRM_FOREIGN_TAG
import org.opentrafficmap.citstogo.ui.home.USB_NO_RECEIVER_TAG
import org.opentrafficmap.citstogo.ui.home.UsbDeviceOption
import org.opentrafficmap.citstogo.ui.home.UsbDeviceSelector
import org.opentrafficmap.citstogo.ui.home.usbDeviceTag
import org.opentrafficmap.citstogo.ui.theme.CitsTheme

class UsbDeviceSelectorUiTest {
    @get:Rule val compose = createComposeRule()

    private val receiver = UsbDeviceOption("usb-1", 0x303a, 0x1001, "Receiver A", hasPermission = true)
    private val second = UsbDeviceOption("usb-2", 0x303a, 0x1001, "Receiver B", hasPermission = false)
    private val dab = UsbDeviceOption("usb-3", 0x16c0, 0x05dc, "DAB stick", hasPermission = false)

    private var selected by mutableStateOf<String?>(null)

    private fun show(vararg devices: UsbDeviceOption) {
        compose.setContent {
            CitsTheme { UsbDeviceSelector(devices.toList(), selected, onSelect = { selected = it }) }
        }
    }

    @Test
    fun choosingBetweenReceiversNeedsNoConfirmation() {
        selected = receiver.name
        show(receiver, second)

        compose.onNodeWithTag(usbDeviceTag(receiver.name)).assertIsSelected()
        compose.onNodeWithTag(usbDeviceTag(second.name)).performClick().assertIsSelected()
        compose.onNodeWithTag(usbDeviceTag(receiver.name)).assertIsNotSelected()
        compose.onNodeWithTag(USB_NO_RECEIVER_TAG).assertDoesNotExist()
    }

    @Test
    fun anotherVendorsDeviceIsSelectedOnlyAfterConfirmation() {
        show(dab)
        compose.onNodeWithTag(USB_NO_RECEIVER_TAG).assertIsDisplayed()

        compose.onNodeWithTag(usbDeviceTag(dab.name)).performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(null, selected) }

        compose.onNodeWithTag(usbDeviceTag(dab.name)).performClick()
        compose.onNodeWithTag(USB_CONFIRM_FOREIGN_TAG).performClick()
        compose.runOnIdle { assertEquals(dab.name, selected) }
        compose.onNodeWithTag(usbDeviceTag(dab.name)).assertIsSelected()
    }

    @Test
    fun withNothingAttachedItSaysSo() {
        show()

        compose.onNodeWithTag(USB_NO_RECEIVER_TAG).assertIsDisplayed()
    }
}
