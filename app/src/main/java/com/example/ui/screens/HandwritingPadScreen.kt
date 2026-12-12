package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.AppPreferences
import com.example.ink.HandwritingUiState
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ui.HandwritingPadActions
import com.example.ui.components.CandidateStrip
import com.example.ui.components.ExpandedCandidatesPanel
import com.example.ui.components.InkCanvasCard
import com.example.ui.components.PunctuationAndControlDock
import com.example.ui.components.SymbolPickerSheet

@Composable
fun HandwritingPadScreen(
    preferences: AppPreferences,
    padState: HandwritingUiState,
    modelStates: Map<InkLanguage, ModelDownloadState>,
    actions: HandwritingPadActions,
    modifier: Modifier = Modifier
) {
    val currentModelState = modelStates[preferences.language] ?: ModelDownloadState.Checking
    val pinnedSymbols = remember(
        preferences.language,
        preferences.fullWidthPunctuation,
        preferences.customPinnedSymbols
    ) {
        preferences.pinnedSymbolsFor()
    }

    var showSymbolSheet by remember { mutableStateOf(false) }
    var candidatesExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(padState.candidates) {
        if (padState.candidates.isEmpty()) {
            candidatesExpanded = false
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        CandidateStrip(
            recognitionState = padState.recognitionState,
            isPendingCommit = padState.isPendingCommit,
            isExpanded = candidatesExpanded && padState.candidates.isNotEmpty(),
            onCandidateClick = { candidate ->
                candidatesExpanded = false
                actions.onSelectCandidate(candidate)
            },
            onToggleExpand = {
                if (padState.candidates.isNotEmpty()) {
                    candidatesExpanded = !candidatesExpanded
                }
            }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            InkCanvasCard(
                strokes = padState.strokes,
                activeStrokePoints = padState.activeStrokePoints,
                strokeWidthDp = preferences.strokeWidthDp,
                autoSendEnabled = preferences.autoSendEnabled,
                autoSendProgress = padState.autoSendProgress,
                modelReady = currentModelState is ModelDownloadState.Ready,
                pendingTopCandidate = if (padState.isPendingCommit) padState.candidates.firstOrNull() else null,
                showSentOverlay = preferences.showSentOverlay,
                sentOverlayEntries = padState.sentOverlayEntries,
                onPruneExpiredSentEntries = actions.onPruneExpiredSentEntries,
                onCanvasSizeChanged = actions.onCanvasSizeChanged,
                onStrokeStart = actions.onStrokeStart,
                onStrokeMove = actions.onStrokeMove,
                onStrokeEnd = actions.onStrokeEnd,
                onUndo = actions.onUndo,
                onClear = actions.onClearCanvas,
                onManualRecognize = actions.onManualRecognize,
                modifier = Modifier.fillMaxSize()
            )

            if (candidatesExpanded && padState.candidates.isNotEmpty()) {
                ExpandedCandidatesPanel(
                    candidates = padState.candidates,
                    isPendingCommit = padState.isPendingCommit,
                    onCandidateClick = { candidate ->
                        candidatesExpanded = false
                        actions.onSelectCandidate(candidate)
                    },
                    onCollapse = { candidatesExpanded = false },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        PunctuationAndControlDock(
            fullWidthMode = preferences.fullWidthPunctuation,
            pinnedSymbols = pinnedSymbols,
            onToggleWidthMode = actions.onTogglePunctuationWidth,
            onPunctuationClick = actions.onSendPunctuation,
            onReorderPinnedSymbols = actions.onReorderPinnedSymbols,
            onExpandSymbolSheet = { showSymbolSheet = true },
            onControlKeyClick = actions.onSendControlKey
        )
    }

    if (showSymbolSheet) {
        SymbolPickerSheet(
            language = preferences.language,
            fullWidthMode = preferences.fullWidthPunctuation,
            pinnedSymbols = pinnedSymbols,
            lastSentFlashText = padState.lastSentFlashText,
            onDismiss = { showSymbolSheet = false },
            onSendSymbol = actions.onSendPunctuation,
            onTogglePinSymbol = actions.onTogglePinSymbol,
            onResetPinnedSymbols = actions.onResetPinnedSymbols
        )
    }
}
