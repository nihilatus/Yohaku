package com.example.ink

import com.example.ble.ControlKey

data class HandwritingUiState(
    val strokes: List<InkStroke> = emptyList(),
    val activeStrokePoints: List<InkPoint> = emptyList(),
    val recognitionState: RecognitionResultState = RecognitionResultState.Idle,
    val isPendingCommit: Boolean = false,
    val autoSendProgress: Float = 0f,
    val sentOverlayEntries: List<SentOverlayEntry> = emptyList(),
    val recognitionPreContext: String = "",
    val lastSentFlashText: String? = null,
    val canvasWidth: Float = 0f,
    val canvasHeight: Float = 0f
) {
    val hasInk: Boolean
        get() = strokes.isNotEmpty() || activeStrokePoints.isNotEmpty()

    val candidates: List<String>
        get() = (recognitionState as? RecognitionResultState.Candidates)?.items.orEmpty()
}

data class HandwritingTransition(
    val state: HandwritingUiState,
    val textsToSend: List<String> = emptyList(),
    val controlKeyToSend: ControlKey? = null,
    val flashText: String? = null,
    val shouldScheduleRecognition: Boolean = false,
    val shouldCancelTimers: Boolean = false
)

/**
 * Pure state reducer encapsulating handwriting strokes, pending-commit auto-send transitions,
 * control-key context tracking, and sent-overlay history pruning.
 */
object HandwritingStateReducer {

    const val MAX_SENT_OVERLAY_ENTRIES = 10
    const val MAX_PRE_CONTEXT_LENGTH = 30
    private const val MIN_POINT_DISTANCE_SQ = 4f

    fun updateCanvasSize(state: HandwritingUiState, width: Float, height: Float): HandwritingUiState {
        return if (width > 0f && height > 0f) {
            state.copy(canvasWidth = width, canvasHeight = height)
        } else {
            state
        }
    }

    fun onStrokeStart(
        state: HandwritingUiState,
        x: Float,
        y: Float,
        strokeTimestampMs: Long,
        nowMs: Long,
        nextEntryId: () -> Long
    ): HandwritingTransition {
        val shouldCommitPending = state.isPendingCommit && state.strokes.isEmpty()
        val pendingTop = if (shouldCommitPending) state.candidates.firstOrNull() else null

        var nextState = state
        val texts = mutableListOf<String>()
        var flash: String? = null
        if (pendingTop != null) {
            nextState = recordSentText(nextState, pendingTop, nowMs, nextEntryId())
            texts.add(pendingTop)
            flash = pendingTop
        }

        nextState = nextState.copy(
            activeStrokePoints = listOf(InkPoint(x, y, strokeTimestampMs)),
            autoSendProgress = 0f,
            isPendingCommit = false,
            recognitionState = if (shouldCommitPending) {
                RecognitionResultState.Idle
            } else {
                nextState.recognitionState
            }
        )

        return HandwritingTransition(
            state = nextState,
            textsToSend = texts,
            flashText = flash,
            shouldCancelTimers = true
        )
    }

    fun onStrokeMove(
        state: HandwritingUiState,
        x: Float,
        y: Float,
        timestampMs: Long
    ): HandwritingUiState {
        val last = state.activeStrokePoints.lastOrNull()
        if (last != null) {
            val dx = x - last.x
            val dy = y - last.y
            if (dx * dx + dy * dy < MIN_POINT_DISTANCE_SQ) return state
        }
        return state.copy(
            activeStrokePoints = state.activeStrokePoints + InkPoint(x, y, timestampMs)
        )
    }

    fun onStrokeEnd(state: HandwritingUiState): HandwritingTransition {
        if (state.activeStrokePoints.isEmpty()) {
            return HandwritingTransition(state = state)
        }
        val nextState = state.copy(
            strokes = state.strokes + InkStroke(state.activeStrokePoints),
            activeStrokePoints = emptyList(),
            isPendingCommit = false
        )
        return HandwritingTransition(
            state = nextState,
            shouldScheduleRecognition = true
        )
    }

    fun undoLastStroke(state: HandwritingUiState): HandwritingTransition {
        val updated = state.strokes.dropLast(1)
        val nextState = state.copy(
            strokes = updated,
            activeStrokePoints = emptyList(),
            isPendingCommit = false,
            autoSendProgress = 0f,
            recognitionState = if (updated.isEmpty()) {
                RecognitionResultState.Idle
            } else {
                state.recognitionState
            }
        )
        return HandwritingTransition(
            state = nextState,
            shouldScheduleRecognition = updated.isNotEmpty(),
            shouldCancelTimers = true
        )
    }

    fun clearCanvas(state: HandwritingUiState): HandwritingTransition {
        return HandwritingTransition(
            state = state.copy(
                strokes = emptyList(),
                activeStrokePoints = emptyList(),
                recognitionState = RecognitionResultState.Idle,
                isPendingCommit = false,
                autoSendProgress = 0f
            ),
            shouldCancelTimers = true
        )
    }

    fun onAutoClearCountdownFinished(
        state: HandwritingUiState,
        autoSendEnabled: Boolean
    ): HandwritingUiState {
        val readyToPendingCommit = autoSendEnabled &&
            state.strokes.isNotEmpty() &&
            state.activeStrokePoints.isEmpty() &&
            state.candidates.isNotEmpty()
        return if (readyToPendingCommit) {
            state.copy(
                strokes = emptyList(),
                activeStrokePoints = emptyList(),
                autoSendProgress = 0f,
                isPendingCommit = true
            )
        } else {
            state
        }
    }

    fun selectCandidate(
        state: HandwritingUiState,
        text: String,
        nowMs: Long,
        nextEntryId: () -> Long
    ): HandwritingTransition {
        if (text.isEmpty()) return HandwritingTransition(state = state)
        val recorded = recordSentText(state, text, nowMs, nextEntryId())
        val cleared = recorded.copy(
            strokes = emptyList(),
            activeStrokePoints = emptyList(),
            recognitionState = RecognitionResultState.Idle,
            isPendingCommit = false,
            autoSendProgress = 0f
        )
        return HandwritingTransition(
            state = cleared,
            textsToSend = listOf(text),
            flashText = text,
            shouldCancelTimers = true
        )
    }

    fun sendPunctuation(
        state: HandwritingUiState,
        symbol: String,
        nowMs: Long,
        nextEntryId: () -> Long
    ): HandwritingTransition {
        val committed = commitPendingCandidate(state, nowMs, nextEntryId)
        val afterSymbol = recordSentText(committed.state, symbol, nowMs, nextEntryId())
        return HandwritingTransition(
            state = afterSymbol,
            textsToSend = committed.textsToSend + symbol,
            flashText = symbol,
            shouldCancelTimers = committed.shouldCancelTimers
        )
    }

    fun onControlKey(
        state: HandwritingUiState,
        key: ControlKey,
        nowMs: Long,
        nextEntryId: () -> Long
    ): HandwritingTransition {
        // Backspace while a pending candidate is waiting discards the pending word locally
        if (state.isPendingCommit && key == ControlKey.BACKSPACE) {
            val discarded = state.candidates.firstOrNull().orEmpty()
            return HandwritingTransition(
                state = state.copy(
                    strokes = emptyList(),
                    activeStrokePoints = emptyList(),
                    recognitionState = RecognitionResultState.Idle,
                    isPendingCommit = false,
                    autoSendProgress = 0f
                ),
                flashText = if (discarded.isNotEmpty()) "已取消「$discarded」" else null,
                shouldCancelTimers = true
            )
        }

        val committed = if (state.isPendingCommit && (key == ControlKey.ENTER || key == ControlKey.SPACE)) {
            commitPendingCandidate(state, nowMs, nextEntryId)
        } else {
            HandwritingTransition(state = state)
        }

        val baseState = committed.state
        val updatedPreContext = when (key) {
            ControlKey.BACKSPACE -> baseState.recognitionPreContext.dropLast(1)
            ControlKey.SPACE -> (baseState.recognitionPreContext + " ").takeLast(MAX_PRE_CONTEXT_LENGTH)
            ControlKey.ENTER -> ""
            else -> baseState.recognitionPreContext
        }
        val overlaySymbol = when (key) {
            ControlKey.BACKSPACE -> "⌫"
            ControlKey.SPACE -> "␣"
            ControlKey.ENTER -> "↵"
            else -> null
        }
        val updatedEntries = if (overlaySymbol != null) {
            prependOverlayEntry(
                current = baseState.sentOverlayEntries,
                entry = SentOverlayEntry(
                    id = nextEntryId(),
                    text = overlaySymbol,
                    timestampMs = nowMs
                )
            )
        } else {
            baseState.sentOverlayEntries
        }

        return HandwritingTransition(
            state = baseState.copy(
                sentOverlayEntries = updatedEntries,
                recognitionPreContext = updatedPreContext
            ),
            textsToSend = committed.textsToSend,
            controlKeyToSend = key,
            flashText = key.label,
            shouldCancelTimers = committed.shouldCancelTimers
        )
    }

    fun pruneExpiredSentEntries(
        state: HandwritingUiState,
        cutoffTimestampMs: Long
    ): HandwritingUiState {
        val filtered = state.sentOverlayEntries.filter { it.timestampMs > cutoffTimestampMs }
        return if (filtered.size == state.sentOverlayEntries.size) {
            state
        } else {
            state.copy(sentOverlayEntries = filtered)
        }
    }

    fun recordSentText(
        state: HandwritingUiState,
        text: String,
        nowMs: Long,
        entryId: Long
    ): HandwritingUiState {
        val entry = SentOverlayEntry(id = entryId, text = text, timestampMs = nowMs)
        return state.copy(
            sentOverlayEntries = prependOverlayEntry(state.sentOverlayEntries, entry),
            recognitionPreContext = (state.recognitionPreContext + text).takeLast(MAX_PRE_CONTEXT_LENGTH)
        )
    }

    private fun commitPendingCandidate(
        state: HandwritingUiState,
        nowMs: Long,
        nextEntryId: () -> Long
    ): HandwritingTransition {
        if (!state.isPendingCommit) return HandwritingTransition(state = state)
        val top = state.candidates.firstOrNull()
        val recorded = if (top != null) {
            recordSentText(state, top, nowMs, nextEntryId())
        } else {
            state
        }
        val cleared = recorded.copy(
            recognitionState = RecognitionResultState.Idle,
            isPendingCommit = false,
            autoSendProgress = 0f
        )
        return HandwritingTransition(
            state = cleared,
            textsToSend = listOfNotNull(top),
            shouldCancelTimers = true
        )
    }

    private fun prependOverlayEntry(
        current: List<SentOverlayEntry>,
        entry: SentOverlayEntry
    ): List<SentOverlayEntry> {
        return (listOf(entry) + current).take(MAX_SENT_OVERLAY_ENTRIES)
    }
}
