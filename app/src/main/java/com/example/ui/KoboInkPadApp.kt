package com.example.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ble.BleLogEntry
import com.example.ble.BleServerState
import com.example.data.AppPreferences
import com.example.ink.HandwritingUiState
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ui.components.BleStatusHeader
import com.example.ui.components.ModelDownloadDialog
import com.example.ui.screens.BleDebugScreen
import com.example.ui.screens.HandwritingPadScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.KoboInkPadTheme
import com.example.ui.theme.LocalEInkColors

@Composable
fun KoboInkPadApp(
    viewModel: KoboInkPadViewModel
) {
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val activeLanguage by viewModel.activeLanguage.collectAsStateWithLifecycle()
    val effectivePreferences = remember(preferences, activeLanguage) {
        preferences.copy(language = activeLanguage)
    }
    val bleState by viewModel.bleState.collectAsStateWithLifecycle()
    val bleLogs by viewModel.bleLogs.collectAsStateWithLifecycle()
    val padState by viewModel.padState.collectAsStateWithLifecycle()
    val modelStates by viewModel.modelStates.collectAsStateWithLifecycle()
    val destination by viewModel.currentDestination.collectAsStateWithLifecycle()

    var modelPromptLanguage by remember { mutableStateOf<InkLanguage?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onAppForegrounded()
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        viewModel.onBluetoothAuthorizationChanged()
    }

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        viewModel.onBluetoothAuthorizationChanged()
    }

    val requestBlePermissions = {
        val perms = viewModel.requiredBlePermissions()
        if (perms.isNotEmpty()) {
            permissionLauncher.launch(perms)
        } else {
            viewModel.refreshBluetoothHardware()
        }
    }

    val requestEnableBt = {
        enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }

    val handleSelectLanguage: (InkLanguage) -> Unit = { lang ->
        viewModel.selectLanguage(lang)
        val langState = modelStates[lang] ?: ModelDownloadState.Checking
        if (langState !is ModelDownloadState.Ready) {
            modelPromptLanguage = lang
        }
    }

    val padActions = remember(viewModel, preferences.fullWidthPunctuation) {
        HandwritingPadActions(
            onCanvasSizeChanged = viewModel::updateCanvasSize,
            onStrokeStart = viewModel::onStrokeStart,
            onStrokeMove = viewModel::onStrokeMove,
            onStrokeEnd = viewModel::onStrokeEnd,
            onUndo = viewModel::undoLastStroke,
            onClearCanvas = viewModel::clearCanvas,
            onManualRecognize = viewModel::triggerImmediateRecognition,
            onSelectCandidate = viewModel::selectCandidateAndSend,
            onTogglePunctuationWidth = {
                viewModel.setFullWidthPunctuation(!preferences.fullWidthPunctuation)
            },
            onSendPunctuation = viewModel::sendPunctuation,
            onTogglePinSymbol = viewModel::togglePinSymbol,
            onReorderPinnedSymbols = viewModel::reorderPinnedSymbols,
            onResetPinnedSymbols = viewModel::resetPinnedSymbolsForCurrentMode,
            onSendControlKey = viewModel::sendControlKey,
            onPruneExpiredSentEntries = viewModel::pruneExpiredSentEntries
        )
    }

    val debugActions = remember(viewModel) {
        BleDebugActions(
            onSendTestUtf8 = viewModel::sendTestUtf8Packet,
            onSendTestHid = viewModel::sendTestHidKey,
            onClearLogs = viewModel::clearBleLogs,
            onToggleTrustDevice = viewModel::setDeviceTrusted,
            onSelectTargetDevice = viewModel::selectTargetDevice,
            onToggleVerboseLogging = viewModel::setVerbosePayloadLogging,
            onRecoverLink = viewModel::recoverBleLink
        )
    }

    val settingsActions = remember(viewModel) {
        SettingsActions(
            onSaveBleConfig = viewModel::saveBleConfigAndRestart,
            onDownloadModel = viewModel::downloadModel,
            onDeleteModel = viewModel::deleteModel,
            onSetAutoSendEnabled = viewModel::setAutoSendEnabled,
            onSetAutoSendDelayMs = viewModel::setAutoSendDelayMs,
            onSetRecognitionDelayMs = viewModel::setRecognitionDelayMs,
            onSetStrokeWidthDp = viewModel::setStrokeWidthDp,
            onSetDarkPaperMode = viewModel::setDarkPaperMode,
            onSetShowSentOverlay = viewModel::setShowSentOverlay
        )
    }

    BackHandler(enabled = destination != KoboDestination.PAD) {
        viewModel.navigateBackToPad()
    }

    KoboInkPadTheme(darkPaperMode = preferences.darkPaperMode) {
        val eInk = LocalEInkColors.current

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isExpanded = maxWidth >= 760.dp

            if (isExpanded) {
                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    containerColor = MaterialTheme.colorScheme.background
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                            KoboDestination.entries.forEach { dest ->
                                val selected = dest == destination
                                val label = stringResource(dest.labelRes)
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectDestination(dest) },
                                    icon = {
                                        Icon(
                                            imageVector = destinationIcon(dest, selected),
                                            contentDescription = label
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("nav_rail_${dest.name.lowercase()}")
                                )
                            }
                        }

                        VerticalDivider(color = eInk.hairline)

                        Column(modifier = Modifier.weight(1f)) {
                            BleStatusHeader(
                                bleState = bleState,
                                currentLanguage = effectivePreferences.language,
                                modelStates = modelStates,
                                onSelectLanguage = handleSelectLanguage,
                                onRequestPermissions = requestBlePermissions,
                                onRequestEnableBluetooth = requestEnableBt,
                                onToggleBle = viewModel::toggleBleServer
                            )
                            HorizontalDivider(color = eInk.hairline)

                            KoboDestinationContent(
                                destination = destination,
                                isExpanded = true,
                                preferences = effectivePreferences,
                                padState = padState,
                                bleState = bleState,
                                bleLogs = bleLogs,
                                modelStates = modelStates,
                                padActions = padActions,
                                debugActions = debugActions,
                                settingsActions = settingsActions,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            } else {
                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Column(modifier = Modifier.statusBarsPadding()) {
                            BleStatusHeader(
                                bleState = bleState,
                                currentLanguage = effectivePreferences.language,
                                modelStates = modelStates,
                                onSelectLanguage = handleSelectLanguage,
                                onRequestPermissions = requestBlePermissions,
                                onRequestEnableBluetooth = requestEnableBt,
                                onToggleBle = viewModel::toggleBleServer
                            )
                            HorizontalDivider(color = eInk.hairline)
                        }
                    },
                    bottomBar = {
                        Column {
                            HorizontalDivider(color = eInk.hairline)
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                tonalElevation = 0.dp
                            ) {
                                KoboDestination.entries.forEach { dest ->
                                    val selected = dest == destination
                                    val label = stringResource(dest.labelRes)
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectDestination(dest) },
                                        icon = {
                                            Icon(
                                                imageVector = destinationIcon(dest, selected),
                                                contentDescription = label
                                            )
                                        },
                                        label = { Text(label) },
                                        modifier = Modifier.testTag("nav_bar_${dest.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    KoboDestinationContent(
                        destination = destination,
                        isExpanded = false,
                        preferences = effectivePreferences,
                        padState = padState,
                        bleState = bleState,
                        bleLogs = bleLogs,
                        modelStates = modelStates,
                        padActions = padActions,
                        debugActions = debugActions,
                        settingsActions = settingsActions,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }

        modelPromptLanguage?.let { promptLang ->
            ModelDownloadDialog(
                language = promptLang,
                modelState = modelStates[promptLang] ?: ModelDownloadState.Checking,
                onDownload = { viewModel.downloadModel(promptLang) },
                onDismiss = { modelPromptLanguage = null }
            )
        }
    }
}

@Composable
private fun KoboDestinationContent(
    destination: KoboDestination,
    isExpanded: Boolean,
    preferences: AppPreferences,
    padState: HandwritingUiState,
    bleState: BleServerState,
    bleLogs: List<BleLogEntry>,
    modelStates: Map<InkLanguage, ModelDownloadState>,
    padActions: HandwritingPadActions,
    debugActions: BleDebugActions,
    settingsActions: SettingsActions,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current

    when (destination) {
        KoboDestination.PAD -> {
            if (isExpanded) {
                Row(modifier = modifier.fillMaxSize()) {
                    HandwritingPadScreen(
                        preferences = preferences,
                        padState = padState,
                        modelStates = modelStates,
                        actions = padActions,
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight()
                    )
                    VerticalDivider(color = eInk.hairline)
                    BleDebugScreen(
                        bleState = bleState,
                        logs = bleLogs,
                        actions = debugActions,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            } else {
                HandwritingPadScreen(
                    preferences = preferences,
                    padState = padState,
                    modelStates = modelStates,
                    actions = padActions,
                    modifier = modifier
                )
            }
        }

        KoboDestination.DEBUG -> {
            BleDebugScreen(
                bleState = bleState,
                logs = bleLogs,
                actions = debugActions,
                modifier = modifier
            )
        }

        KoboDestination.SETTINGS -> {
            val settingsModifier = if (isExpanded) {
                modifier
                    .widthIn(max = 680.dp)
                    .fillMaxHeight()
            } else {
                modifier
            }
            SettingsScreen(
                preferences = preferences,
                systemBluetoothName = bleState.displayDeviceName,
                modelStates = modelStates,
                actions = settingsActions,
                modifier = settingsModifier
            )
        }
    }
}

private fun destinationIcon(destination: KoboDestination, selected: Boolean) = when (destination) {
    KoboDestination.PAD -> if (selected) Icons.Filled.Edit else Icons.Outlined.Edit
    KoboDestination.DEBUG -> if (selected) Icons.Filled.Terminal else Icons.Outlined.Terminal
    KoboDestination.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
