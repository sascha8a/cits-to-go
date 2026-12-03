package org.opentrafficmap.citstogo.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

private const val STOP_TIMEOUT_MS = 5_000L

/** A screen's state: computed while the screen is shown, kept through rotation, idle 5 s after it leaves. */
internal fun <T> Flow<T>.screenState(scope: CoroutineScope, initialValue: T): StateFlow<T> =
    distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), initialValue)
