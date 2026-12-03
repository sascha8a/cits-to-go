package org.opentrafficmap.citstogo.ui.logs

import android.app.Application
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentrafficmap.citstogo.BuildConfig
import org.opentrafficmap.citstogo.logging.AppLogging
import org.opentrafficmap.citstogo.logging.DiagnosticEntry
import org.opentrafficmap.citstogo.logging.writeDiagnosticReport
import org.opentrafficmap.citstogo.transport.ConnectionDiagnostics

/** The log history of this process, and the export of all stored sessions to a document. */
internal class LogsViewModel(private val app: Application) : AndroidViewModel(app) {
    private val history = AppLogging.history
    private val exportResults = Channel<Boolean>(Channel.BUFFERED)

    val entries: StateFlow<List<DiagnosticEntry>> = history.entries

    /** One result per [export]: `true` when the document was written. */
    val exported: Flow<Boolean> = exportResults.receiveAsFlow()

    /** Also deletes the stored history of earlier sessions. */
    fun clear() {
        viewModelScope.launch(Dispatchers.IO) { AppLogging.clear() }
    }

    fun export(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    AppLogging.flush()
                    val persisted = AppLogging.files?.read()
                    val usbDevices = runCatching {
                        val usb = app.getSystemService(UsbManager::class.java)
                        usb.deviceList.values.map { ConnectionDiagnostics.usbDetail(it, usb) }
                    }.getOrNull()
                    val stream = app.contentResolver.openOutputStream(uri) ?: error("No output stream")
                    stream.bufferedWriter().use { writer ->
                        writeDiagnosticReport(
                            writer, history.entries.value, BuildConfig.VERSION_NAME,
                            "Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}; ${Build.MANUFACTURER} ${Build.MODEL}",
                            persisted, usbDevices,
                        )
                    }
                }
            }
            result.exceptionOrNull()?.let { logger.log(Level.WARNING, "Log export failed", it) }
            exportResults.send(result.isSuccess)
        }
    }

    private companion object {
        val logger: Logger = Logger.getLogger("org.opentrafficmap.citstogo.Logs")
    }
}
