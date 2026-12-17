package org.opentrafficmap.citstogo.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.debug.PotiDebugViewModel
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.ui.about.AboutPage
import org.opentrafficmap.citstogo.ui.cam.CamBroadcastPage
import org.opentrafficmap.citstogo.ui.cam.CamViewModel
import org.opentrafficmap.citstogo.ui.debug.DebugPage
import org.opentrafficmap.citstogo.ui.driver.DriverViewModel
import org.opentrafficmap.citstogo.ui.driver.DriverViewPage
import org.opentrafficmap.citstogo.ui.flashing.FirmwareViewModel
import org.opentrafficmap.citstogo.ui.flashing.FlashingPage
import org.opentrafficmap.citstogo.ui.home.ConnectionViewModel
import org.opentrafficmap.citstogo.ui.home.HomePage
import org.opentrafficmap.citstogo.ui.intersection.IntersectionViewModel
import org.opentrafficmap.citstogo.ui.intersection.IntersectionViewPage
import org.opentrafficmap.citstogo.ui.logs.LogsRoute
import org.opentrafficmap.citstogo.ui.logs.LogsViewModel
import org.opentrafficmap.citstogo.ui.map.MapPage
import org.opentrafficmap.citstogo.ui.map.MapViewModel
import org.opentrafficmap.citstogo.ui.pipeline.PipelinePage
import org.opentrafficmap.citstogo.ui.pipeline.PipelineViewModel
import org.opentrafficmap.citstogo.ui.settings.EnrollmentViewModel
import org.opentrafficmap.citstogo.ui.settings.SettingsPage
import org.opentrafficmap.citstogo.ui.settings.SettingsViewModel
import org.opentrafficmap.citstogo.ui.stations.DiscoveredStationsPage
import org.opentrafficmap.citstogo.ui.stations.StationsViewModel
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.ui.theme.resolveDarkTheme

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
    fun revokeTxApproval()
}

/**
 * The Activity's ViewModels. All are created with the Activity, so ones that react to shared state, such as
 * [CamViewModel] re-sending a changed vehicle, run while their page is not shown.
 */
internal class CitsScreenModels(
    val shell: ShellViewModel,
    val connection: ConnectionViewModel,
    val stations: StationsViewModel,
    val cam: CamViewModel,
    val intersection: IntersectionViewModel,
    val map: MapViewModel,
    val driver: DriverViewModel,
    val settings: SettingsViewModel,
    val enrollment: EnrollmentViewModel,
    val firmware: FirmwareViewModel,
    val logs: LogsViewModel,
    val pipeline: PipelineViewModel,
    val poti: PotiDebugViewModel,
)

@Composable
internal fun CitsRoute(models: CitsScreenModels, platform: MainScreenPlatform) {
    val shell = models.shell
    val chrome by shell.chrome.collectAsStateWithLifecycle()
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
    val positionPage = page == AppPage.IntersectionView || page == AppPage.Map || page == AppPage.DriverView
    LaunchedEffect(positionPage, platform) { platform.positionPageChanged(positionPage) }
    LaunchedEffect(chrome.approvalPrompt) {
        if (chrome.approvalPrompt == TxApprovalPromptState.Granting) {
            delay(500L)
            navigate(AppPage.Home)
            shell.dismissTxApproval()
            confettiRun += 1
        }
    }

    // Back dismisses the approval prompt, then returns to Home; on Home it leaves the app.
    BackHandler(enabled = page != AppPage.Home && chrome.approvalPrompt == TxApprovalPromptState.Hidden) {
        navigate(AppPage.Home)
    }
    BackHandler(enabled = chrome.approvalPrompt == TxApprovalPromptState.Ready, onBack = shell::dismissTxApproval)

    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(shell, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            shell.statusMessages.collect { message ->
                // The newest message replaces the one on screen instead of queueing behind it.
                snackbar.currentSnackbarData?.dismiss()
                launch { snackbar.showSnackbar(message) }
            }
        }
    }

    CitsTheme(themeMode = chrome.themeMode) {
        CitsApp(chrome, page, ::navigate, shell::grantTxApproval, shell::dismissTxApproval, confettiRun, snackbar) { modifier ->
            when (page) {
                AppPage.Home -> HomeRoute(models.connection, platform, ::navigate)
                AppPage.DiscoveredStations -> StationsRoute(models.stations, modifier) { station ->
                    mapFocus = station
                    navigate(AppPage.Map)
                }
                AppPage.CamBroadcast -> CamRoute(models.cam, platform)
                AppPage.IntersectionView -> IntersectionRoute(models.intersection, modifier)
                AppPage.Map -> mapPageState.SaveableStateProvider(AppPage.Map.name) {
                    MapRoute(models.map, chrome, mapFocus, { mapFocus = null }, modifier)
                }
                AppPage.DriverView -> DriverRoute(models.driver, chrome, modifier)
                AppPage.Flashing -> FlashingRoute(models.connection, models.firmware, platform)
                AppPage.Settings -> SettingsRoute(models.settings, models.connection, models.enrollment, platform)
                AppPage.Debug -> DebugRoute(models.connection, models.poti)
                AppPage.PacketFlow -> PacketFlowRoute(models.pipeline)
                AppPage.About -> AboutPage()
                AppPage.Logs -> LogsRoute(models.logs, modifier)
            }
        }
    }
}

@Composable
private fun HomeRoute(model: ConnectionViewModel, platform: MainScreenPlatform, navigate: (AppPage) -> Unit) {
    val state by model.home.collectAsStateWithLifecycle()
    HomePage(
        state = state,
        onSelectDevice = model::selectDevice,
        onRetry = model::retryConnection,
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
    model: StationsViewModel,
    modifier: Modifier,
    onShowOnMap: (DiscoveredStation) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    DiscoveredStationsPage(
        state = state,
        onTableStateChange = model::setTable,
        onColumnWidthChange = model::previewColumnWidth,
        onColumnWidthChangeFinished = model::saveColumnWidths,
        onClearStations = model::clearStations,
        onShowOnMap = onShowOnMap,
        modifier = modifier,
    )
}

@Composable
private fun CamRoute(model: CamViewModel, platform: MainScreenPlatform) {
    val state by model.state.collectAsStateWithLifecycle()
    CamBroadcastPage(
        state = state,
        onIntervalChange = model::setInterval,
        onRandomizationEnabledChange = model::setRandomization,
        onRandomizationIntervalChange = model::setRandomizationInterval,
        onConfigure = platform::requestCam,
        onVehicleProfileChange = model::setVehicleProfile,
    )
}

@Composable
private fun IntersectionRoute(model: IntersectionViewModel, modifier: Modifier) {
    val state by model.state.collectAsStateWithLifecycle()
    IntersectionViewPage(
        state = state,
        onSortModeChange = model::setSortMode,
        onSendSrem = model::sendSrem,
        modifier = modifier,
    )
}

@Composable
private fun MapRoute(
    model: MapViewModel,
    chrome: AppChromeState,
    focus: DiscoveredStation?,
    onFocusCleared: () -> Unit,
    modifier: Modifier,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val potiDebug by model.potiDebug.collectAsStateWithLifecycle()
    MapPage(
        state = state,
        potiDebug = potiDebug,
        onAllRoadSideUnitsShownChange = model::setAllRoadSideUnitsShown,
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
private fun DriverRoute(model: DriverViewModel, chrome: AppChromeState, modifier: Modifier) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(model) {
        val viewing = model.startViewing()
        onPauseOrDispose { viewing.close() }
    }
    DriverViewPage(
        state = state,
        onChoosePlacement = model::choosePlacement,
        onLaneTap = model::onLaneTap,
        onClearChoice = model::clearChoice,
        darkTheme = resolveDarkTheme(chrome.themeMode, isSystemInDarkTheme()),
        modifier = modifier,
    )
}

@Composable
private fun FlashingRoute(connection: ConnectionViewModel, firmware: FirmwareViewModel, platform: MainScreenPlatform) {
    val active by connection.receiverBusy.collectAsStateWithLifecycle()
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
        onSelectBoard = firmware::selectBoard,
        onSelectFirmware = firmware::selectFirmwareImage,
        onSelectDevice = firmware::selectDevice,
        onChooseCustomFirmware = platform::chooseCustomFirmware,
        onUseReleaseFirmware = firmware::useReleaseFirmware,
        onFlash = platform::requestFirmwareFlash,
    )
}

@Composable
private fun SettingsRoute(
    model: SettingsViewModel,
    connection: ConnectionViewModel,
    enrollment: EnrollmentViewModel,
    platform: MainScreenPlatform,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val active by connection.receiverBusy.collectAsStateWithLifecycle()
    val enrollmentState by enrollment.state.collectAsStateWithLifecycle()
    SettingsPage(state, active, enrollmentState) { action ->
        when (action) {
            is SettingsAction.SetMqttEnabled -> model.setMqttEnabled(action.enabled)
            is SettingsAction.SetDebugMenuEnabled -> model.setDebugMenuEnabled(action.enabled)
            is SettingsAction.SetThemeMode -> model.setThemeMode(action.mode)
            is SettingsAction.SetDisplayAlwaysOn -> model.setDisplayAlwaysOn(action.enabled)
            is SettingsAction.SetSmoothPosition -> model.setSmoothPosition(action.enabled)
            is SettingsAction.SetPhonePlacement -> model.setPhonePlacement(action.placement, action.profile)
            is SettingsAction.SetStationDiscoveryNotification -> model.setStationDiscoveryNotification(action.enabled)
            is SettingsAction.SetAppUpdateNotification -> model.setAppUpdateNotification(action.enabled)
            is SettingsAction.SetAutoConnect -> model.setAutoConnectOnPlugin(action.enabled)
            is SettingsAction.SetAutoRecord -> model.setAutoRecordOnPlugin(action.enabled)
            is SettingsAction.Save -> model.save(action.edit)
            SettingsAction.RevokeTxApproval -> platform.revokeTxApproval()
            SettingsAction.OpenBatterySettings -> platform.openBatteryOptimizationSettings()
            SettingsAction.ChooseAutoRecordFolder -> platform.chooseAutoRecordFolder()
            SettingsAction.EnrollBluetooth -> platform.requestBluetoothEnrollment()
        }
    }
}

@Composable
private fun DebugRoute(model: ConnectionViewModel, poti: PotiDebugViewModel) {
    val runtime by model.runtime.collectAsStateWithLifecycle()
    val mode by model.connectionMode.collectAsStateWithLifecycle()
    val potiState by poti.state.collectAsStateWithLifecycle()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let(poti::export)
    }
    val context = LocalContext.current
    LaunchedEffect(poti) {
        poti.exported.collect { written ->
            Toast.makeText(context, if (written) R.string.poti_export_done else R.string.poti_export_failed, Toast.LENGTH_LONG).show()
        }
    }
    DebugPage(
        status = runtime,
        connectionMode = mode,
        poti = potiState,
        onPotiAction = poti::onAction,
        onPotiExport = { export.launch(poti.suggestedExportName()) },
    )
}

@Composable
private fun PacketFlowRoute(pipeline: PipelineViewModel) {
    val state by pipeline.state.collectAsStateWithLifecycle()
    PipelinePage(state)
}
