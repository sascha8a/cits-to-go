package org.opentrafficmap.citstogo

import org.opentrafficmap.citstogo.AppPage
import org.opentrafficmap.citstogo.ActivityLogEntry
import org.opentrafficmap.citstogo.ActivityLevel
import org.opentrafficmap.citstogo.DevicePosition
import org.opentrafficmap.citstogo.FirmwareFlashingState
import org.opentrafficmap.citstogo.FlashingPage
import org.opentrafficmap.citstogo.flashing.FirmwareFlashLogEntry
import org.opentrafficmap.citstogo.flashing.FirmwareRelease
import org.opentrafficmap.citstogo.cam.VehicleDimensions
import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot
import org.opentrafficmap.citstogo.livemap.LiveMapSnapshot
import org.opentrafficmap.citstogo.IntersectionSortMode
import org.opentrafficmap.citstogo.TxApprovalPromptState
import org.opentrafficmap.citstogo.BuildConfig

import org.opentrafficmap.citstogo.data.*
import org.opentrafficmap.citstogo.bridge.ConnectionMode
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.station.DiscoveredStation
import org.opentrafficmap.citstogo.station.StationColumn
import org.opentrafficmap.citstogo.station.StationTableState

@Composable
fun CitsTheme(themeMode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val darkTheme = resolveDarkTheme(themeMode, isSystemInDarkTheme())
    val baseContext = LocalContext.current
    val context = appThemeContext(baseContext, darkTheme)
    fun paletteColor(resId: Int) = Color(ContextCompat.getColor(context, resId))

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = paletteColor(R.color.primary),
            onPrimary = paletteColor(R.color.on_primary),
            primaryContainer = paletteColor(R.color.primary_container),
            onPrimaryContainer = paletteColor(R.color.on_primary_container),
            secondary = paletteColor(R.color.secondary),
            onSecondary = paletteColor(R.color.on_secondary),
            secondaryContainer = paletteColor(R.color.secondary_container),
            onSecondaryContainer = paletteColor(R.color.on_secondary_container),
            tertiary = paletteColor(R.color.tertiary),
            onTertiary = paletteColor(R.color.on_tertiary),
            tertiaryContainer = paletteColor(R.color.tertiary_container),
            background = paletteColor(R.color.background),
            onBackground = paletteColor(R.color.on_surface),
            surface = paletteColor(R.color.surface),
            onSurface = paletteColor(R.color.on_surface),
            surfaceVariant = paletteColor(R.color.surface_variant),
            onSurfaceVariant = paletteColor(R.color.on_surface_variant),
            surfaceContainerLowest = paletteColor(R.color.surface_container_lowest),
            surfaceContainerLow = paletteColor(R.color.surface_container_low),
            surfaceContainer = paletteColor(R.color.surface_container),
            surfaceContainerHigh = paletteColor(R.color.surface_container_high),
            surfaceContainerHighest = paletteColor(R.color.surface_container_highest),
            error = paletteColor(R.color.error),
            onError = paletteColor(R.color.on_error),
            errorContainer = paletteColor(R.color.error_container),
            onErrorContainer = paletteColor(R.color.on_error_container),
            outline = paletteColor(R.color.border),
            outlineVariant = paletteColor(R.color.divider),
        )
    } else {
        lightColorScheme(
            primary = paletteColor(R.color.primary),
            onPrimary = paletteColor(R.color.on_primary),
            primaryContainer = paletteColor(R.color.primary_container),
            onPrimaryContainer = paletteColor(R.color.on_primary_container),
            secondary = paletteColor(R.color.secondary),
            onSecondary = paletteColor(R.color.on_secondary),
            secondaryContainer = paletteColor(R.color.secondary_container),
            onSecondaryContainer = paletteColor(R.color.on_secondary_container),
            tertiary = paletteColor(R.color.tertiary),
            onTertiary = paletteColor(R.color.on_tertiary),
            tertiaryContainer = paletteColor(R.color.tertiary_container),
            background = paletteColor(R.color.background),
            onBackground = paletteColor(R.color.on_surface),
            surface = paletteColor(R.color.surface),
            onSurface = paletteColor(R.color.on_surface),
            surfaceVariant = paletteColor(R.color.surface_variant),
            onSurfaceVariant = paletteColor(R.color.on_surface_variant),
            surfaceContainerLowest = paletteColor(R.color.surface_container_lowest),
            surfaceContainerLow = paletteColor(R.color.surface_container_low),
            surfaceContainer = paletteColor(R.color.surface_container),
            surfaceContainerHigh = paletteColor(R.color.surface_container_high),
            surfaceContainerHighest = paletteColor(R.color.surface_container_highest),
            error = paletteColor(R.color.error),
            onError = paletteColor(R.color.on_error),
            errorContainer = paletteColor(R.color.error_container),
            onErrorContainer = paletteColor(R.color.on_error_container),
            outline = paletteColor(R.color.border),
            outlineVariant = paletteColor(R.color.divider),
        )
    }

    val view = LocalView.current
    LaunchedEffect(darkTheme) {
        applyStatusBarAppearance(view, darkTheme)
    }

    // All screen composables resolve their R.color tokens through LocalContext, so providing the
    // night-override context here flips the entire palette live without recreating the activity.
    CompositionLocalProvider(LocalContext provides context) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}

/**
 * Returns a context serving the night colour palette when [darkTheme] differs from the device's
 * current night mode, and [baseContext] unchanged when they agree. The override uses the same
 * configuration mechanism AppCompat employs for per-app night mode.
 */
@Composable
private fun appThemeContext(baseContext: Context, darkTheme: Boolean): Context {
    val nightMask = Configuration.UI_MODE_NIGHT_MASK
    val wantedNight = if (darkTheme) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    val currentNight = baseContext.resources.configuration.uiMode and nightMask
    if (currentNight == wantedNight) return baseContext
    return remember(baseContext, darkTheme) {
        // Theme resource id 0 keeps the theme of the wrapped base context.
        ContextThemeWrapper(baseContext, 0).apply {
            applyOverrideConfiguration(
                Configuration(baseContext.resources.configuration).apply {
                    uiMode = (uiMode and nightMask.inv()) or wantedNight
                },
            )
        }
    }
}

@Suppress("DEPRECATION")
private fun applyStatusBarAppearance(view: View, darkTheme: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val lightIcons = if (darkTheme) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
        view.windowInsetsController?.setSystemBarsAppearance(
            lightIcons,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
        )
    } else {
        val flag = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        view.systemUiVisibility = if (darkTheme) view.systemUiVisibility and flag.inv() else view.systemUiVisibility or flag
    }
}

@Composable
fun CitsApp(
    devices: List<android.hardware.usb.UsbDevice>,
    selectedDeviceName: String?,
    onSelectDevice: (String) -> Unit,
    connectionMode: ConnectionMode,
    onConnectionModeChange: (ConnectionMode) -> Unit,
    mqttUri: String,
    onMqttUriChange: (String) -> Unit,
    mqttEnabled: Boolean,
    onMqttEnabledChange: (Boolean) -> Unit,
    nodeId: String,
    onNodeIdChange: (String) -> Unit,
    maxQueueLength: String,
    onMaxQueueLengthChange: (String) -> Unit,
    maxQueueAgeSeconds: String,
    onMaxQueueAgeSecondsChange: (String) -> Unit,
    status: SessionRuntime,
    discoveredStations: List<DiscoveredStation>,
    stationTableState: StationTableState,
    onStationTableStateChange: (StationTableState) -> Unit,
    onStationColumnWidthChange: (StationColumn, Int) -> Unit,
    onStationColumnWidthChangeFinished: () -> Unit,
    onClearDiscoveredStations: (includeRoadSideUnits: Boolean) -> Unit,
    logLine: String,
    intersectionSnapshots: List<IntersectionSnapshot>,
    liveMapSnapshot: LiveMapSnapshot?,
    mapStationTimeoutSeconds: Int,
    roadSideUnits: List<DiscoveredStation>,
    mapHistoryShown: Boolean,
    onMapHistoryShownChange: (Boolean) -> Unit,
    mapHistoryDays: Int,
    intersectionSortMode: IntersectionSortMode,
    onIntersectionSortModeChange: (IntersectionSortMode) -> Unit,
    currentPosition: DevicePosition?,
    bluetoothEnrollmentRunning: Boolean,
    bluetoothEnrollmentMessage: String,
    bluetoothEnrollmentError: Boolean,
    onRefresh: () -> Unit,
    onEnrollBluetooth: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onStartPcap: () -> Unit,
    onStopPcap: () -> Unit,
    onStartReplay: () -> Unit,
    onStopReplay: () -> Unit,
    camIntervalMs: String,
    onCamIntervalChange: (String) -> Unit,
    camRandomizationEnabled: Boolean,
    onCamRandomizationEnabledChange: (Boolean) -> Unit,
    camRandomizationIntervalSeconds: String,
    onCamRandomizationIntervalChange: (String) -> Unit,
    onConfigureCam: (Boolean) -> Unit,
    sremProfile: SremProfile,
    onSelectVehicleProfile: (SremProfile) -> Unit,
    vehicleDimensions: Map<SremProfile, VehicleDimensions>,
    onSaveVehicleDimensions: (SremProfile, VehicleDimensions) -> Unit,
    txApproved: Boolean,
    debugMenuEnabled: Boolean,
    onDebugMenuEnabledChange: (Boolean) -> Unit,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    displayAlwaysOnEnabled: Boolean,
    onDisplayAlwaysOnEnabledChange: (Boolean) -> Unit,
    batteryOptimizationIgnored: Boolean,
    onOpenBatteryOptimizationSettings: () -> Unit,
    stationDiscoveryNotificationEnabled: Boolean,
    onStationDiscoveryNotificationChange: (Boolean) -> Unit,
    appUpdateNotificationEnabled: Boolean,
    onAppUpdateNotificationChange: (Boolean) -> Unit,
    autoConnectOnPluginEnabled: Boolean,
    onAutoConnectOnPluginChange: (Boolean) -> Unit,
    autoRecordOnPluginEnabled: Boolean,
    onAutoRecordOnPluginChange: (Boolean) -> Unit,
    autoRecordFolderLabel: String,
    onChooseAutoRecordFolder: () -> Unit,
    txApprovalPromptState: TxApprovalPromptState,
    onGrantTxApproval: () -> Unit,
    onDismissTxApproval: () -> Unit,
    onFinishTxApproval: () -> Unit,
    onRevokeTxApproval: () -> Unit,
    onSendSrem: (IntersectionSnapshot, Int, Int) -> Unit,
    onIntersectionLocationActiveChange: (Boolean) -> Unit,
    flashingState: FirmwareFlashingState,
    flashingLog: List<FirmwareFlashLogEntry>,
    onFlashingPageActive: (Boolean) -> Unit,
    onRetryFirmwareRelease: () -> Unit,
    onSelectFirmwareRelease: (FirmwareRelease) -> Unit,
    onChooseCustomFirmware: () -> Unit,
    onUseReleaseFirmware: () -> Unit,
    onFlashFirmware: () -> Unit,
    onSaveSettings: (String, String, String, String, SremProfile, String, String) -> Unit,
) {
    val context = LocalContext.current
    var selectedPage by rememberSaveable { mutableStateOf(AppPage.Home) }
    // Keeps the camera of the Map page while other pages are shown.
    val mapPageState = rememberSaveableStateHolder()
    // A station of the discovery table that the Map page shows until it is left.
    var mapFocusStation by rememberSaveable { mutableStateOf<DiscoveredStation?>(null) }
    var confettiRun by rememberSaveable { mutableStateOf(0) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val recentActivity = remember { mutableStateListOf<ActivityLogEntry>() }
    var lastActivityLogLine by remember { mutableStateOf("") }
    var lastActivityError by remember { mutableStateOf("") }
    
    LaunchedEffect(logLine, status.lastError) {
        fun append(message: String, forcedLevel: ActivityLevel? = null) {
            val trimmed = message.trim()
            if (trimmed.isBlank() || trimmed.startsWith("Packet ", ignoreCase = true)) return
            val level = forcedLevel ?: activityLevelFor(trimmed)
            recentActivity.add(
                0,
                ActivityLogEntry(
                    timestamp = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")),
                    level = level,
                    message = humanizeActivityMessage(trimmed),
                ),
            )
            while (recentActivity.size > 40) recentActivity.removeAt(recentActivity.lastIndex)
        }
        if (logLine != lastActivityLogLine) {
            append(logLine)
            lastActivityLogLine = logLine
        }
        if (status.lastError != lastActivityError) {
            append(status.lastError, ActivityLevel.ERROR)
            lastActivityError = status.lastError
        }
    }
    
    val visiblePages = remember(txApproved, debugMenuEnabled) {
        AppPage.entries.filter { it.visible(txApproved, debugMenuEnabled) }
    }
    
    // The profiles whose CAMs report a trailer; their icons outside the map show it, the map draws the own trailer itself.
    val trailerProfiles = remember(vehicleDimensions) {
        SremProfile.entries.filterTo(mutableSetOf()) { VehicleDimensions.of(it, vehicleDimensions).reportsTrailer }
    }

    LaunchedEffect(txApproved, debugMenuEnabled) {
        if (selectedPage !in visiblePages) selectedPage = AppPage.Home
    }
    
    LaunchedEffect(selectedPage) {
        onIntersectionLocationActiveChange(selectedPage == AppPage.IntersectionView || selectedPage == AppPage.Map)
        onFlashingPageActive(selectedPage == AppPage.Flashing)
        if (selectedPage != AppPage.Map) mapFocusStation = null
    }
    
    LaunchedEffect(txApprovalPromptState) {
        if (txApprovalPromptState == TxApprovalPromptState.Granting) {
            delay(500L)
            selectedPage = AppPage.Home
            onFinishTxApproval()
            confettiRun += 1
        }
    }

    val txPromptActive = txApprovalPromptState != TxApprovalPromptState.Hidden
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            ModalNavigationDrawer(
                drawerState = drawerState,
                // Child controls reserve their gestures by consuming pointer changes. Do not
                // reconfigure the drawer's drag detector in the middle of a slider gesture.
                // The Map page has no sliders: there, swipes pan the map, the menu button opens the
                // drawer and swipes close it. The TX approval screen replaces the map.
                gesturesEnabled = txPromptActive || selectedPage != AppPage.Map || drawerState.isOpen,
                drawerContent = {
                    ModalDrawerSheet(
                        modifier = Modifier.fillMaxHeight(),
                        drawerContainerColor = MaterialTheme.colorScheme.surface,
                        drawerContentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Text(
                            "C-ITS to go",
                            modifier = Modifier.padding(20.dp),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            visiblePages.forEach { page ->
                                NavigationDrawerItem(
                                    label = { Text(if (page == AppPage.Logs) stringResource(R.string.logs_title) else page.title) },
                                    selected = page == selectedPage,
                                    onClick = {
                                        if (txApprovalPromptState == TxApprovalPromptState.Ready) {
                                            onDismissTxApproval()
                                        }
                                        selectedPage = page
                                        scope.launch { drawerState.close() }
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    colors = NavigationDrawerItemDefaults.colors(
                                        selectedContainerColor = Color(ContextCompat.getColor(context, R.color.primary_container)),
                                        unselectedContainerColor = MaterialTheme.colorScheme.surface,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        unselectedTextColor = MaterialTheme.colorScheme.secondary,
                                    ),
                                )
                            }
                        }
                    }
                },
            ) {
                val mainScrollState = rememberScrollState()
                // The map reaches the edges of the screen; only its header keeps the margin of the pages.
                val edgeToEdgeMap = selectedPage == AppPage.Map && !txPromptActive
                val contentModifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(
                        when {
                            edgeToEdgeMap -> PaddingValues(top = 20.dp)
                            selectedPage == AppPage.Home && !txPromptActive -> PaddingValues(16.dp)
                            else -> PaddingValues(20.dp)
                        },
                    )
                    .then(
                        if (
                            txPromptActive ||
                            selectedPage == AppPage.IntersectionView ||
                            selectedPage == AppPage.DiscoveredStations ||
                            selectedPage == AppPage.Logs ||
                            selectedPage == AppPage.Map
                        ) {
                            Modifier
                        } else {
                            Modifier.verticalScroll(mainScrollState)
                        },
                    )
                Column(
                    modifier = contentModifier,
                    verticalArrangement = Arrangement.spacedBy(if (selectedPage == AppPage.Home) 10.dp else 14.dp),
                ) {
                    val headerSubtitle = when {
                        txPromptActive -> "Regulated 5.9 GHz ITS transmission"
                        selectedPage == AppPage.About -> "Version ${BuildConfig.VERSION_NAME}"
                        else -> null
                    }
                    AppHeader(
                        title = when {
                            txPromptActive -> "TX Approval"
                            selectedPage == AppPage.Logs -> stringResource(R.string.logs_title)
                            else -> selectedPage.title
                        },
                        onOpenMenu = { scope.launch { drawerState.open() } },
                        subtitle = headerSubtitle,
                        modifier = if (edgeToEdgeMap) Modifier.padding(horizontal = 20.dp) else Modifier,
                    )
                    if (txPromptActive) {
                        TxApprovalScreen(
                            state = txApprovalPromptState,
                            onGrantApproval = onGrantTxApproval,
                            onDismiss = onDismissTxApproval,
                            modifier = Modifier.weight(1f),
                        )
                    } else when (selectedPage) {
                        AppPage.Home -> HomePage(
                            devices = devices,
                            selectedDeviceName = selectedDeviceName,
                            onSelectDevice = onSelectDevice,
                            connectionMode = connectionMode,
                            onConnectionModeChange = onConnectionModeChange,
                            status = status,
                            onRefresh = onRefresh,
                            onStart = onStart,
                            onStop = onStop,
                            onStartPcap = onStartPcap,
                            onStopPcap = onStopPcap,
                            onStartReplay = onStartReplay,
                            onStopReplay = onStopReplay,
                            onOpenDiscoveredStations = { selectedPage = AppPage.DiscoveredStations },
                            vehicleProfile = sremProfile.takeIf { txApproved },
                            vehicleProfileTrailer = sremProfile in trailerProfiles,
                            onOpenVehicleProfile = { selectedPage = AppPage.CamBroadcast },
                        )
                        AppPage.DiscoveredStations -> DiscoveredStationsPage(
                            stations = discoveredStations,
                            tableState = stationTableState,
                            onTableStateChange = onStationTableStateChange,
                            onColumnWidthChange = onStationColumnWidthChange,
                            onColumnWidthChangeFinished = onStationColumnWidthChangeFinished,
                            onClearStations = onClearDiscoveredStations,
                            onShowOnMap = { station ->
                                // The history shows road side units, so their own marker can carry the card.
                                if (station.roadSideUnit) onMapHistoryShownChange(true)
                                mapFocusStation = station
                                selectedPage = AppPage.Map
                            },
                            modifier = Modifier.weight(1f),
                        )
                        AppPage.CamBroadcast -> CamBroadcastPage(
                            status = status,
                            logLine = logLine,
                            intervalMs = camIntervalMs,
                            onIntervalChange = onCamIntervalChange,
                            // The menu that unlocks the stress-test range also decides what the page
                            // says about an interval below the standard.
                            debugMenuEnabled = debugMenuEnabled,
                            randomizationEnabled = camRandomizationEnabled,
                            onRandomizationEnabledChange = onCamRandomizationEnabledChange,
                            randomizationIntervalSeconds = camRandomizationIntervalSeconds,
                            onRandomizationIntervalChange = onCamRandomizationIntervalChange,
                            onConfigure = onConfigureCam,
                            vehicleProfile = sremProfile,
                            trailerProfiles = trailerProfiles,
                            onVehicleProfileChange = onSelectVehicleProfile,
                        )
                        AppPage.IntersectionView -> IntersectionViewPage(
                            snapshots = intersectionSnapshots,
                            sortMode = intersectionSortMode,
                            onSortModeChange = onIntersectionSortModeChange,
                            status = status,
                            currentPosition = currentPosition,
                            txApproved = txApproved,
                            sremProfile = sremProfile,
                            onSendSrem = onSendSrem,
                            modifier = Modifier.weight(1f),
                        )
                        AppPage.Map -> {
                            val mapModifier = Modifier.weight(1f)
                            // The size that the CAMs carry, as MainActivity sends it to the service.
                            val ownDimensions = VehicleDimensions.of(sremProfile, vehicleDimensions)
                            mapPageState.SaveableStateProvider(AppPage.Map.name) {
                                MapPage(
                                    snapshot = liveMapSnapshot,
                                    stationTimeoutMs = mapStationTimeoutSeconds * 1_000L,
                                    roadSideUnits = roadSideUnits,
                                    historyShown = mapHistoryShown,
                                    onHistoryShownChange = onMapHistoryShownChange,
                                    historyDays = mapHistoryDays,
                                    // The latest row of the station, so that its card keeps updating.
                                    focusStation = mapFocusStation?.let { focus ->
                                        discoveredStations.firstOrNull { it.macAddress == focus.macAddress }
                                            ?: roadSideUnits.firstOrNull { it.macAddress == focus.macAddress }
                                            ?: focus
                                    },
                                    onFocusStationCleared = { mapFocusStation = null },
                                    ownVehicleProfile = sremProfile.takeIf { status.tx.camEnabled },
                                    ownTrailer = status.tx.camEnabled && ownDimensions.reportsTrailer,
                                    currentPosition = currentPosition,
                                    darkTheme = resolveDarkTheme(themeMode, isSystemInDarkTheme()),
                                    receiving = status.source.active,
                                    modifier = mapModifier,
                                )
                            }
                        }
                        AppPage.Flashing -> FlashingPage(
                            state = flashingState,
                            log = flashingLog,
                            bridgeRunning = status.source.active,
                            onRetryRelease = onRetryFirmwareRelease,
                            onSelectRelease = onSelectFirmwareRelease,
                            onChooseCustomFirmware = onChooseCustomFirmware,
                            onUseReleaseFirmware = onUseReleaseFirmware,
                            onFlash = onFlashFirmware,
                        )
                        AppPage.Settings -> SettingsPage(
                            mqttUri = mqttUri,
                            mqttEnabled = mqttEnabled,
                            onMqttEnabledChange = onMqttEnabledChange,
                            nodeId = nodeId,
                            maxQueueLength = maxQueueLength,
                            maxQueueAgeSeconds = maxQueueAgeSeconds,
                            mapStationTimeoutSeconds = mapStationTimeoutSeconds,
                            mapHistoryDays = mapHistoryDays,
                            vehicleDimensions = vehicleDimensions,
                            onSaveVehicleDimensions = onSaveVehicleDimensions,
                            txApproved = txApproved,
                            sremProfile = sremProfile,
                            bridgeRunning = status.source.active,
                            bluetoothEnrollmentRunning = bluetoothEnrollmentRunning,
                            bluetoothEnrollmentMessage = bluetoothEnrollmentMessage,
                            bluetoothEnrollmentError = bluetoothEnrollmentError,
                            debugMenuEnabled = debugMenuEnabled,
                            onDebugMenuEnabledChange = onDebugMenuEnabledChange,
                            themeMode = themeMode,
                            onThemeModeChange = onThemeModeChange,
                            displayAlwaysOnEnabled = displayAlwaysOnEnabled,
                            onDisplayAlwaysOnEnabledChange = onDisplayAlwaysOnEnabledChange,
                            batteryOptimizationIgnored = batteryOptimizationIgnored,
                            onOpenBatteryOptimizationSettings = onOpenBatteryOptimizationSettings,
                            stationDiscoveryNotificationEnabled = stationDiscoveryNotificationEnabled,
                            onStationDiscoveryNotificationChange = onStationDiscoveryNotificationChange,
                            appUpdateNotificationEnabled = appUpdateNotificationEnabled,
                            onAppUpdateNotificationChange = onAppUpdateNotificationChange,
                            autoConnectOnPluginEnabled = autoConnectOnPluginEnabled,
                            onAutoConnectOnPluginChange = onAutoConnectOnPluginChange,
                            autoRecordOnPluginEnabled = autoRecordOnPluginEnabled,
                            onAutoRecordOnPluginChange = onAutoRecordOnPluginChange,
                            autoRecordFolderLabel = autoRecordFolderLabel,
                            onChooseAutoRecordFolder = onChooseAutoRecordFolder,
                            onEnrollBluetooth = onEnrollBluetooth,
                            onRevokeTxApproval = onRevokeTxApproval,
                            onSave = { updatedMqttUri, updatedNodeId, updatedMaxQueueLength, updatedMaxQueueAgeSeconds, updatedSremProfile, updatedMapStationTimeoutSeconds, updatedMapHistoryDays ->
                                onMqttUriChange(updatedMqttUri)
                                onNodeIdChange(updatedNodeId)
                                onMaxQueueLengthChange(updatedMaxQueueLength)
                                onMaxQueueAgeSecondsChange(updatedMaxQueueAgeSeconds)
                                // Like a switch on the CAM page, so that a running broadcast takes the new profile over.
                                if (updatedSremProfile != sremProfile) onSelectVehicleProfile(updatedSremProfile)
                                onSaveSettings(
                                    updatedMqttUri,
                                    updatedNodeId,
                                    updatedMaxQueueLength,
                                    updatedMaxQueueAgeSeconds,
                                    updatedSremProfile,
                                    updatedMapStationTimeoutSeconds,
                                    updatedMapHistoryDays,
                                )
                            },
                        )
                        AppPage.Debug -> DebugPage(
                            status = status,
                            connectionMode = connectionMode,
                        )
                        AppPage.About -> AboutPage()
                        AppPage.Logs -> LogsPage(Modifier.weight(1f))
                    }
                }
            }
            ConfettiOverlay(run = confettiRun)
        }
    }
}
