package org.opentrafficmap.citstogo.ui

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.opentrafficmap.citstogo.CitsApplication
import org.opentrafficmap.citstogo.MainActivity

class MainActivityNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun settingsDestinationSurvivesActivityRecreation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as CitsApplication
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val notifyAppUpdate = app.settings.notifyAppUpdate
        app.settings.notifyAppUpdate = false
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithContentDescription("Open navigation menu").performClick()
                compose.onNodeWithText("Settings").performClick()
                compose.onNodeWithText("MQTT").assertIsDisplayed()

                scenario.recreate()

                compose.onNodeWithText("MQTT").assertIsDisplayed()
            }
        } finally {
            app.settings.notifyAppUpdate = notifyAppUpdate
        }
    }

    @Test
    fun packetFlowPageOpensFromDrawer() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as CitsApplication
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val notifyAppUpdate = app.settings.notifyAppUpdate
        app.settings.notifyAppUpdate = false
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithContentDescription("Open navigation menu").performClick()
                compose.onNodeWithText("Packet Flow").performClick()
                compose.onNodeWithText("Receive path").assertIsDisplayed()
            }
        } finally {
            app.settings.notifyAppUpdate = notifyAppUpdate
        }
    }

    @Test
    fun backFromAPageReturnsHomeInsteadOfLeaving() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as CitsApplication
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val notifyAppUpdate = app.settings.notifyAppUpdate
        app.settings.notifyAppUpdate = false
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.onNodeWithContentDescription("Open navigation menu").performClick()
                compose.onNodeWithText("Settings").performClick()
                compose.onNodeWithText("MQTT").assertIsDisplayed()

                Espresso.pressBack()

                compose.onNodeWithText("Source").assertIsDisplayed()
                scenario.onActivity { assertFalse(it.isFinishing) }
            }
        } finally {
            app.settings.notifyAppUpdate = notifyAppUpdate
        }
    }
}
