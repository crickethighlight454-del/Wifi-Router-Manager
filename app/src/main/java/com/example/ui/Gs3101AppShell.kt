package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AppTab
import com.example.ui.components.ActionBlockingOverlay
import com.example.ui.components.FeedbackBanner
import com.example.ui.components.StatusPill
import com.example.ui.screens.DevicesScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.MoreScreen
import com.example.ui.screens.RequestSupportDialog
import com.example.ui.screens.RulesScreen
import com.example.ui.screens.SupportedRoutersDialog
import com.example.ui.screens.WebAdminFallbackScreen
import com.example.ui.screens.WifiScreen
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.semantic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Gs3101AppShell(
    uiState: RouterUiState,
    viewModel: RouterViewModel
) {
    // Shared modal overlays accessible from both Login and Dashboard
    if (uiState.showWebAdmin) {
        WebAdminFallbackScreen(
            initialUrl = uiState.webAdminUrl.ifBlank { uiState.routerUrl },
            adapterName = uiState.detectedAdapter?.displayName ?: uiState.activeAdapter.displayName,
            onClose = viewModel::closeWebAdmin,
            onRequestSupport = { url -> viewModel.openSupportDialog(url) }
        )
        if (uiState.showSupportDialog) {
            RequestSupportDialog(
                initialUrl = uiState.supportInitialUrl.ifBlank { uiState.routerUrl },
                isScanning = uiState.isScanningFingerprint,
                report = uiState.fingerprintReport,
                errorMessage = uiState.fingerprintError,
                onScan = viewModel::scanRouterFingerprint,
                onOpenWebAdmin = { url ->
                    viewModel.closeSupportDialog()
                    viewModel.openWebAdmin(url)
                },
                onDismiss = viewModel::closeSupportDialog
            )
        }
        return
    }

    if (!uiState.isLoggedIn) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background
        ) { innerPadding ->
            LoginScreen(
                uiState = uiState,
                onRouterUrlChanged = viewModel::onRouterUrlChanged,
                onUsernameChanged = viewModel::onUsernameChanged,
                onPasswordChanged = viewModel::onPasswordChanged,
                onSavePasswordToggled = viewModel::onSavePasswordToggled,
                onClearSavedPassword = viewModel::clearSavedPassword,
                onUseRouterJsLoginToggled = viewModel::onUseRouterJsLoginToggled,
                onAutoDetectClick = { viewModel.autoDetectRouter(overwriteSavedUrl = true) },
                onLoginClick = viewModel::login,
                onOpenWebAdmin = { viewModel.openWebAdmin(uiState.routerUrl) },
                onOpenAdapters = viewModel::openAdaptersDialog,
                onRequestSupport = { viewModel.openSupportDialog(uiState.routerUrl) },
                modifier = Modifier.padding(innerPadding)
            )
        }
        if (uiState.showSupportDialog) {
            RequestSupportDialog(
                initialUrl = uiState.supportInitialUrl.ifBlank { uiState.routerUrl },
                isScanning = uiState.isScanningFingerprint,
                report = uiState.fingerprintReport,
                errorMessage = uiState.fingerprintError,
                onScan = viewModel::scanRouterFingerprint,
                onOpenWebAdmin = { url ->
                    viewModel.closeSupportDialog()
                    viewModel.openWebAdmin(url)
                },
                onDismiss = viewModel::closeSupportDialog
            )
        }
        if (uiState.showAdaptersDialog) {
            SupportedRoutersDialog(
                currentRouterUrl = uiState.routerUrl,
                onOpenWebAdmin = { url -> viewModel.openWebAdmin(url) },
                onRequestSupport = { url -> viewModel.openSupportDialog(url) },
                onDismiss = viewModel::closeAdaptersDialog
            )
        }
        return
    }

    // Back from secondary tabs returns to Devices tab cleanly (ignored while blocking overlay is active)
    if (uiState.activeTab != AppTab.DEVICES && uiState.actionOverlay == null) {
        BackHandler {
            viewModel.selectTab(AppTab.DEVICES)
        }
    }

    val semantic = MaterialTheme.semantic
    val spinRotation = if (uiState.isManualRefreshing) {
        val transition = rememberInfiniteTransition(label = "manual_refresh_spin")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "spin_angle"
        )
        angle
    } else {
        0f
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        TopAppBar(
                            title = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                        ),
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.Router,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Column {
                                        Text(
                                            text = "Router Pulse",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${uiState.detectedModelName.ifBlank { uiState.activeAdapter.brand.substringBefore(" /") }} · ${uiState.routerUrl.removePrefix("http://").removePrefix("https://")}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            },
                            actions = {
                                // Calm status pill — NEVER flips to "Syncing..." during silent background auto-scan
                                val pillText = when {
                                    uiState.sessionVerified -> "Live · ${uiState.devices.size}"
                                    uiState.isBusy -> "Reconnecting"
                                    else -> "Offline"
                                }
                                val pillColor = when {
                                    uiState.sessionVerified -> semantic.online
                                    uiState.isBusy -> semantic.warning
                                    else -> semantic.blocked
                                }
                                StatusPill(
                                    text = pillText,
                                    containerColor = pillColor.copy(alpha = 0.13f),
                                    contentColor = pillColor,
                                    borderColor = pillColor.copy(alpha = 0.28f),
                                    leadingDot = true,
                                    pulseDot = uiState.sessionVerified
                                )
                                Spacer(Modifier.width(2.dp))
                                IconButton(
                                    onClick = { viewModel.refreshAllData(silent = false) },
                                    enabled = !uiState.isManualRefreshing && !uiState.isBusy,
                                    modifier = Modifier.testTag("topbar_refresh_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Refresh router status",
                                        tint = if (uiState.isManualRefreshing) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier
                                            .size(22.dp)
                                            .rotate(spinRotation)
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                titleContentColor = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        HorizontalDivider(
                            thickness = 0.75.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                },
                bottomBar = {
                    if (!useRail) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(
                                thickness = 0.75.dp,
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp
                            ) {
                                AppTab.entries.forEach { tab ->
                                    val selected = uiState.activeTab == tab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = {
                                            Icon(
                                                imageVector = tabIcon(tab, selected),
                                                contentDescription = tab.label
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = tab.label,
                                                maxLines = 1,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                        },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        ),
                                        modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = uiState.activeTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = tabIcon(tab, selected),
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag("rail_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                        // Silent background auto-scan: NO top progress bar flashes here.
                        FeedbackBanner(
                            message = uiState.bannerMessage,
                            isError = uiState.bannerIsError,
                            onDismiss = viewModel::dismissBanner,
                            actionLabel = if (!uiState.sessionVerified && uiState.bannerIsError) "Reconnect" else null,
                            onAction = if (!uiState.sessionVerified && uiState.bannerIsError) {
                                { viewModel.reconnectSession(isAuto = false) }
                            } else null
                        )

                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            when (uiState.activeTab) {
                                AppTab.DEVICES -> DevicesScreen(
                                    uiState = uiState,
                                    onSearchChanged = viewModel::onSearchQueryChanged,
                                    onFilterChipSelected = viewModel::onFilterChipSelected,
                                    onRefresh = { viewModel.refreshAllData(silent = false) },
                                    onToggleBlock = viewModel::toggleBlockDevice,
                                    onToggleTrust = viewModel::toggleTrusted,
                                    onRenameDevice = viewModel::saveCustomDeviceName,
                                    onMarkAsThisDevice = viewModel::markAsThisDevice
                                )
                                AppTab.RULES -> RulesScreen(
                                    uiState = uiState,
                                    onToggleFilterEnabled = viewModel::toggleFilterEnabled,
                                    onEnableSafeWhitelist = viewModel::enableSafeWhitelistMode,
                                    onSwitchToBlacklist = viewModel::switchToBlacklistMode,
                                    onBlockAllUnknown = viewModel::blockAllUnknownDevices,
                                    onAutoBlockNewChanged = viewModel::setAutoBlockNewDevices,
                                    onAddRule = viewModel::addManualMacRule,
                                    onDeleteRule = viewModel::deleteMacRule
                                )
                                AppTab.WIFI -> WifiScreen(
                                    uiState = uiState,
                                    onReloadWifi = viewModel::loadWifiConfig,
                                    onPreferWebViewChanged = viewModel::setPreferWebViewWifi,
                                    onSaveWifi = viewModel::saveWifiSettings
                                )
                                AppTab.MORE -> MoreScreen(
                                    uiState = uiState,
                                    onAutoRefreshEnabledChanged = viewModel::setAutoRefreshEnabled,
                                    onAutoRefreshSecondsChanged = viewModel::setAutoRefreshSeconds,
                                    onSaveAdminPassword = viewModel::saveAdminPassword,
                                    onAddWebsiteBlock = viewModel::addWebsiteBlock,
                                    onOpenWebAdmin = { viewModel.openWebAdmin(uiState.routerUrl) },
                                    onOpenAdapters = viewModel::openAdaptersDialog,
                                    onRequestSupport = { viewModel.openSupportDialog(uiState.routerUrl) },
                                    onClearLogs = viewModel::clearLogs,
                                    onLogout = viewModel::logout
                                )
                            }
                        }
                    }
                }
            }
        }

        // Full-screen blocking modal overlay locks all taps & back press so one request runs at a time
        ActionBlockingOverlay(state = uiState.actionOverlay)

        if (uiState.showSupportDialog) {
            RequestSupportDialog(
                initialUrl = uiState.supportInitialUrl.ifBlank { uiState.routerUrl },
                isScanning = uiState.isScanningFingerprint,
                report = uiState.fingerprintReport,
                errorMessage = uiState.fingerprintError,
                onScan = viewModel::scanRouterFingerprint,
                onOpenWebAdmin = { url ->
                    viewModel.closeSupportDialog()
                    viewModel.openWebAdmin(url)
                },
                onDismiss = viewModel::closeSupportDialog
            )
        }
        if (uiState.showAdaptersDialog) {
            SupportedRoutersDialog(
                currentRouterUrl = uiState.routerUrl,
                onOpenWebAdmin = { url -> viewModel.openWebAdmin(url) },
                onRequestSupport = { url -> viewModel.openSupportDialog(url) },
                onDismiss = viewModel::closeAdaptersDialog
            )
        }
    }
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.DEVICES -> if (selected) Icons.Rounded.Devices else Icons.Outlined.Devices
    AppTab.RULES -> if (selected) Icons.Rounded.Security else Icons.Outlined.Security
    AppTab.WIFI -> if (selected) Icons.Rounded.Wifi else Icons.Outlined.Wifi
    AppTab.MORE -> if (selected) Icons.Rounded.Tune else Icons.Outlined.Tune
}
