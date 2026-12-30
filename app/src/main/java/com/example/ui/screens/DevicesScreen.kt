package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.DeviceFilterChip
import com.example.data.model.FilterMode
import com.example.data.model.RouterDevice
import com.example.ui.RouterUiState
import com.example.ui.components.MacBadge
import com.example.ui.components.RenameDeviceDialog
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TealPulse
import com.example.ui.theme.semantic

@Composable
fun DevicesScreen(
    uiState: RouterUiState,
    onSearchChanged: (String) -> Unit,
    onFilterChipSelected: (DeviceFilterChip) -> Unit,
    onRefresh: () -> Unit,
    onToggleBlock: (RouterDevice) -> Unit,
    onToggleTrust: (RouterDevice) -> Unit,
    onRenameDevice: (RouterDevice, String) -> Unit,
    onMarkAsThisDevice: (RouterDevice) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingDevice by remember { mutableStateOf<RouterDevice?>(null) }
    val semantic = MaterialTheme.semantic
    val isWhitelist = uiState.macFilterState.mode == FilterMode.WHITE

    val stats by remember(uiState.devices, uiState.blockedDevices, isWhitelist) {
        derivedStateOf {
            val total = uiState.devices.size
            val trusted = uiState.devices.count { it.isTrusted || it.isSelfDevice }
            val blocked = uiState.blockedDevices.size
            val unknown = uiState.devices.count {
                !it.isSelfDevice && !it.isTrusted && !it.isInRouterList
            }
            QuadStats(total, trusted, blocked, unknown)
        }
    }

    val offlineBlockedDevices by remember(uiState.blockedDevices, uiState.searchQuery, isWhitelist) {
        derivedStateOf {
            if (isWhitelist) emptyList()
            else {
                val q = uiState.searchQuery.trim().lowercase()
                uiState.blockedDevices.filter { d ->
                    !d.isOnline && (q.isEmpty() ||
                        d.displayName.lowercase().contains(q) ||
                        d.ip.lowercase().contains(q) ||
                        d.mac.lowercase().contains(q) ||
                        d.hostName.lowercase().contains(q) ||
                        d.ruleName.lowercase().contains(q))
                }
            }
        }
    }

    val filteredDevices by remember(
        uiState.devices,
        uiState.blockedDevices,
        uiState.searchQuery,
        uiState.activeFilterChip,
        isWhitelist
    ) {
        derivedStateOf {
            val q = uiState.searchQuery.trim().lowercase()
            val source = if (uiState.activeFilterChip == DeviceFilterChip.BLOCKED) {
                uiState.blockedDevices
            } else {
                uiState.devices
            }
            source.filter { d ->
                val chipMatch = when (uiState.activeFilterChip) {
                    DeviceFilterChip.ALL -> true
                    DeviceFilterChip.TRUSTED -> d.isTrusted || d.isSelfDevice
                    DeviceFilterChip.BLOCKED -> true
                    DeviceFilterChip.UNKNOWN -> !d.isTrusted && !d.isSelfDevice
                }
                val queryMatch = q.isEmpty() ||
                    d.displayName.lowercase().contains(q) ||
                    d.ip.lowercase().contains(q) ||
                    d.mac.lowercase().contains(q) ||
                    d.hostName.lowercase().contains(q) ||
                    d.ruleName.lowercase().contains(q)
                chipMatch && queryMatch
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Premium Network Overview Hero Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                shadowElevation = 4.dp,
                color = semantic.heroStart,
                border = BorderStroke(1.dp, TealPulse.copy(alpha = 0.22f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(semantic.heroStart, semantic.heroEnd)
                            )
                        )
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Network Overview",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = semantic.heroOnText
                                )
                                Text(
                                    text = if (uiState.sessionVerified) {
                                        if (uiState.autoRefreshEnabled) "Real-time silent monitoring active"
                                        else "Connected • Manual refresh mode"
                                    } else {
                                        "Waiting for verified router connection"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.heroOnMuted
                                )
                            }

                            val modeText = "${uiState.macFilterState.mode.routerValue} · ${if (uiState.macFilterState.enabled) "ON" else "OFF"}"
                            val modeAccent = if (uiState.macFilterState.enabled) {
                                if (isWhitelist) StatusOnline else TealPulse
                            } else {
                                Color(0xFFFFC15E)
                            }
                            StatusPill(
                                text = modeText,
                                containerColor = modeAccent.copy(alpha = 0.16f),
                                contentColor = modeAccent,
                                borderColor = modeAccent.copy(alpha = 0.35f),
                                leadingDot = true,
                                pulseDot = uiState.macFilterState.enabled
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HeroStatTile(
                                label = "Online",
                                value = stats.total.toString(),
                                accent = TealPulse,
                                icon = Icons.Rounded.Router,
                                modifier = Modifier.weight(1f),
                                onClick = { onFilterChipSelected(DeviceFilterChip.ALL) }
                            )
                            HeroStatTile(
                                label = "Trusted",
                                value = stats.trusted.toString(),
                                accent = StatusOnline,
                                icon = Icons.Rounded.Shield,
                                modifier = Modifier.weight(1f),
                                onClick = { onFilterChipSelected(DeviceFilterChip.TRUSTED) }
                            )
                            HeroStatTile(
                                label = "Blocked",
                                value = stats.blocked.toString(),
                                accent = Color(0xFFFF6B81),
                                icon = Icons.Rounded.Block,
                                modifier = Modifier.weight(1f),
                                onClick = { onFilterChipSelected(DeviceFilterChip.BLOCKED) }
                            )
                            HeroStatTile(
                                label = "Rules",
                                value = "${uiState.macFilterRules.size}/40",
                                accent = Color(0xFFFFC15E),
                                icon = Icons.Rounded.Security,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // Sleek Search Bar
        item {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchChanged,
                placeholder = { Text("Search device name, IP, or MAC...") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChanged("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedBorderColor = MaterialTheme.colorScheme.primary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("devices_search_input")
            )
        }

        // Filter Chips with Live Counts
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DeviceFilterChip.entries.forEach { chip ->
                    val count = when (chip) {
                        DeviceFilterChip.ALL -> stats.total
                        DeviceFilterChip.TRUSTED -> stats.trusted
                        DeviceFilterChip.BLOCKED -> stats.blocked
                        DeviceFilterChip.UNKNOWN -> uiState.devices.count { !it.isTrusted && !it.isSelfDevice }
                    }
                    val label = if (count > 0 || chip == DeviceFilterChip.BLOCKED) {
                        "${chip.label} · $count"
                    } else {
                        chip.label
                    }
                    val selected = uiState.activeFilterChip == chip
                    FilterChip(
                        selected = selected,
                        onClick = { onFilterChipSelected(chip) },
                        label = {
                            Text(
                                text = label,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (chip == DeviceFilterChip.BLOCKED) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            selectedLabelColor = if (chip == DeviceFilterChip.BLOCKED) {
                                semantic.blocked
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = if (chip == DeviceFilterChip.BLOCKED) {
                                semantic.blocked.copy(alpha = 0.4f)
                            } else {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                            }
                        ),
                        modifier = Modifier.testTag("filter_chip_${chip.name.lowercase()}")
                    )
                }
            }
        }

        // Empty state
        if (filteredDevices.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .background(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Devices,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (uiState.devices.isEmpty()) {
                                "No connected devices yet"
                            } else {
                                "No devices match this filter"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (uiState.devices.isEmpty()) {
                                "Tap the refresh icon in the top bar to scan your GS3101 router."
                            } else {
                                "Try clearing your search or switching back to \"All\"."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (uiState.devices.isEmpty()) {
                            OutlinedButton(
                                onClick = onRefresh,
                                enabled = !uiState.isBusy && !uiState.isManualRefreshing,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.padding(top = 6.dp)
                            ) {
                                Text("Scan Now")
                            }
                        }
                    }
                }
            }
        }

        // Section Header for Online Devices
        if (filteredDevices.isNotEmpty()) {
            item(key = "main_list_header") {
                val heading = when (uiState.activeFilterChip) {
                    DeviceFilterChip.BLOCKED -> "Blocked Devices (${filteredDevices.size})"
                    DeviceFilterChip.TRUSTED -> "Trusted Devices (${filteredDevices.size})"
                    DeviceFilterChip.UNKNOWN -> "Unknown Devices (${filteredDevices.size})"
                    DeviceFilterChip.ALL -> "Connected Devices (${filteredDevices.size})"
                }
                Text(
                    text = heading.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }

        // Device Cards
        items(filteredDevices, key = { "${if (it.isOnline) "on" else "off"}_${it.mac}" }) { device ->
            val isBlocked = if (isWhitelist) !device.isInRouterList else device.isInRouterList
            DeviceCard(
                device = device,
                isBlocked = isBlocked,
                isWhitelist = isWhitelist,
                isBusy = uiState.isBusy,
                onToggleBlock = { onToggleBlock(device) },
                onToggleTrust = { onToggleTrust(device) },
                onEditName = { editingDevice = device },
                onMarkSelf = { onMarkAsThisDevice(device) }
            )
        }

        // Disconnected (offline) blocked devices section below online list in "All" view
        if (uiState.activeFilterChip == DeviceFilterChip.ALL && offlineBlockedDevices.isNotEmpty()) {
            item(key = "offline_blocked_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Block,
                            contentDescription = null,
                            tint = semantic.blocked,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "BLOCKED DEVICES · OFFLINE (${offlineBlockedDevices.size})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = semantic.blocked
                        )
                    }
                }
            }
            items(offlineBlockedDevices, key = { "offline_blk_${it.mac}" }) { device ->
                DeviceCard(
                    device = device,
                    isBlocked = true,
                    isWhitelist = false,
                    isBusy = uiState.isBusy,
                    onToggleBlock = { onToggleBlock(device) },
                    onToggleTrust = { onToggleTrust(device) },
                    onEditName = { editingDevice = device },
                    onMarkSelf = { onMarkAsThisDevice(device) }
                )
            }
        }

        item { Spacer(Modifier.height(18.dp)) }
    }

    editingDevice?.let { target ->
        RenameDeviceDialog(
            initialName = target.customName.ifBlank { target.hostName },
            mac = target.mac,
            hostName = target.hostName,
            onDismiss = { editingDevice = null },
            onSave = { newName ->
                onRenameDevice(target, newName)
                editingDevice = null
            }
        )
    }
}

@Composable
private fun HeroStatTile(
    label: String,
    value: String,
    accent: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .background(accent.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono),
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f),
                maxLines = 1
            )
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = RoundedCornerShape(14.dp),
            color = Color.White.copy(alpha = 0.08f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            content = content
        )
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(14.dp),
            color = Color.White.copy(alpha = 0.08f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            content = content
        )
    }
}

@Composable
private fun DeviceCard(
    device: RouterDevice,
    isBlocked: Boolean,
    isWhitelist: Boolean,
    isBusy: Boolean,
    onToggleBlock: () -> Unit,
    onToggleTrust: () -> Unit,
    onEditName: () -> Unit,
    onMarkSelf: () -> Unit
) {
    val semantic = MaterialTheme.semantic
    val borderColor = when {
        device.isSelfDevice -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        isBlocked -> semantic.blocked.copy(alpha = 0.42f)
        device.isTrusted -> semantic.online.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    val isDesktop = remember(device.hostName, device.customName) {
        val label = "${device.displayName} ${device.hostName}".lowercase()
        label.contains("desktop") || label.contains("laptop") || label.contains("pc") || label.contains("macbook")
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_card_${device.mac}"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = if (device.isSelfDevice || isBlocked) 2.dp else 1.dp,
        border = BorderStroke(if (device.isSelfDevice) 1.25.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            color = when {
                                device.isSelfDevice -> MaterialTheme.colorScheme.primaryContainer
                                isBlocked -> MaterialTheme.colorScheme.errorContainer
                                device.isTrusted -> semantic.onlineContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = RoundedCornerShape(14.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when {
                            device.isSelfDevice -> Icons.Rounded.Shield
                            isBlocked -> Icons.Outlined.Block
                            isDesktop -> Icons.Rounded.Laptop
                            else -> Icons.Outlined.PhoneAndroid
                        },
                        contentDescription = null,
                        tint = when {
                            device.isSelfDevice -> MaterialTheme.colorScheme.primary
                            isBlocked -> semantic.blocked
                            device.isTrusted -> semantic.online
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = device.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        when {
                            device.isSelfDevice -> StatusPill(
                                text = "This Device",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                            isBlocked -> StatusPill(
                                text = if (!device.isOnline) "Offline" else "Blocked",
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = semantic.blocked,
                                leadingDot = true
                            )
                            device.isTrusted -> StatusPill(
                                text = "Trusted",
                                containerColor = semantic.onlineContainer,
                                contentColor = semantic.online
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                !device.isOnline && device.ip != "Offline" && device.ip.isNotBlank() -> "Last ${device.ip}"
                                !device.isOnline -> "Disconnected"
                                else -> device.ip
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        MacBadge(mac = device.mac)
                    }
                }

                IconButton(
                    onClick = onToggleTrust,
                    modifier = Modifier.testTag("trust_button_${device.mac}")
                ) {
                    Icon(
                        imageVector = if (device.isTrusted) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                        contentDescription = if (device.isTrusted) "Remove from trusted list" else "Add to trusted list",
                        tint = if (device.isTrusted) semantic.warning else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.75.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            )

            // Action row (48dp touch targets!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onEditName,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("rename_button_${device.mac}")
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Name")
                }

                if (!device.isSelfDevice && device.isOnline) {
                    OutlinedButton(
                        onClick = onMarkSelf,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("mark_self_button_${device.mac}")
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("This Device")
                    }
                }

                Spacer(Modifier.weight(1f))

                if (device.isSelfDevice) {
                    StatusPill(
                        text = "Protected",
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        leadingDot = true
                    )
                } else {
                    Button(
                        onClick = onToggleBlock,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isBlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            contentColor = if (isBlocked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("block_toggle_${device.mac}")
                    ) {
                        Icon(
                            imageVector = if (isBlocked) Icons.Rounded.CheckCircle else Icons.Outlined.Block,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = when {
                                isBlocked && isWhitelist -> "Allow"
                                isBlocked -> "Unblock"
                                else -> "Block"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

private data class QuadStats(val total: Int, val trusted: Int, val blocked: Int, val unknown: Int)
