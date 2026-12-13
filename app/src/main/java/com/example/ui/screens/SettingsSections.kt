package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ble.BleConstants
import com.example.ble.BleServerConfig
import com.example.data.AppPreferences
import com.example.data.PreferenceConstraints
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ui.SettingsActions
import com.example.ui.theme.LocalEInkColors
import com.example.ui.theme.PacketMonoFamily
import kotlin.math.roundToInt

@Composable
internal fun BleConfigSettingsCard(
    initialConfig: BleServerConfig,
    systemBluetoothName: String,
    onSaveBleConfig: (BleServerConfig) -> Unit
) {
    val eInk = LocalEInkColors.current

    var serviceUuid by remember { mutableStateOf(initialConfig.customServiceUuid) }
    var txUuid by remember { mutableStateOf(initialConfig.customTxUuid) }
    var rxUuid by remember { mutableStateOf(initialConfig.customRxUuid) }
    var mirrorAscii by remember { mutableStateOf(initialConfig.mirrorAsciiOverHid) }
    var verboseLogging by remember { mutableStateOf(initialConfig.verbosePayloadLogging) }
    var requireEncrypted by remember { mutableStateOf(initialConfig.requireEncryptedUtf8Link) }
    var savedBanner by remember { mutableStateOf(false) }

    LaunchedEffect(initialConfig) {
        serviceUuid = initialConfig.customServiceUuid
        txUuid = initialConfig.customTxUuid
        rxUuid = initialConfig.customRxUuid
        mirrorAscii = initialConfig.mirrorAsciiOverHid
        verboseLogging = initialConfig.verbosePayloadLogging
        requireEncrypted = initialConfig.requireEncryptedUtf8Link
    }

    val serviceValid = BleConstants.isValidUuid(serviceUuid)
    val txValid = BleConstants.isValidUuid(txUuid)
    val rxValid = BleConstants.isValidUuid(rxUuid)
    val allValid = serviceValid && txValid && rxValid

    SettingsSectionCard(title = stringResource(R.string.settings_section_ble)) {
        Text(
            text = stringResource(R.string.settings_ble_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, eInk.hairline),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_system_bt_name_info")
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_system_bt_name_title, systemBluetoothName),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.settings_system_bt_name_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        UuidTextField(
            value = serviceUuid,
            label = stringResource(R.string.settings_service_uuid_label),
            isValid = serviceValid,
            testTag = "settings_service_uuid_input",
            onValueChange = {
                serviceUuid = it
                savedBanner = false
            }
        )

        UuidTextField(
            value = txUuid,
            label = stringResource(R.string.settings_tx_uuid_label),
            isValid = txValid,
            testTag = "settings_tx_uuid_input",
            onValueChange = {
                txUuid = it
                savedBanner = false
            }
        )

        UuidTextField(
            value = rxUuid,
            label = stringResource(R.string.settings_rx_uuid_label),
            isValid = rxValid,
            testTag = "settings_rx_uuid_input",
            onValueChange = {
                rxUuid = it
                savedBanner = false
            }
        )

        SettingsSwitchRow(
            title = stringResource(R.string.settings_mirror_hid_title),
            description = stringResource(R.string.settings_mirror_hid_desc),
            checked = mirrorAscii,
            testTag = "settings_mirror_hid_switch",
            onCheckedChange = {
                mirrorAscii = it
                savedBanner = false
            }
        )

        SettingsSwitchRow(
            title = stringResource(R.string.settings_encrypted_utf8_title),
            description = stringResource(R.string.settings_encrypted_utf8_desc),
            checked = requireEncrypted,
            testTag = "settings_encrypted_utf8_switch",
            onCheckedChange = {
                requireEncrypted = it
                savedBanner = false
            }
        )

        SettingsSwitchRow(
            title = stringResource(R.string.settings_verbose_log_title),
            description = stringResource(R.string.settings_verbose_log_desc),
            checked = verboseLogging,
            testTag = "settings_verbose_log_switch",
            onCheckedChange = {
                verboseLogging = it
                savedBanner = false
            }
        )

        if (savedBanner) {
            Text(
                text = stringResource(R.string.settings_ble_saved_banner),
                style = MaterialTheme.typography.labelMedium,
                color = eInk.moss
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = {
                    onSaveBleConfig(
                        BleServerConfig(
                            deviceName = initialConfig.deviceName,
                            customServiceUuid = serviceUuid.trim(),
                            customTxUuid = txUuid.trim(),
                            customRxUuid = rxUuid.trim(),
                            mirrorAsciiOverHid = mirrorAscii,
                            verbosePayloadLogging = verboseLogging,
                            requireEncryptedUtf8Link = requireEncrypted
                        )
                    )
                    savedBanner = true
                },
                enabled = allValid,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_save_ble_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Save,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(text = stringResource(R.string.settings_save_restart))
            }

            OutlinedButton(
                onClick = {
                    serviceUuid = BleConstants.DEFAULT_KOBO_SERVICE_UUID
                    txUuid = BleConstants.DEFAULT_KOBO_TX_UUID
                    rxUuid = BleConstants.DEFAULT_KOBO_RX_UUID
                    savedBanner = false
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_reset_uuid_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.RestartAlt,
                    contentDescription = stringResource(R.string.settings_reset_uuids),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
internal fun OfflineModelsSettingsCard(
    modelStates: Map<InkLanguage, ModelDownloadState>,
    onDownloadModel: (InkLanguage) -> Unit,
    onDeleteModel: (InkLanguage) -> Unit
) {
    val eInk = LocalEInkColors.current

    SettingsSectionCard(title = stringResource(R.string.settings_section_models)) {
        InkLanguage.entries.forEachIndexed { index, lang ->
            val modelState = modelStates[lang] ?: ModelDownloadState.Checking
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = lang.fullLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val desc = when (modelState) {
                        ModelDownloadState.Checking -> stringResource(R.string.settings_model_checking)
                        ModelDownloadState.NotDownloaded -> stringResource(R.string.settings_model_not_downloaded)
                        ModelDownloadState.Downloading -> stringResource(R.string.settings_model_downloading)
                        ModelDownloadState.Ready -> stringResource(R.string.settings_model_ready)
                        is ModelDownloadState.Error -> modelState.message
                    }
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (modelState) {
                            ModelDownloadState.Ready -> eInk.moss
                            is ModelDownloadState.Error -> eInk.vermilion
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                when (modelState) {
                    ModelDownloadState.Checking, ModelDownloadState.Downloading -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = eInk.vermilion
                        )
                    }

                    ModelDownloadState.Ready -> {
                        IconButton(
                            onClick = { onDeleteModel(lang) },
                            modifier = Modifier.testTag("delete_model_${lang.bcp47Tag}")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.action_delete_model),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    ModelDownloadState.NotDownloaded, is ModelDownloadState.Error -> {
                        IconButton(
                            onClick = { onDownloadModel(lang) },
                            modifier = Modifier.testTag("download_model_${lang.bcp47Tag}")
                        ) {
                            Icon(
                                imageVector = if (modelState is ModelDownloadState.Error) {
                                    Icons.Outlined.Refresh
                                } else {
                                    Icons.Outlined.CloudDownload
                                },
                                contentDescription = stringResource(R.string.action_download_model),
                                tint = eInk.vermilion
                            )
                        }
                    }
                }
            }
            if (index < InkLanguage.entries.lastIndex) {
                HorizontalDivider(color = eInk.hairline)
            }
        }
    }
}

@Composable
internal fun WritingPreferencesSettingsCard(
    preferences: AppPreferences,
    actions: SettingsActions
) {
    val eInk = LocalEInkColors.current

    SettingsSectionCard(title = stringResource(R.string.settings_section_writing)) {
        SettingsSwitchRow(
            title = stringResource(R.string.auto_send_label),
            description = stringResource(R.string.settings_auto_send_desc),
            checked = preferences.autoSendEnabled,
            testTag = "settings_auto_send_switch",
            onCheckedChange = actions.onSetAutoSendEnabled
        )

        SettingsSliderRow(
            label = stringResource(R.string.settings_recog_delay_label, preferences.recognitionDelayMs),
            value = preferences.recognitionDelayMs.toFloat(),
            valueRange = PreferenceConstraints.RECOGNITION_DELAY_MIN_MS.toFloat()..
                PreferenceConstraints.RECOGNITION_DELAY_MAX_MS.toFloat(),
            steps = PreferenceConstraints.RECOGNITION_SLIDER_STEPS,
            testTag = "settings_recog_delay_slider",
            onValueChange = { actions.onSetRecognitionDelayMs(it.roundToInt()) }
        )

        SettingsSliderRow(
            label = stringResource(R.string.settings_auto_clear_delay_label, preferences.autoSendDelayMs),
            value = preferences.autoSendDelayMs.toFloat(),
            valueRange = PreferenceConstraints.AUTO_SEND_DELAY_MIN_MS.toFloat()..
                PreferenceConstraints.AUTO_SEND_DELAY_MAX_MS.toFloat(),
            steps = PreferenceConstraints.AUTO_SEND_SLIDER_STEPS,
            enabled = preferences.autoSendEnabled,
            testTag = "settings_autosend_delay_slider",
            onValueChange = { actions.onSetAutoSendDelayMs(it.roundToInt()) }
        )

        SettingsSliderRow(
            label = stringResource(R.string.settings_stroke_width_label, preferences.strokeWidthDp),
            value = preferences.strokeWidthDp,
            valueRange = PreferenceConstraints.STROKE_WIDTH_MIN_DP..PreferenceConstraints.STROKE_WIDTH_MAX_DP,
            testTag = "settings_stroke_width_slider",
            onValueChange = actions.onSetStrokeWidthDp
        )

        HorizontalDivider(color = eInk.hairline)

        SettingsSwitchRow(
            title = stringResource(R.string.settings_dark_paper_title),
            description = stringResource(R.string.settings_dark_paper_desc),
            checked = preferences.darkPaperMode,
            testTag = "settings_dark_paper_switch",
            onCheckedChange = actions.onSetDarkPaperMode
        )

        HorizontalDivider(color = eInk.hairline)

        SettingsSwitchRow(
            title = stringResource(R.string.settings_sent_overlay_title),
            description = stringResource(R.string.settings_sent_overlay_desc),
            checked = preferences.showSentOverlay,
            testTag = "settings_show_sent_overlay_switch",
            onCheckedChange = actions.onSetShowSentOverlay
        )
    }
}

@Composable
private fun UuidTextField(
    value: String,
    label: String,
    isValid: Boolean,
    testTag: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = !isValid,
        supportingText = if (!isValid) {
            { Text(stringResource(R.string.settings_uuid_invalid)) }
        } else null,
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = PacketMonoFamily),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val eInk = LocalEInkColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = eInk.vermilion),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun SettingsSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    testTag: String,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
    enabled: Boolean = true
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val eInk = LocalEInkColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = eInk.canvasPaper,
        border = BorderStroke(1.dp, eInk.hairline)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            content()
        }
    }
}
