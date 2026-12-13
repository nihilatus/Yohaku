package com.example.ui

import androidx.compose.runtime.Immutable
import com.example.ble.BleServerConfig
import com.example.ble.ControlKey
import com.example.ink.InkLanguage
import com.example.ink.PinToggleResult

@Immutable
data class HandwritingPadActions(
    val onCanvasSizeChanged: (Float, Float) -> Unit,
    val onStrokeStart: (Float, Float, Long) -> Unit,
    val onStrokeMove: (Float, Float, Long) -> Unit,
    val onStrokeEnd: () -> Unit,
    val onUndo: () -> Unit,
    val onClearCanvas: () -> Unit,
    val onManualRecognize: () -> Unit,
    val onSelectCandidate: (String) -> Unit,
    val onTogglePunctuationWidth: () -> Unit,
    val onSendPunctuation: (String) -> Unit,
    val onTogglePinSymbol: (String) -> PinToggleResult,
    val onReorderPinnedSymbols: (List<String>) -> Unit,
    val onResetPinnedSymbols: () -> Unit,
    val onSendControlKey: (ControlKey) -> Unit,
    val onPruneExpiredSentEntries: (Long) -> Unit
)

@Immutable
data class BleDebugActions(
    val onSendTestUtf8: () -> Unit,
    val onSendTestHid: () -> Unit,
    val onClearLogs: () -> Unit,
    val onToggleTrustDevice: (String, Boolean) -> Unit = { _, _ -> },
    val onSelectTargetDevice: (String) -> Unit = {},
    val onToggleVerboseLogging: (Boolean) -> Unit = {},
    val onRecoverLink: () -> Unit = {}
)

@Immutable
data class SettingsActions(
    val onSaveBleConfig: (BleServerConfig) -> Unit,
    val onDownloadModel: (InkLanguage) -> Unit,
    val onDeleteModel: (InkLanguage) -> Unit,
    val onSetAutoSendEnabled: (Boolean) -> Unit,
    val onSetAutoSendDelayMs: (Int) -> Unit,
    val onSetRecognitionDelayMs: (Int) -> Unit,
    val onSetStrokeWidthDp: (Float) -> Unit,
    val onSetDarkPaperMode: (Boolean) -> Unit,
    val onSetShowSentOverlay: (Boolean) -> Unit
)
