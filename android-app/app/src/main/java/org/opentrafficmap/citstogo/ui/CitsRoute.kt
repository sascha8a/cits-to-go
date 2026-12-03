package org.opentrafficmap.citstogo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.SnackbarHostState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.opentrafficmap.citstogo.ui.about.AboutPage
import org.opentrafficmap.citstogo.ui.cam.CamBroadcastPage
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.ui.debug.DebugPage
import org.opentrafficmap.citstogo.ui.stations.DiscoveredStationsPage
import org.opentrafficmap.citstogo.ui.flashing.FlashingPage
import org.opentrafficmap.citstogo.ui.home.HomePage
import org.opentrafficmap.citstogo.ui.intersection.IntersectionViewPage
import org.opentrafficmap.citstogo.ui.logs.LogsRoute
import org.opentrafficmap.citstogo.ui.logs.LogsViewModel
import org.opentrafficmap.citstogo.ui.map.MapPage
import org.opentrafficmap.citstogo.ui.pipeline.PipelinePage
import org.opentrafficmap.citstogo.ui.pipeline.PipelineViewModel
import org.opentrafficmap.citstogo.ui.settings.SettingsPage
import org.opentrafficmap.citstogo.ui.theme.resolveDarkTheme
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.ui.flashing.FirmwareViewModel
import org.opentrafficmap.citstogo.ui.settings.EnrollmentViewModel

/** Actions that need an Activity, such as a system dialog or an Android sensor subscription. */
interface MainScreenPlatform {
    fun refreshDevices()
    fun requestCapture()
    fun chooseRecording()
    fun chooseReplay()
    fun requestCam(enabled: Boolean)
    fun positionPageChanged(active: Boolean)
    fun requestBluetoothEnrollment()
    fun chooseAutoRecordFolder()
    fun openBatteryOptimizationSettings()
    fun refreshFirmwareDevice()
    fun chooseCustomFirmware()
    fun requestFirmwareFlash()
}

@Composable
internal fun CitsRoute(
    model: MainViewModel,
    enrollment: EnrollmentViewModel,
    firmware: FirmwareViewModel,
    logs: LogsViewModel,
    pipeline: PipelineViewModel,
    platform: MainScreenPlatform,
) {
    val chrome by model.chrome.collectAsStateWithLifecycle()
    var selectedPage by rememberSaveable { mutableStateOf(AppPage.Home) }
    val page = selectedPage.takeIf { it.visible(chrome.txApproved, chrome.debugMenuEnabled) } ?: AppPage.Home
    var mapFocus by rememberSaveable { mutableStateOf<DiscoveredStation?>(null) }
    val mapPageState = rememberSaveableStateHolder()
    var confettiRun by rememberSaveable { mutableIntStateOf(0) }

    fun navigate(destination: AppPage) {
        if (destination != AppPage.Map) mapFocus = null
        selectedPage = destination
    }

    LaunchedEffect(page, selectedPage) {
        if (selectedPage != page) navigate(page)
    }
    val positionPage = page == AppPage.IntersectionView || page == AppPage.Map
    LaunchedEffect(positionPage, platform) { platform.positionPageChanged(positionPage) }
    LaunchedEffect(chrome.approvalPrompt) {
        if (chrome.approvalPrompt == TxApprovalPromptState.Granting) {
            delay(500L)
            navigate(AppPage.Home)
            model.dismissTxApproval()
            confettiRun += 1
        }
    }

    // Back dismisses the approval prompt, then returns to Home; on Home it leaves the app.
    BackHandler(enabled = page != AppPage.Home && chrome.approvalPrompt == TxApprovalPromptState.Hidden) {
        navigate(AppPage.Home)
    }
    BackHandler(enabled = chrome.approvalPrompt == TxApprovalPromptState.Ready, onBack = model::dismissTxApproval)

    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.messages.collect { message ->
                // The newest message replaces the one on screen instead of queueing behind it.
                snackbar.currentSnackbarData?.dismiss()
                launch { snackbar.showSnackbar(message) }
            }
        }
    }

    CitsTheme(themeMode = chrome.themeMode) {
        CitsApp(chrome, page, ::navigate, model::grantTxApproval, model::dismissTxApproval, confettiRun, snackbar) { modifier ->
            when (page) {
                AppPage.Home -> HomeRoute(model, platform, ::navigate)
                AppPage.DiscoveredStations -> StationsRoute(model, modifier) { station ->
                    if (station.roadSideUnit) model.setMapHistoryShown(true)
                    mapFocus = station
                    navigate(AppPage.Map)
                }
                AppPage.CamBroadcast -> CamRoute(model, platform)
                AppPage.IntersectionView -> IntersectionRoute(model, modifier)
                AppPage.Map -> mapPageState.SaveableStateProvider(AppPage.Map.name) {
                    MapRoute(model, mapFocus, { mapFocus = null }, modifier)
                }
                AppPage.Flashing -> FlashingRoute(model, firmware, platform)
                AppPage.Settings -> SettingsRoute(model, enrollment, platform)
                AppPage.Debug -> DebugRoute(model)
                AppPage.PacketFlow -> PacketFlowRoute(pipeline)
                AppPage.About -> AboutPage()
                AppPage.Logs -> LogsRoute(logs, modifier)
            }
        }
    }
}

@Composable
private fun HomeRoute(model: MainViewModel, platform: MainScreenPlatform, navigate: (AppPage) -> Unit) {
    val state by model.home.collectAsStateWithLifecycle()
    HomePage(
        state = state,
        onSelectDevice = model::selectDevice,
        onSourceChange = model::setPacketSource,
        onRefresh = platform::refreshDevices,
        onStart = platform::requestCapture,
        onStop = model::stopCapture,
        onStartPcap = platform::chooseRecording,
        onStopPcap = model::stopRecording,
        onStartReplay = platform::chooseReplay,
        onStopReplay = model::stopReplay,
        onOpenDiscoveredStations = { navigate(AppPage.DiscoveredStations) },
        onOpenVehicleProfile = { navigate(AppPage.CamBroadcast) },
    )
}

@Composable
private fun StationsRoute(
    model: MainViewModel,
    modifier: Modifier,
    onShowOnMap: (DiscoveredStation) -> Unit,
) {
    val state by model.stations.collectAsStateWithLifecycle()
    DiscoveredStationsPage(
        state = state,
        onTableStateChange = model::setStationTable,
        onColumnWidthChange = model::previewStationColumnWidth,
        onColumnWidthChangeFinished = model::saveStationColumnWidths,
        onClearStations = model::clearStations,
        onShowOnMap = onShowOnMap,
        modifier = modifier,
    )
}

@Composable
private fun CamRoute(model: MainViewModel, platform: MainScreenPlatform) {
    val state by model.cam.collectAsStateWithLifecycle()
    CamBroadcastPage(
        state = state,
        onIntervalChange = model::setCamInterval,
        onRandomizationEnabledChange = model::setCamRandomization,
        onRandomizationIntervalChange = model::setCamRandomizationInterval,
        onConfigure = platform::requestCam,
        onVehicleProfileChange = model::setVehicleProfile,
    )
}

@Composable
private fun IntersectionRoute(model: MainViewModel, modifier: Modifier) {
    val state by model.intersection.collectAsStateWithLifecycle()
    IntersectionViewPage(
        state = state,
        onSortModeChange = model::setIntersectionSort,
        onSendSrem = model::sendSrem,
        modifier = modifier,
    )
}

@Composable
private fun MapRoute(
    model: MainViewModel,
    focus: DiscoveredStation?,
    onFocusCleared: () -> Unit,
    modifier: Modifier,
) {
    val state by model.mapPage.collectAsStateWithLifecycle()
    val chrome by model.chrome.collectAsStateWithLifecycle()
    MapPage(
        state = state,
        onHistoryShownChange = model::setMapHistoryShown,
        focusStation = focus?.let {
            state.stations.firstOrNull { station -> station.macAddress == it.macAddress }
                ?: state.roadSideUnits.firstOrNull { station -> station.macAddress == it.macAddress }
                ?: it
        },
        onFocusStationCleared = onFocusCleared,
        darkTheme = resolveDarkTheme(chrome.themeMode, isSystemInDarkTheme()),
        modifier = modifier,
    )
}

@Composable
private fun FlashingRoute(model: MainViewModel, firmware: FirmwareViewModel, platform: MainScreenPlatform) {
    val active by model.receiverBusy.collectAsStateWithLifecycle()
    val state by firmware.state.collectAsStateWithLifecycle()
    val log by firmware.log.collectAsStateWithLifecycle()
    LaunchedEffect(platform, firmware) {
        platform.refreshFirmwareDevice()
        firmware.loadReleaseList()
    }
    FlashingPage(
        state = state,
        log = log,
        bridgeRunning = active,
        onRetryRelease = { firmware.loadReleaseList(force = true) },
        onSelectRelease = firmware::selectFirmwareRelease,
        onChooseCustomFirmware = platform::chooseCustomFirmware,
        onUseReleaseFirmware = firmware::useReleaseFirmware,
        onFlash = platform::requestFirmwareFlash,
    )
}

@Composable
private fun SettingsRoute(model: MainViewModel, enrollment: EnrollmentViewModel, platform: MainScreenPlatform) {
    val state by model.settingsScreen.collectAsStateWithLifecycle()
    val active by model.receiverBusy.collectAsStateWithLifecycle()
    val enrollmentState by enrollment.state.collectAsStateWithLifecycle()
    SettingsPage(state, active, enrollmentState) { action ->
        when (action) {
            is SettingsAction.SetMqttEnabled -> model.setMqttEnabled(action.enabled)
            is SettingsAction.SetDebugMenuEnabled -> model.setDebugMenuEnabled(action.enabled)
            is SettingsAction.SetThemeMode -> model.setThemeMode(action.mode)
            is SettingsAction.SetDisplayAlwaysOn -> model.setDisplayAlwaysOn(action.enabled)
            is SettingsAction.SetStationDiscoveryNotification -> model.setStationDiscoveryNotification(action.enabled)
            is SettingsAction.SetAppUpdateNotification -> model.setAppUpdateNotification(action.enabled)
            is SettingsAction.SetAutoConnect -> model.setAutoConnectOnPlugin(action.enabled)
            is SettingsAction.SetAutoRecord -> model.setAutoRecordOnPlugin(action.enabled)
            is SettingsAction.Save -> model.saveSettings(action.edit)
            SettingsAction.RevokeTxApproval -> model.revokeTxApproval()
            SettingsAction.OpenBatterySettings -> platform.openBatteryOptimizationSettings()
            SettingsAction.ChooseAutoRecordFolder -> platform.chooseAutoRecordFolder()
            SettingsAction.EnrollBluetooth -> platform.requestBluetoothEnrollment()
        }
    }
}

@Composable
private fun DebugRoute(model: MainViewModel) {
    val runtime by model.runtime.collectAsStateWithLifecycle()
    val mode by model.connectionMode.collectAsStateWithLifecycle()
    DebugPage(status = runtime, connectionMode = mode)
}

@Composable
private fun PacketFlowRoute(pipeline: PipelineViewModel) {
    val state by pipeline.state.collectAsStateWithLifecycle()
    PipelinePage(state)
}
