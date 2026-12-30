package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GppGood
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.FilterMode
import com.example.data.model.MacFilterRule
import com.example.data.router.Gs3101Protocol
import com.example.ui.RouterUiState
import com.example.ui.components.AddMacRuleDialog
import com.example.ui.components.MacBadge
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TealPulse
import com.example.ui.theme.semantic

@Composable
fun RulesScreen(
    uiState: RouterUiState,
    onToggleFilterEnabled: (Boolean) -> Unit,
    onEnableSafeWhitelist: () -> Unit,
    onSwitchToBlacklist: () -> Unit,
    onBlockAllUnknown: () -> Unit,
    onAutoBlockNewChanged: (Boolean) -> Unit,
    onAddRule: (name: String, mac: String) -> Unit,
    onDeleteRule: (MacFilterRule) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showWhitelistConfirm by remember { mutableStateOf(false) }
    var showBlockUnknownConfirm by remember { mutableStateOf(false) }
    var pendingDeleteRule by remember { mutableStateOf<MacFilterRule?>(null) }

    val semantic = MaterialTheme.semantic
    val isWhitelist = uiState.macFilterState.mode == FilterMode.WHITE
    val trustedList = uiState.aliases.filter { it.isTrusted || it.isSelfDevice }
    val ruleCount = uiState.macFilterRules.size

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hero Filter Mode Card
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
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(TealPulse.copy(alpha = 0.16f), RoundedCornerShape(14.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = TealPulse,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Router MAC Filter",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = semantic.heroOnText
                                )
                                Text(
                                    text = uiState.macFilterState.mode.displayLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.heroOnMuted
                                )
                            }
                            Switch(
                                checked = uiState.macFilterState.enabled,
                                onCheckedChange = onToggleFilterEnabled,
                                enabled = !uiState.isBusy,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = TealPulse
                                ),
                                modifier = Modifier.testTag("mac_filter_master_switch")
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val modeAccent = if (isWhitelist) StatusOnline else TealPulse
                            StatusPill(
                                text = "Mode: ${uiState.macFilterState.mode.routerValue}",
                                containerColor = modeAccent.copy(alpha = 0.18f),
                                contentColor = modeAccent,
                                borderColor = modeAccent.copy(alpha = 0.35f),
                                leadingDot = true,
                                pulseDot = uiState.macFilterState.enabled
                            )
                            StatusPill(
                                text = "$ruleCount / ${Gs3101Protocol.MAX_MAC_RULES} Rules",
                                containerColor = Color.White.copy(alpha = 0.10f),
                                contentColor = Color.White
                            )
                        }

                        LinearProgressIndicator(
                            progress = { (ruleCount.toFloat() / Gs3101Protocol.MAX_MAC_RULES).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(RoundedCornerShape(50)),
                            color = if (ruleCount >= 35) Color(0xFFFF6B81) else TealPulse,
                            trackColor = Color.White.copy(alpha = 0.14f),
                            strokeCap = StrokeCap.Round
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isWhitelist) {
                                OutlinedButton(
                                    onClick = onSwitchToBlacklist,
                                    enabled = !uiState.isBusy,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.32f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("switch_blacklist_button")
                                ) {
                                    Text("Switch to Blacklist", fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Button(
                                    onClick = { showWhitelistConfirm = true },
                                    enabled = !uiState.isBusy,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = TealPulse,
                                        contentColor = Color(0xFF00241D)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("enable_whitelist_button")
                                ) {
                                    Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Enable Whitelist", fontWeight = FontWeight.Bold)
                                }
                            }

                            OutlinedButton(
                                onClick = { showAddDialog = true },
                                enabled = !uiState.isBusy && ruleCount < Gs3101Protocol.MAX_MAC_RULES,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.30f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                modifier = Modifier.testTag("add_rule_button")
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add Rule", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        if (!isWhitelist) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.8f),
                    border = BorderStroke(1.dp, semantic.warning.copy(alpha = 0.28f))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = semantic.warning,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Safe Whitelist switches the filter OFF first, adds This Device & Trusted MACs, verifies every entry, then turns the filter ON.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }

        // Quick Protection Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Quick Protection",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Auto-block new unknown devices",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Runs silently during background scans (Blacklist mode only, skips This Device & Trusted).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = uiState.autoBlockNewDevices,
                            onCheckedChange = onAutoBlockNewChanged,
                            modifier = Modifier.testTag("auto_block_new_switch")
                        )
                    }

                    Button(
                        onClick = { showBlockUnknownConfirm = true },
                        enabled = !uiState.isBusy,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("block_all_unknown_button")
                    ) {
                        Icon(Icons.Outlined.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Block All Unknown Devices", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Trusted List Summary Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .background(semantic.warning.copy(alpha = 0.14f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = semantic.warning,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = "Trusted List (${trustedList.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (trustedList.isEmpty()) {
                        Text(
                            text = "Star devices in the Devices tab to mark them as Trusted. Trusted devices are always skipped during Block All Unknown.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        trustedList.forEachIndexed { idx, entity ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    thickness = 0.6.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = entity.customName.ifBlank { entity.lastSeenHost.ifBlank { "Trusted Device" } },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                if (entity.isSelfDevice) {
                                    StatusPill(
                                        text = "Self",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.primary
                                    )
                                }
                                MacBadge(mac = entity.mac)
                            }
                        }
                    }
                }
            }
        }

        // Router Rules Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.GppGood,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "SAVED ROUTER MAC RULES ($ruleCount)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (uiState.macFilterRules.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = "No MAC filter rules are currently saved on the router.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            val onlineByMac = uiState.devices.associateBy { it.mac.uppercase() }
            val aliasByMac = uiState.aliases.associateBy { it.mac.uppercase() }
            items(uiState.macFilterRules, key = { "${it.index}_${it.mac}" }) { rule ->
                val normMac = rule.mac.uppercase()
                val onlineDev = onlineByMac[normMac]
                val alias = aliasByMac[normMac]
                val displayTitle = alias?.customName?.takeIf { it.isNotBlank() }
                    ?: onlineDev?.hostName?.takeIf { it.isNotBlank() }
                    ?: rule.name.ifBlank { "Unnamed Device" }
                val ipLabel = when {
                    onlineDev != null -> onlineDev.ip
                    !alias?.lastSeenIp.isNullOrBlank() -> "Last ${alias!!.lastSeenIp}"
                    else -> "Offline"
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rule_card_${rule.mac}"),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 1.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(
                                        if (isWhitelist) semantic.onlineContainer else MaterialTheme.colorScheme.errorContainer,
                                        RoundedCornerShape(12.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${rule.index + 1}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                                    fontWeight = FontWeight.Bold,
                                    color = if (isWhitelist) semantic.online else semantic.blocked
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = displayTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    StatusPill(
                                        text = if (onlineDev != null) "Online" else "Offline",
                                        containerColor = if (onlineDev != null) semantic.onlineContainer
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = if (onlineDev != null) semantic.online
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = ipLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    MacBadge(mac = rule.mac)
                                }
                            }
                        }

                        HorizontalDivider(
                            thickness = 0.75.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusPill(
                                text = if (rule.enabled) "Rule Active" else "Rule Off",
                                containerColor = if (rule.enabled) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (rule.enabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                leadingDot = rule.enabled
                            )
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = { pendingDeleteRule = rule },
                                enabled = !uiState.isBusy,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isWhitelist) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    contentColor = if (isWhitelist) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("delete_rule_${rule.mac}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (isWhitelist) "Remove" else "Unblock",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(18.dp)) }
    }

    if (showAddDialog) {
        AddMacRuleDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { name, mac ->
                onAddRule(name, mac)
                showAddDialog = false
            }
        )
    }

    if (showWhitelistConfirm) {
        AlertDialog(
            onDismissRequest = { showWhitelistConfirm = false },
            title = { Text("Enable Safe Whitelist?") },
            text = {
                Text(
                    "This switches the router to Whitelist mode with the filter OFF first, adds This Device and ${trustedList.size} trusted MAC(s), verifies every entry, then turns the Whitelist filter ON."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showWhitelistConfirm = false
                        onEnableSafeWhitelist()
                    }
                ) { Text("Proceed Safely") }
            },
            dismissButton = {
                TextButton(onClick = { showWhitelistConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showBlockUnknownConfirm) {
        AlertDialog(
            onDismissRequest = { showBlockUnknownConfirm = false },
            title = { Text("Block All Unknown Devices?") },
            text = {
                Text(
                    "Every connected device NOT marked as Trusted or This Device will be added to the router MAC blocklist and verified. Maximum ${Gs3101Protocol.MAX_MAC_RULES} total rules apply."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBlockUnknownConfirm = false
                        onBlockAllUnknown()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Block Unknown") }
            },
            dismissButton = {
                TextButton(onClick = { showBlockUnknownConfirm = false }) { Text("Cancel") }
            }
        )
    }

    pendingDeleteRule?.let { rule ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRule = null },
            title = { Text(if (isWhitelist) "Remove MAC Rule?" else "Unblock Device?") },
            text = { Text("Remove ${rule.name} (${rule.mac}) from the GS3101 router list and verify removal?") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteRule = null
                        onDeleteRule(rule)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Confirm & Verify") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRule = null }) { Text("Cancel") }
            }
        )
    }
}
