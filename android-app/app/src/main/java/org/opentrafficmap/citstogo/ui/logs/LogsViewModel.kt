package org.opentrafficmap.citstogo.ui.logs

import android.app.Application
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

/** The session log history, and its export to a document. */
internal class LogsViewModel(private val app: Application) : AndroidViewModel(app) {
    private val history = AppLogging.history
    private val exportResults = Channel<Boolean>(Channel.BUFFERED)

    val entries: StateFlow<List<DiagnosticEntry>> = history.entries

    /** One result per [export]: `true` when the document was written. */
    val exported: Flow<Boolean> = exportResults.receiveAsFlow()

    fun clear() = history.clear()

    fun export(uri: Uri) {
        val snapshot = history.entries.value
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = app.contentResolver.openOutputStream(uri) ?: error("No output stream")
                    stream.bufferedWriter().use { writer ->
                        writeDiagnosticReport(
                            writer, snapshot, BuildConfig.VERSION_NAME,
                            "Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}; ${Build.MANUFACTURER} ${Build.MODEL}",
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
