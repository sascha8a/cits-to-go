package org.opentrafficmap.citstogo

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.ui.AppChromeState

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

    // Screens also resolve R.color tokens through LocalContext, so they switch palettes without recreation.
    CompositionLocalProvider(LocalContext provides context) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}

@Composable
private fun appThemeContext(baseContext: Context, darkTheme: Boolean): Context {
    val nightMask = Configuration.UI_MODE_NIGHT_MASK
    val wantedNight = if (darkTheme) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    val currentNight = baseContext.resources.configuration.uiMode and nightMask
    if (currentNight == wantedNight) return baseContext
    return remember(baseContext, darkTheme) {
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

/** Navigation chrome. The active destination owns its state subscription and screen actions. */
@Composable
internal fun CitsApp(
    chrome: AppChromeState,
    page: AppPage,
    onNavigate: (AppPage) -> Unit,
    onGrantApproval: () -> Unit,
    onDismissApproval: () -> Unit,
    confettiRun: Int,
    content: @Composable (Modifier) -> Unit,
) {
    val context = LocalContext.current
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val visiblePages = remember(chrome.txApproved, chrome.debugMenuEnabled) {
        AppPage.entries.filter { it.visible(chrome.txApproved, chrome.debugMenuEnabled) }
    }
    val promptActive = chrome.approvalPrompt != TxApprovalPromptState.Hidden
    val fullHeight = page == AppPage.IntersectionView || page == AppPage.DiscoveredStations ||
        page == AppPage.Logs || page == AppPage.Map
    val edgeToEdgeMap = page == AppPage.Map && !promptActive
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            ModalNavigationDrawer(
                drawerState = drawer,
                // Map gestures belong to the map while the drawer is closed.
                gesturesEnabled = promptActive || page != AppPage.Map || drawer.isOpen,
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
                            visiblePages.forEach { destination ->
                                NavigationDrawerItem(
                                    label = { Text(pageTitle(destination)) },
                                    selected = destination == page,
                                    onClick = {
                                        if (chrome.approvalPrompt == TxApprovalPromptState.Ready) onDismissApproval()
                                        onNavigate(destination)
                                        scope.launch { drawer.close() }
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
                val scroll = rememberScrollState()
                Column(
                    modifier = Modifier.fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(
                            when {
                                edgeToEdgeMap -> PaddingValues(top = 20.dp)
                                page == AppPage.Home && !promptActive -> PaddingValues(16.dp)
                                else -> PaddingValues(20.dp)
                            },
                        )
                        .then(if (promptActive || fullHeight) Modifier else Modifier.verticalScroll(scroll)),
                    verticalArrangement = Arrangement.spacedBy(if (page == AppPage.Home) 10.dp else 14.dp),
                ) {
                    AppHeader(
                        title = if (promptActive) "TX Approval" else pageTitle(page),
                        onOpenMenu = { scope.launch { drawer.open() } },
                        subtitle = when {
                            promptActive -> "Regulated 5.9 GHz ITS transmission"
                            page == AppPage.About -> "Version ${BuildConfig.VERSION_NAME}"
                            else -> null
                        },
                        modifier = if (edgeToEdgeMap) Modifier.padding(horizontal = 20.dp) else Modifier,
                    )
                    if (promptActive) {
                        TxApprovalScreen(
                            state = chrome.approvalPrompt,
                            onGrantApproval = onGrantApproval,
                            onDismiss = onDismissApproval,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        content(if (fullHeight) Modifier.weight(1f) else Modifier)
                    }
                }
            }
            ConfettiOverlay(run = confettiRun)
        }
    }
}

@Composable
private fun pageTitle(page: AppPage): String =
    if (page == AppPage.Logs) stringResource(R.string.logs_title) else page.title
