package org.opentrafficmap.citstogo.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.opentrafficmap.citstogo.ui.components.MESSAGE_TYPE_LEGEND_BUTTON_TAG
import org.opentrafficmap.citstogo.ui.components.MESSAGE_TYPE_LEGEND_DIALOG_TAG
import org.opentrafficmap.citstogo.ui.components.MessageTypeLegendButton
import org.opentrafficmap.citstogo.ui.theme.CitsTheme

class MessageTypeLegendUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun infoButtonOpensAndClosesLegend() {
        compose.setContent { CitsTheme { MessageTypeLegendButton() } }

        compose.onNodeWithTag(MESSAGE_TYPE_LEGEND_DIALOG_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MESSAGE_TYPE_LEGEND_BUTTON_TAG).performClick()

        compose.onNodeWithTag(MESSAGE_TYPE_LEGEND_DIALOG_TAG).assertIsDisplayed()
        compose.onNodeWithText("Cooperative Awareness Message").assertIsDisplayed()
        compose.onNodeWithText("Signal Phase and Timing Extended Message").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Other").performScrollTo().assertIsDisplayed()

        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithTag(MESSAGE_TYPE_LEGEND_DIALOG_TAG).assertDoesNotExist()
    }
}
