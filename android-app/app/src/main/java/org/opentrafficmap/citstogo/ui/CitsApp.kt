package org.opentrafficmap.citstogo.ui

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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.opentrafficmap.citstogo.BuildConfig
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.components.AppHeader

/** Navigation chrome. The active destination owns its state subscription and screen actions. */
@Composable
internal fun CitsApp(
    chrome: AppChromeState,
    page: AppPage,
    onNavigate: (AppPage) -> Unit,
    onGrantApproval: () -> Unit,
    onDismissApproval: () -> Unit,
    confettiRun: Int,
    snackbar: SnackbarHostState,
    content: @Composable (Modifier) -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val visiblePages = remember(chrome.txApproved, chrome.debugMenuEnabled) {
        AppPage.entries.filter { it.visible(chrome.txApproved, chrome.debugMenuEnabled) }
    }
    val promptActive = chrome.approvalPrompt != TxApprovalPromptState.Hidden
    val mapPage = page == AppPage.Map || page == AppPage.DriverView
    val fullHeight = page == AppPage.IntersectionView || page == AppPage.DiscoveredStations ||
        page == AppPage.Logs || mapPage
    val edgeToEdgeMap = mapPage && !promptActive
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            ModalNavigationDrawer(
                drawerState = drawer,
                // Map gestures belong to the map while the drawer is closed.
                gesturesEnabled = promptActive || !mapPage || drawer.isOpen,
                drawerContent = {
                    ModalDrawerSheet(
                        // Lets an open drawer consume Back before the page handlers in CitsRoute.
                        drawerState = drawer,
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
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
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
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing),
            )
            ConfettiOverlay(run = confettiRun)
        }
    }
}

@Composable
private fun pageTitle(page: AppPage): String = when (page) {
    AppPage.Logs -> stringResource(R.string.logs_title)
    AppPage.PacketFlow -> stringResource(R.string.page_packet_flow)
    AppPage.DriverView -> stringResource(R.string.driver_title)
    else -> page.title
}
