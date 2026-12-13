package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ble.AdvertisingState
import com.example.ble.BleServerState
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ui.theme.LocalEInkColors

@Composable
fun BleStatusHeader(
    bleState: BleServerState,
    currentLanguage: InkLanguage,
    modelStates: Map<InkLanguage, ModelDownloadState>,
    onSelectLanguage: (InkLanguage) -> Unit,
    onRequestPermissions: () -> Unit,
    onRequestEnableBluetooth: () -> Unit,
    onToggleBle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current
    val targetClient = bleState.activeTargetClient
    val firstClient = bleState.connectedClients.firstOrNull()
    val isDesync = bleState.dispatcherState is com.example.ble.BleDispatcherState.Desynchronized

    val statusDotColor = when {
        !bleState.hasPermissions || !bleState.bluetoothEnabled -> eInk.vermilion
        isDesync -> eInk.vermilion
        targetClient != null -> eInk.moss
        firstClient != null -> eInk.vermilion
        bleState.advertisingState is AdvertisingState.Advertising -> eInk.vermilion
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    }

    val statusText = when {
        !bleState.bluetoothSupported -> stringResource(R.string.status_ble_unsupported)
        !bleState.hasPermissions -> stringResource(R.string.status_permission_needed)
        !bleState.bluetoothEnabled -> stringResource(R.string.status_bt_off)
        isDesync -> stringResource(R.string.status_ble_desync)
        targetClient != null -> stringResource(
            R.string.status_connected_client,
            targetClient.name,
            targetClient.mtu
        )
        firstClient != null -> stringResource(R.string.status_unauthorized_client, firstClient.name)
        bleState.advertisingState is AdvertisingState.Starting -> stringResource(R.string.status_starting_gatt)
        bleState.advertisingState is AdvertisingState.Advertising ->
            stringResource(R.string.status_advertising_device, bleState.displayDeviceName)
        bleState.advertisingState is AdvertisingState.Error -> bleState.advertisingState.message
        else -> stringResource(R.string.status_idle)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.background
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("ble_status_text")
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            LanguageSwitcherButton(
                currentLanguage = currentLanguage,
                modelStates = modelStates,
                onSelectLanguage = onSelectLanguage
            )

            Spacer(modifier = Modifier.width(8.dp))

            BlePrimaryActionButton(
                bleState = bleState,
                isConnected = targetClient != null,
                onRequestPermissions = onRequestPermissions,
                onRequestEnableBluetooth = onRequestEnableBluetooth,
                onToggleBle = onToggleBle
            )
        }
    }
}

@Composable
private fun LanguageSwitcherButton(
    currentLanguage: InkLanguage,
    modelStates: Map<InkLanguage, ModelDownloadState>,
    onSelectLanguage: (InkLanguage) -> Unit
) {
    val eInk = LocalEInkColors.current
    var menuExpanded by remember { mutableStateOf(false) }

    val currentLangState = modelStates[currentLanguage] ?: ModelDownloadState.Checking
    val currentLangReady = currentLangState is ModelDownloadState.Ready
    val currentLangDownloading = currentLangState is ModelDownloadState.Downloading

    Box {
        Surface(
            onClick = { menuExpanded = true },
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, eInk.hairline),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("language_switcher_button")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                if (currentLangDownloading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 1.8.dp,
                        color = eInk.vermilion
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Language,
                        contentDescription = stringResource(
                            R.string.cd_switch_language,
                            currentLanguage.shortLabel
                        ),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(top = 1.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (currentLangReady) eInk.moss else eInk.vermilion)
                    )
                    Text(
                        text = currentLanguage.shortLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            containerColor = eInk.canvasPaper
        ) {
            InkLanguage.entries.forEach { lang ->
                val selected = lang == currentLanguage
                val langState = modelStates[lang] ?: ModelDownloadState.Checking
                val ready = langState is ModelDownloadState.Ready
                val downloading = langState is ModelDownloadState.Downloading

                DropdownMenuItem(
                    text = {
                        Text(
                            text = lang.fullLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    leadingIcon = {
                        if (downloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = eInk.vermilion
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (ready) eInk.moss else eInk.vermilion)
                            )
                        }
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = stringResource(R.string.cd_language_selected),
                                tint = eInk.vermilion,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        menuExpanded = false
                        onSelectLanguage(lang)
                    },
                    modifier = Modifier.testTag("lang_menu_${lang.bcp47Tag}")
                )
            }
        }
    }
}

@Composable
private fun BlePrimaryActionButton(
    bleState: BleServerState,
    isConnected: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestEnableBluetooth: () -> Unit,
    onToggleBle: () -> Unit
) {
    val eInk = LocalEInkColors.current

    val (actionLabel, actionIcon, actionClick) = when {
        !bleState.hasPermissions -> Triple(
            stringResource(R.string.action_grant_permission),
            Icons.Filled.BluetoothDisabled,
            onRequestPermissions
        )
        !bleState.bluetoothEnabled -> Triple(
            stringResource(R.string.action_enable_bt),
            Icons.Filled.BluetoothDisabled,
            onRequestEnableBluetooth
        )
        bleState.isRunning -> Triple(
            stringResource(R.string.action_stop_ble),
            if (isConnected) Icons.Filled.BluetoothConnected else Icons.Filled.Bluetooth,
            onToggleBle
        )
        else -> Triple(
            stringResource(R.string.action_start_ble),
            Icons.Filled.Bluetooth,
            onToggleBle
        )
    }

    val isActive = bleState.isRunning && bleState.hasPermissions && bleState.bluetoothEnabled
    val contentColor = if (isActive) {
        if (isConnected) eInk.onMossContainer else eInk.onVermilionContainer
    } else {
        MaterialTheme.colorScheme.onPrimary
    }

    Surface(
        onClick = actionClick,
        shape = MaterialTheme.shapes.small,
        color = if (isActive) {
            if (isConnected) eInk.mossContainer else eInk.vermilionContainer
        } else {
            MaterialTheme.colorScheme.primary
        },
        border = if (isActive) {
            BorderStroke(1.dp, if (isConnected) eInk.moss else eInk.vermilion)
        } else {
            null
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("ble_primary_action_button")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = actionIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor
            )
        }
    }
}
