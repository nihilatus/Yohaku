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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.example.ble.BleLogDirection
import com.example.ble.BleLogEntry
import com.example.ble.BleServerState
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

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        GattServerSummaryCard(bleState = bleState)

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

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = MaterialTheme.shapes.medium,
            color = eInk.canvasPaper,
            border = BorderStroke(1.dp, eInk.hairline)
        ) {
            if (logs.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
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
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("ble_debug_log_list")
                ) {
                    items(logs, key = { it.id }) { entry ->
                        val formattedTime = LogTimeFormatter.format(
                            Instant.ofEpochMilli(entry.timestampMs).atZone(ZoneId.systemDefault())
                        )
                        BleLogRow(entry = entry, timeText = formattedTime)
                    }
                }
            }
        }
    }
}

@Composable
private fun GattServerSummaryCard(bleState: BleServerState) {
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
                        R.string.debug_packet_stats,
                        bleState.totalPacketsSent,
                        bleState.totalBytesSent
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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

            HorizontalDivider(color = eInk.hairline)

            if (bleState.connectedClients.isEmpty()) {
                Text(
                    text = stringResource(R.string.debug_no_clients, bleState.activeConfig.deviceName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    bleState.connectedClients.forEach { client ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${client.name} (${client.address})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = stringResource(
                                        R.string.debug_client_mtu,
                                        client.mtu,
                                        client.maxPayloadBytes
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PacketMonoFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SubscriptionMiniChips(
                                hidSubscribed = client.hidSubscribed,
                                utf8Subscribed = client.utf8Subscribed
                            )
                        }
                    }
                }
            }
        }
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
