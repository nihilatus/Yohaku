package com.example.ink

import com.example.ble.ControlKey
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates handwriting state transitions, debounced/manual ML Kit recognition,
 * synchronous language tracking, stroke-revision guards, and validated auto-clear countdowns.
 *
 * Extracted as a pure coroutine coordinator so all race conditions can be deterministically
 * verified on the JVM with fake [InkRecognitionEngine] implementations.
 */
class HandwritingRecognitionCoordinator(
    private val scope: CoroutineScope,
    private val engine: InkRecognitionEngine,
    private val recognitionDelayMsProvider: () -> Int,
    private val autoSendEnabledProvider: () -> Boolean,
    private val autoSendDelayMsProvider: () -> Int,
    private val recognitionFailedFallbackProvider: () -> String,
    private val onSendText: (String) -> Unit,
    private val onSendControlKey: (ControlKey) -> Unit,
    private val onFlash: (String) -> Unit,
    private val clockMs: () -> Long = System::currentTimeMillis,
    initialLanguage: InkLanguage = InkLanguage.ZH_HANT
) {
    private val _padState = MutableStateFlow(HandwritingUiState())
    val padState: StateFlow<HandwritingUiState> = _padState.asStateFlow()

    /**
     * Authoritative in-memory active language updated synchronously before DataStore persistence
     * completes, eliminating language-switch races during async recognition.
     */
    private val _activeLanguage = MutableStateFlow(initialLanguage)
    val activeLanguage: StateFlow<InkLanguage> = _activeLanguage.asStateFlow()

    private val nextSentEntryId = AtomicLong(1L)
    private var recognizeDebounceJob: Job? = null
    private var recognitionJob: Job? = null
    private var autoSendCountdownJob: Job? = null

    fun syncLanguageFromPreferences(language: InkLanguage) {
        if (_activeLanguage.value != language) {
            _activeLanguage.value = language
        }
    }

    fun updateCanvasSize(width: Float, height: Float) {
        _padState.update { HandwritingStateReducer.updateCanvasSize(it, width, height) }
    }

    fun onStrokeStart(x: Float, y: Float, timestampMs: Long) {
        val transition = HandwritingStateReducer.onStrokeStart(
            state = _padState.value,
            x = x,
            y = y,
            strokeTimestampMs = timestampMs,
            nowMs = clockMs(),
            nextEntryId = nextSentEntryId::getAndIncrement
        )
        applyTransition(transition)
    }

    fun onStrokeMove(x: Float, y: Float, timestampMs: Long) {
        _padState.update { HandwritingStateReducer.onStrokeMove(it, x, y, timestampMs) }
    }

    fun onStrokeEnd() {
        applyTransition(HandwritingStateReducer.onStrokeEnd(_padState.value))
    }

    fun undoLastStroke() {
        applyTransition(HandwritingStateReducer.undoLastStroke(_padState.value))
    }

    fun clearCanvas() {
        applyTransition(HandwritingStateReducer.clearCanvas(_padState.value))
    }

    fun selectCandidateAndSend(text: String) {
        val transition = HandwritingStateReducer.selectCandidate(
            state = _padState.value,
            text = text,
            nowMs = clockMs(),
            nextEntryId = nextSentEntryId::getAndIncrement
        )
        applyTransition(transition)
    }

    fun sendPunctuation(symbol: String) {
        val transition = HandwritingStateReducer.sendPunctuation(
            state = _padState.value,
            symbol = symbol,
            nowMs = clockMs(),
            nextEntryId = nextSentEntryId::getAndIncrement
        )
        applyTransition(transition)
    }

    fun sendControlKey(key: ControlKey) {
        val transition = HandwritingStateReducer.onControlKey(
            state = _padState.value,
            key = key,
            nowMs = clockMs(),
            nextEntryId = nextSentEntryId::getAndIncrement
        )
        applyTransition(transition)
    }

    fun pruneExpiredSentEntries(cutoffTimestampMs: Long) {
        _padState.update { HandwritingStateReducer.pruneExpiredSentEntries(it, cutoffTimestampMs) }
    }

    fun updateFlashText(text: String?) {
        _padState.update { it.copy(lastSentFlashText = text) }
    }

    fun onAutoSendEnabledChanged(enabled: Boolean) {
        if (!enabled) {
            autoSendCountdownJob?.cancel()
            autoSendCountdownJob = null
            _padState.update { it.copy(autoSendProgress = 0f) }
        }
    }

    fun onLanguageSelected(language: InkLanguage) {
        _activeLanguage.value = language
        val transition = HandwritingStateReducer.onLanguageChanged(_padState.value)
        applyTransition(transition)
    }

    fun triggerImmediateRecognition(allowAutoClear: Boolean = false) {
        recognizeDebounceJob?.cancel()
        recognizeDebounceJob = null
        autoSendCountdownJob?.cancel()
        autoSendCountdownJob = null
        launchRecognition(allowAutoClear = allowAutoClear)
    }

    fun onAppBackgrounded() {
        // Cancel pending timers so stale strokes never auto-commit while user is away
        cancelAllJobs()
        _padState.update { it.copy(autoSendProgress = 0f) }
    }

    fun cancelAllJobs() {
        recognizeDebounceJob?.cancel()
        recognizeDebounceJob = null
        recognitionJob?.cancel()
        recognitionJob = null
        autoSendCountdownJob?.cancel()
        autoSendCountdownJob = null
    }

    private fun applyTransition(transition: HandwritingTransition) {
        if (transition.shouldCancelTimers) {
            cancelAllJobs()
        }
        _padState.value = transition.state
        transition.textsToSend.forEach(onSendText)
        transition.controlKeyToSend?.let(onSendControlKey)
        transition.flashText?.let(onFlash)
        if (transition.shouldScheduleRecognition) {
            scheduleRecognition()
        }
    }

    private fun scheduleRecognition() {
        cancelAllJobs()
        _padState.update { it.copy(autoSendProgress = 0f) }

        recognizeDebounceJob = scope.launch {
            delay(recognitionDelayMsProvider().toLong().coerceAtLeast(0L))
            launchRecognition(allowAutoClear = autoSendEnabledProvider())
        }
    }

    private fun launchRecognition(allowAutoClear: Boolean) {
        // Cancel any previously running recognition job so manual and auto recognition
        // can never overlap or overwrite one another.
        recognitionJob?.cancel()
        autoSendCountdownJob?.cancel()

        val languageAtStart = _activeLanguage.value
        val snapshot = HandwritingStateReducer.captureRecognitionSnapshot(
            state = _padState.value,
            activeLanguage = languageAtStart
        ) ?: return

        recognitionJob = scope.launch {
            _padState.update { current ->
                HandwritingStateReducer.onRecognitionStarted(
                    state = current,
                    snapshot = snapshot,
                    activeLanguage = _activeLanguage.value
                )
            }

            val result = try {
                engine.recognize(
                    language = snapshot.language,
                    strokes = snapshot.strokes,
                    canvasWidth = snapshot.canvasWidth,
                    canvasHeight = snapshot.canvasHeight,
                    preContext = snapshot.preContext
                )
            } catch (ce: CancellationException) {
                throw ce
            }

            result.fold(
                onSuccess = { candidates ->
                    var accepted = false
                    _padState.update { current ->
                        val outcome = HandwritingStateReducer.onRecognitionSuccess(
                            state = current,
                            snapshot = snapshot,
                            activeLanguage = _activeLanguage.value,
                            candidates = candidates
                        )
                        accepted = outcome.accepted
                        outcome.state
                    }
                    if (accepted && allowAutoClear && candidates.isNotEmpty() && autoSendEnabledProvider()) {
                        startAutoClearCountdown(
                            totalDelayMs = autoSendDelayMsProvider(),
                            expectedRevision = snapshot.strokeRevision,
                            expectedLanguage = snapshot.language
                        )
                    }
                },
                onFailure = { err ->
                    val fallback = recognitionFailedFallbackProvider()
                    val errorMsg = err.localizedMessage ?: fallback
                    _padState.update { current ->
                        HandwritingStateReducer.onRecognitionFailure(
                            state = current,
                            snapshot = snapshot,
                            activeLanguage = _activeLanguage.value,
                            errorMessage = errorMsg
                        ).state
                    }
                }
            )
        }
    }

    private fun startAutoClearCountdown(
        totalDelayMs: Int,
        expectedRevision: Long,
        expectedLanguage: InkLanguage
    ) {
        autoSendCountdownJob?.cancel()
        autoSendCountdownJob = scope.launch {
            val steps = COUNTDOWN_STEPS
            val stepDelay = (totalDelayMs / steps).coerceAtLeast(16).toLong()
            for (step in 1..steps) {
                delay(stepDelay)
                val current = _padState.value
                if (!isCountdownStillValid(current, expectedRevision, expectedLanguage)) {
                    _padState.update { it.copy(autoSendProgress = 0f) }
                    return@launch
                }
                _padState.update { it.copy(autoSendProgress = step.toFloat() / steps) }
            }
            _padState.update { latest ->
                HandwritingStateReducer.onAutoClearCountdownFinished(
                    state = latest,
                    autoSendEnabled = autoSendEnabledProvider(),
                    expectedRevision = expectedRevision,
                    expectedLanguage = expectedLanguage
                )
            }
        }
    }

    private fun isCountdownStillValid(
        state: HandwritingUiState,
        expectedRevision: Long,
        expectedLanguage: InkLanguage
    ): Boolean {
        return autoSendEnabledProvider() &&
            _activeLanguage.value == expectedLanguage &&
            state.strokeRevision == expectedRevision &&
            state.recognizedRevision == expectedRevision &&
            state.recognizedLanguage == expectedLanguage &&
            state.strokes.isNotEmpty() &&
            state.activeStrokePoints.isEmpty() &&
            state.candidates.isNotEmpty()
    }

    companion object {
        private const val COUNTDOWN_STEPS = 24
    }
}
