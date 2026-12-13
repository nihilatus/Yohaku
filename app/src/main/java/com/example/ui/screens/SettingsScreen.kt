package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.AppPreferences
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ui.SettingsActions

@Composable
fun SettingsScreen(
    preferences: AppPreferences,
    modelStates: Map<InkLanguage, ModelDownloadState>,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    systemBluetoothName: String = preferences.bleConfig.deviceName
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        BleConfigSettingsCard(
            initialConfig = preferences.bleConfig,
            systemBluetoothName = systemBluetoothName,
            onSaveBleConfig = actions.onSaveBleConfig
        )

        OfflineModelsSettingsCard(
            modelStates = modelStates,
            onDownloadModel = actions.onDownloadModel,
            onDeleteModel = actions.onDeleteModel
        )

        WritingPreferencesSettingsCard(
            preferences = preferences,
            actions = actions
        )

        Spacer(modifier = Modifier.height(12.dp))
    }
}
