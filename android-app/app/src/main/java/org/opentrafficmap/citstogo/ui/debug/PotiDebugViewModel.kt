package org.opentrafficmap.citstogo.ui.debug

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.gnss.FilterDiagnostics
import org.opentrafficmap.citstogo.gnss.FilterKind
import org.opentrafficmap.citstogo.gnss.PotiDebugOptions
import org.opentrafficmap.citstogo.gnss.PotiLog
import org.opentrafficmap.citstogo.gnss.PotiNode
import org.opentrafficmap.citstogo.gnss.RecordingInfo
import java.util.logging.Level
import java.util.logging.Logger

internal data class PotiDebugUiState(
    val options: PotiDebugOptions = PotiDebugOptions(),
    /** What actually runs: "Smooth position" off means raw whatever the options say. */
    val activeFilter: FilterKind = FilterKind.ConstantVelocity,
    val diagnostics: FilterDiagnostics? = null,
    val imuRateHz: Int = 0,
    val recording: RecordingInfo? = null,
    val replaying: Boolean = false,
    val hasRecording: Boolean = false,
)

internal sealed interface PotiDebugAction {
    data class SetOptions(val options: PotiDebugOptions) : PotiDebugAction
    data object StartRecording : PotiDebugAction
    data object StopRecording : PotiDebugAction
    data class Replay(val speed: Double) : PotiDebugAction
    data object StopReplay : PotiDebugAction
}

/** The debug switches, recording and replay of the PoTi node. */
internal class PotiDebugViewModel(
    private val node: PotiNode,
    private val preferences: UiPreferencesStore,
    private val contentResolver: ContentResolver,
    private val session: SessionRepository,
) : ViewModel() {
    private val logger = Logger.getLogger("org.opentrafficmap.citstogo.PotiDebug")
    private val exportResults = Channel<Boolean>(Channel.BUFFERED)

    val state: StateFlow<PotiDebugUiState> = combine(
        preferences.state.map { it.potiDebug }.distinctUntilChanged(),
        node.state,
    ) { options, gnss ->
        PotiDebugUiState(
            options = options,
            activeFilter = gnss.filter,
            diagnostics = gnss.debug?.diagnostics,
            imuRateHz = gnss.debug?.imuRateHz ?: 0,
            recording = gnss.recording,
            replaying = gnss.replaying,
            hasRecording = node.latestRecording() != null,
        )
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PotiDebugUiState())

    /** One result per export: `true` when the document was written. */
    val exported: Flow<Boolean> = exportResults.receiveAsFlow()

    fun onAction(action: PotiDebugAction) {
        when (action) {
            is PotiDebugAction.SetOptions -> preferences.setPotiDebug(action.options)
            PotiDebugAction.StartRecording -> {
                node.startRecording()
                // From the visible Activity: Android refuses to add location to a service from the background.
                session.dispatch(SessionCommand.PositionRecording(true))
            }
            PotiDebugAction.StopRecording -> {
                node.stopRecording()
                session.dispatch(SessionCommand.PositionRecording(false))
            }
            is PotiDebugAction.Replay -> replay(action.speed)
            PotiDebugAction.StopReplay -> node.stopReplay()
        }
    }

    private fun replay(speed: Double) {
        // A replay ends the recording in the node.
        if (state.value.recording != null) session.dispatch(SessionCommand.PositionRecording(false))
        viewModelScope.launch {
            val measurements = withContext(Dispatchers.IO) {
                node.latestRecording()?.let { file -> file.useLines { PotiLog.parseAll(it) } }
            }
            if (!measurements.isNullOrEmpty()) node.replay(measurements, speed)
        }
    }

    fun export(uri: Uri) {
        viewModelScope.launch {
            val written = withContext(Dispatchers.IO) {
                runCatching {
                    val file = node.latestRecording() ?: error("No recording")
                    val stream = contentResolver.openOutputStream(uri) ?: error("No output stream")
                    stream.use { out -> file.inputStream().use { it.copyTo(out) } }
                }.onFailure { logger.log(Level.WARNING, "Position recording export failed", it) }.isSuccess
            }
            exportResults.send(written)
        }
    }

    /** A name for the export document. */
    fun suggestedExportName(): String = node.latestRecording()?.name ?: "poti.log"

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
