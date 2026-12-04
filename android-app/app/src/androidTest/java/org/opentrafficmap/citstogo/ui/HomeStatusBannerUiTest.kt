package org.opentrafficmap.citstogo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.opentrafficmap.citstogo.data.CaptureIntent
import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.data.SessionRuntime
import org.opentrafficmap.citstogo.data.SourceState
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.transport.LinkFailure
import org.opentrafficmap.citstogo.ui.home.HOME_RETRY_TAG
import org.opentrafficmap.citstogo.ui.home.HomeStatusBanner
import org.opentrafficmap.citstogo.ui.theme.CitsTheme

class HomeStatusBannerUiTest {
    @get:Rule val compose = createComposeRule()

    private var link by mutableStateOf<LinkState>(LinkState.Connected(1, "Receiver", verified = true))
    private var retries = 0

    @Test
    fun retryIsOfferedOnlyWhileTheLinkIsFailing() {
        compose.setContent {
            CitsTheme {
                val source = SourceState.Live(CaptureIntent(ConnectionMode.USB, automatic = false), link)
                HomeStatusBanner(SessionRuntime(source = source), onRetry = { retries++ })
            }
        }
        compose.onNodeWithTag(HOME_RETRY_TAG).assertDoesNotExist()

        link = LinkState.Failed(LinkFailure.NoDevice, "none")
        compose.onNodeWithTag(HOME_RETRY_TAG).assertIsDisplayed().performClick()

        assertEquals(1, retries)
    }
}
