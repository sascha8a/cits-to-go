package org.opentrafficmap.citstogo.ui.pipeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.opentrafficmap.citstogo.data.SessionRepository

/** Projects the engine's pipeline snapshot into rates for the Packet Flow page; idle while nobody watches. */
internal class PipelineViewModel(repository: SessionRepository) : ViewModel() {
    private val tracker = PipelineRateTracker()

    val state: StateFlow<PipelineUiState> = repository.state
        .map { it.pipeline to it.runtime.source.active }
        .distinctUntilChanged()
        .map { (pipeline, active) -> tracker.update(pipeline, active) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PipelineUiState())

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        internal fun factory(repository: SessionRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(PipelineViewModel::class.java))
                return PipelineViewModel(repository) as T
            }
        }
    }
}
