package org.opentrafficmap.citstogo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.data.SessionCommand
import org.opentrafficmap.citstogo.data.SessionRepository
import org.opentrafficmap.citstogo.data.UiPreferences
import org.opentrafficmap.citstogo.data.UiPreferencesStore
import org.opentrafficmap.citstogo.ui.approval.ShakeGate

/** The navigation shell: theme, visible pages, the TX approval prompt, status messages and screen-on. */
internal class ShellViewModel(
    private val repository: SessionRepository,
    private val preferences: UiPreferencesStore,
    private val messages: StatusMessages,
) : ViewModel() {
    private val prompt = MutableStateFlow(TxApprovalPromptState.Hidden)
    private val shakeGate = ShakeGate()

    val chrome: StateFlow<AppChromeState> = combine(preferences.state, prompt, ::chromeState)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, chromeState(preferences.value, prompt.value))

    val keepScreenOn: StateFlow<Boolean> = preferences.state.map { it.displayAlwaysOn }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, preferences.value.displayAlwaysOn)

    /** Each status message once, for the snackbar. */
    val statusMessages: Flow<String> = messages.messages

    init {
        // Engine errors become status messages like any other.
        viewModelScope.launch {
            repository.state.map { it.logLine }.distinctUntilChanged().collect { line ->
                if (line.isNotBlank()) messages.show(line)
            }
        }
    }

    fun onShake(gForce: Float, elapsedMs: Long) {
        if (preferences.value.txApproved || prompt.value != TxApprovalPromptState.Hidden ||
            !shakeGate.accept(gForce, elapsedMs)
        ) return
        prompt.update { TxApprovalPromptState.Ready }
        messages.show("Shake detected; TX approval slider unlocked")
    }

    fun grantTxApproval() {
        if (prompt.value != TxApprovalPromptState.Ready) return
        preferences.setTxApproved(true)
        prompt.update { TxApprovalPromptState.Granting }
        messages.show("TX approval granted")
    }

    fun dismissTxApproval() = prompt.update { TxApprovalPromptState.Hidden }

    fun revokeTxApproval() {
        preferences.setTxApproved(false)
        prompt.update { TxApprovalPromptState.Hidden }
        messages.show("TX approval revoked")
        val runtime = repository.state.value.runtime
        if (runtime.source.active || runtime.tx.camEnabled) repository.dispatch(SessionCommand.RevokeTxApproval)
    }

    private fun chromeState(prefs: UiPreferences, prompt: TxApprovalPromptState) =
        AppChromeState(prefs.themeMode, prefs.txApproved, prefs.debugMenuEnabled, prompt)
}
