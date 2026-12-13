package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ble.AdvertisingState
import com.example.ble.BleBondState
import com.example.ble.BleDeliveryStatus
import com.example.ble.BleDispatcherState
import com.example.ble.BleLogDirection
import com.example.ble.BleLogEntry
import com.example.ble.BleServerState
import com.example.ble.BleTransmissionRecord
import com.example.ble.ConnectedBleClient
import com.example.ui.BleDebugActions
import com.example.ui.theme.LocalEInkColors
import com.example.ui.theme.PacketMonoFamily
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LogTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US)

@Composable
fun BleDebugScreen(
    bleState: BleServerState,
    logs: List<BleLogEntry>,
    actions: BleDebugActions,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("ble_debug_log_list")
    ) {
        item(key = "summary_card") {
            GattServerSummaryCard(
                bleState = bleState,
                actions = actions
            )
        }

        item(key = "action_buttons") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                DebugActionButton(
                    label = stringResource(R.string.debug_send_test_utf8),
                    icon = Icons.Outlined.Send,
                    testTag = "debug_test_utf8_button",
                    onClick = actions.onSendTestUtf8,
                    modifier = Modifier.weight(1f)
                )
                DebugActionButton(
                    label = stringResource(R.string.debug_send_test_hid),
                    icon = Icons.Outlined.Keyboard,
                    testTag = "debug_test_hid_button",
                    onClick = actions.onSendTestHid,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    onClick = actions.onClearLogs,
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, eInk.hairline),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("debug_clear_logs_button")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteSweep,
                            contentDescription = stringResource(R.string.debug_clear),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Privacy-first diagnostic logging switch
        item(key = "verbose_logging_row") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
            ) {
                Text(
                    text = stringResource(R.string.debug_verbose_logging_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = bleState.activeConfig.verbosePayloadLogging,
                    onCheckedChange = actions.onToggleVerboseLogging,
                    colors = SwitchDefaults.colors(checkedTrackColor = eInk.vermilion),
                    modifier = Modifier.testTag("debug_verbose_logging_switch")
                )
            }
        }

        if (logs.isEmpty()) {
            item(key = "empty_logs") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = eInk.canvasPaper,
                    border = BorderStroke(1.dp, eInk.hairline)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BugReport,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = stringResource(R.string.debug_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        } else {
            items(logs, key = { it.id }) { entry ->
                val formattedTime = LogTimeFormatter.format(
                    Instant.ofEpochMilli(entry.timestampMs).atZone(ZoneId.systemDefault())
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = eInk.canvasPaper,
                    border = BorderStroke(1.dp, eInk.hairline)
                ) {
                    Box(modifier = Modifier.padding(10.dp)) {
                        BleLogRow(entry = entry, timeText = formattedTime)
                    }
                }
            }
        }
    }
}

@Composable
private fun GattServerSummaryCard(
    bleState: BleServerState,
    actions: BleDebugActions
) {
    val eInk = LocalEInkColors.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = eInk.canvasPaper,
        border = BorderStroke(1.dp, eInk.hairline)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.debug_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(
                        R.string.debug_packet_stats_v2,
                        bleState.totalPacketsSent,
                        bleState.totalPacketsFailed,
                        bleState.totalBytesSent
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("debug_packet_stats")
                )
            }

            val advText = when (val adv = bleState.advertisingState) {
                AdvertisingState.Idle -> stringResource(R.string.debug_adv_idle)
                AdvertisingState.Starting -> stringResource(R.string.debug_adv_starting)
                is AdvertisingState.Advertising ->
                    if (adv.includeCustomUuidInScanResponse) {
                        stringResource(R.string.debug_adv_with_uuid)
                    } else {
                        stringResource(R.string.debug_adv_name_only)
                    }

                is AdvertisingState.Error -> stringResource(R.string.debug_adv_error, adv.message)
            }
            Text(
                text = advText,
                style = MaterialTheme.typography.bodySmall,
                color = if (bleState.advertisingState is AdvertisingState.Error) {
                    eInk.vermilion
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )

            val servicesJoined = if (bleState.servicesRegistered.isEmpty()) {
                stringResource(R.string.debug_services_none)
            } else {
                bleState.servicesRegistered.joinToString(" · ")
            }
            Text(
                text = stringResource(R.string.debug_services_registered, servicesJoined),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            bleState.batteryLevelPercent?.let { pct ->
                Text(
                    text = stringResource(R.string.debug_battery_level, pct),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Desynchronized or transmission error banner with recovery action
            val desync = bleState.dispatcherState as? BleDispatcherState.Desynchronized
            val errBanner = desync?.let { stringResource(R.string.debug_dispatcher_desync, it.reason) }
                ?: bleState.lastTransmissionError
            if (errBanner != null) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = eInk.vermilionContainer,
                    border = BorderStroke(1.dp, eInk.vermilion),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("debug_error_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = errBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = eInk.onVermilionContainer,
                            modifier = Modifier.weight(1f)
                        )
                        if (desync != null) {
                            Surface(
                                onClick = actions.onRecoverLink,
                                shape = MaterialTheme.shapes.extraSmall,
                                color = eInk.vermilion,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 36.dp)
                                    .testTag("debug_recover_link_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.debug_action_recover),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = eInk.hairline)

            if (bleState.connectedClients.isEmpty()) {
                Text(
                    text = stringResource(R.string.debug_no_clients, bleState.displayDeviceName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    bleState.connectedClients.forEach { client ->
                        ConnectedClientRow(
                            client = client,
                            onToggleTrust = { actions.onToggleTrustDevice(client.address, !client.isTrusted) },
                            onSelectTarget = { actions.onSelectTargetDevice(client.address) }
                        )
                    }
                }
            }

            if (bleState.recentDeliveries.isNotEmpty()) {
                HorizontalDivider(color = eInk.hairline)
                Text(
                    text = stringResource(R.string.debug_delivery_section),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("debug_recent_deliveries")
                ) {
                    items(bleState.recentDeliveries.take(6), key = { it.id }) { rec ->
                        DeliveryStatusChip(record = rec)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedClientRow(
    client: ConnectedBleClient,
    onToggleTrust: () -> Unit,
    onSelectTarget: () -> Unit
) {
    val eInk = LocalEInkColors.current
    val bondLabel = when (client.bondState) {
        BleBondState.BONDED -> stringResource(R.string.debug_client_bonded)
        BleBondState.NONE -> stringResource(R.string.debug_client_unbonded)
        BleBondState.BONDING -> "BONDING"
        BleBondState.UNKNOWN -> "—"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("debug_client_row_${client.maskedAddress}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${client.name} (${client.maskedAddress})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${stringResource(R.string.debug_client_mtu, client.mtu, client.maxPayloadBytes)} · $bondLabel",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SubscriptionMiniChips(
                hidSubscribed = client.hidSubscribed,
                utf8Subscribed = client.utf8Subscribed
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                onClick = onToggleTrust,
                shape = MaterialTheme.shapes.extraSmall,
                color = if (client.isTrusted) MaterialTheme.colorScheme.surfaceVariant else eInk.vermilionContainer,
                border = BorderStroke(1.dp, if (client.isTrusted) eInk.hairline else eInk.vermilion),
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .testTag("debug_trust_button_${client.maskedAddress}")
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text(
                        text = if (client.isTrusted) {
                            stringResource(R.string.debug_client_untrust)
                        } else {
                            stringResource(R.string.debug_client_trust)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (client.isTrusted) MaterialTheme.colorScheme.onSurface else eInk.onVermilionContainer
                    )
                }
            }

            if (client.isTrusted) {
                Surface(
                    onClick = onSelectTarget,
                    shape = MaterialTheme.shapes.extraSmall,
                    color = if (client.isSelectedTarget) eInk.mossContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, if (client.isSelectedTarget) eInk.moss else eInk.hairline),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("debug_target_button_${client.maskedAddress}")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(
                            text = if (client.isSelectedTarget) {
                                stringResource(R.string.debug_client_target_active)
                            } else {
                                stringResource(R.string.debug_client_set_target)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (client.isSelectedTarget) eInk.onMossContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            } else {
                MiniChannelPill(
                    label = stringResource(R.string.debug_client_unauthorized_badge),
                    active = false,
                    activeBg = eInk.vermilionContainer,
                    activeFg = eInk.onVermilionContainer
                )
            }
        }
    }
}

@Composable
private fun DeliveryStatusChip(record: BleTransmissionRecord) {
    val eInk = LocalEInkColors.current
    val (bg, fg, label) = when (record.status) {
        BleDeliveryStatus.QUEUED -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "tx#${record.id} QUEUED"
        )
        BleDeliveryStatus.TRANSMITTING -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "tx#${record.id} TX…"
        )
        BleDeliveryStatus.TRANSMITTED -> Triple(
            eInk.mossContainer,
            eInk.onMossContainer,
            "tx#${record.id} STACK-OK"
        )
        BleDeliveryStatus.ACKNOWLEDGED -> Triple(
            eInk.mossContainer,
            eInk.onMossContainer,
            "tx#${record.id} ACK"
        )
        BleDeliveryStatus.FAILED -> Triple(
            eInk.vermilionContainer,
            eInk.onVermilionContainer,
            "tx#${record.id} FAIL"
        )
    }
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = bg,
        border = BorderStroke(1.dp, eInk.hairline)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun SubscriptionMiniChips(
    hidSubscribed: Boolean,
    utf8Subscribed: Boolean,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
    ) {
        MiniChannelPill(
            label = stringResource(R.string.debug_channel_hid),
            active = hidSubscribed,
            activeBg = eInk.mossContainer,
            activeFg = eInk.onMossContainer
        )
        MiniChannelPill(
            label = stringResource(R.string.debug_channel_utf8),
            active = utf8Subscribed,
            activeBg = eInk.mossContainer,
            activeFg = eInk.onMossContainer
        )
    }
}

@Composable
private fun MiniChannelPill(
    label: String,
    active: Boolean,
    activeBg: Color,
    activeFg: Color
) {
    val eInk = LocalEInkColors.current
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = if (active) activeBg else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, if (active) eInk.moss else eInk.hairline)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
            color = if (active) activeFg else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun DebugActionButton(
    label: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, eInk.hairline),
        modifier = modifier
            .height(48.dp)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BleLogRow(
    entry: BleLogEntry,
    timeText: String
) {
    val eInk = LocalEInkColors.current
    val (badgeBg, badgeFg) = when (entry.direction) {
        BleLogDirection.TX -> eInk.mossContainer to eInk.onMossContainer
        BleLogDirection.RX -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        BleLogDirection.SYS -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        BleLogDirection.ERR -> eInk.vermilionContainer to eInk.onVermilionContainer
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraSmall,
                color = badgeBg
            ) {
                Text(
                    text = "${entry.direction.name}:${entry.source}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = PacketMonoFamily,
                        fontWeight = FontWeight.Medium
                    ),
                    color = badgeFg,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = entry.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (entry.hexPayload.isNotEmpty()) {
            Text(
                text = entry.hexPayload,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider(
            color = eInk.hairline.copy(alpha = 0.6f),
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}
