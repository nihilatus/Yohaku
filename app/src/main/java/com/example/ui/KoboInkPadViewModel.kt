package com.example.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.ble.BleLogEntry
import com.example.ble.BleServerConfig
import com.example.ble.BleServerState
import com.example.ble.ControlKey
import com.example.ble.KoboBleGattServer
import com.example.data.AppPreferences
import com.example.data.UserPreferencesRepository
import com.example.ink.DigitalInkManager
import com.example.ink.HandwritingStateReducer
import com.example.ink.HandwritingTransition
import com.example.ink.HandwritingUiState
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ink.PinToggleResult
import com.example.ink.PinnedSymbolManager
import com.example.ink.RecognitionResultState
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class KoboDestination(@StringRes val labelRes: Int) {
    PAD(R.string.nav_pad),
    DEBUG(R.string.nav_debug),
    SETTINGS(R.string.nav_settings)
}

class KoboInkPadViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesRepo = UserPreferencesRepository(application.applicationContext)
    private val inkManager = DigitalInkManager()
    private val bleServer = KoboBleGattServer(application.applicationContext)

    val preferences: StateFlow<AppPreferences> = preferencesRepo.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppPreferences()
    )

    val bleState: StateFlow<BleServerState> = bleServer.state
    val bleLogs: StateFlow<List<BleLogEntry>> = bleServer.logs
    val modelStates: StateFlow<Map<InkLanguage, ModelDownloadState>> = inkManager.modelStates

    private val _padState = MutableStateFlow(HandwritingUiState())
    val padState: StateFlow<HandwritingUiState> = _padState.asStateFlow()

    private val _currentDestination = MutableStateFlow(KoboDestination.PAD)
    val currentDestination: StateFlow<KoboDestination> = _currentDestination.asStateFlow()

    private var recognizeDebounceJob: Job? = null
    private var autoSendCountdownJob: Job? = null
    private var flashClearJob: Job? = null
    private val nextSentEntryId = AtomicLong(1L)

    init {
        viewModelScope.launch {
            inkManager.checkAllModels()
        }
    }

    // Navigation
    fun selectDestination(destination: KoboDestination) {
        _currentDestination.value = destination
    }

    fun navigateBackToPad(): Boolean {
        return if (_currentDestination.value != KoboDestination.PAD) {
            _currentDestination.value = KoboDestination.PAD
            true
        } else {
            false
        }
    }

    // BLE Hardware & Permission Facade (keeps bleServer encapsulated)
    fun requiredBlePermissions(): Array<String> = bleServer.requiredPermissions()

    fun refreshBluetoothHardware() {
        bleServer.refreshHardwareState()
    }

    fun onBluetoothAuthorizationChanged() {
        bleServer.refreshHardwareState()
        if (bleServer.hasBlePermissions() && bleState.value.bluetoothEnabled) {
            bleServer.start(preferences.value.bleConfig)
        }
    }

    fun toggleBleServer() {
        if (bleState.value.isRunning) {
            bleServer.stop()
        } else {
            bleServer.start(preferences.value.bleConfig)
        }
    }

    // Handwriting & Input Actions
    fun updateCanvasSize(width: Float, height: Float) {
        _padState.update { HandwritingStateReducer.updateCanvasSize(it, width, height) }
    }

    fun onStrokeStart(x: Float, y: Float, timestampMs: Long) {
        val transition = HandwritingStateReducer.onStrokeStart(
            state = _padState.value,
            x = x,
            y = y,
            strokeTimestampMs = timestampMs,
            nowMs = System.currentTimeMillis(),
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

    fun triggerImmediateRecognition() {
        cancelTimers()
        viewModelScope.launch {
            runRecognitionNow(allowAutoClear = false)
        }
    }

    fun selectCandidateAndSend(text: String) {
        val transition = HandwritingStateReducer.selectCandidate(
            state = _padState.value,
            text = text,
            nowMs = System.currentTimeMillis(),
            nextEntryId = nextSentEntryId::getAndIncrement
        )
        applyTransition(transition)
    }

    fun sendPunctuation(symbol: String) {
        val transition = HandwritingStateReducer.sendPunctuation(
            state = _padState.value,
            symbol = symbol,
            nowMs = System.currentTimeMillis(),
            nextEntryId = nextSentEntryId::getAndIncrement
        )
        applyTransition(transition)
    }

    fun sendControlKey(key: ControlKey) {
        val transition = HandwritingStateReducer.onControlKey(
            state = _padState.value,
            key = key,
            nowMs = System.currentTimeMillis(),
            nextEntryId = nextSentEntryId::getAndIncrement
        )
        applyTransition(transition)
    }

    fun pruneExpiredSentEntries(cutoffTimestampMs: Long) {
        _padState.update { HandwritingStateReducer.pruneExpiredSentEntries(it, cutoffTimestampMs) }
    }

    // Language, Symbols & Offline Models
    fun selectLanguage(language: InkLanguage) {
        viewModelScope.launch {
            preferencesRepo.setLanguageAndDefaultWidth(language)
            val state = modelStates.value[language]
            if (state !is ModelDownloadState.Ready) {
                inkManager.checkModel(language)
            }
            if (_padState.value.isPendingCommit) {
                clearCanvas()
            } else if (_padState.value.strokes.isNotEmpty()) {
                runRecognitionNow(allowAutoClear = false)
            }
        }
    }

    fun togglePinSymbol(symbol: String): PinToggleResult {
        val prefs = preferences.value
        val outcome = PinnedSymbolManager.togglePin(
            current = prefs.pinnedSymbolsFor(),
            symbol = symbol
        )
        outcome.updatedSymbols?.let { updated ->
            viewModelScope.launch {
                preferencesRepo.setPinnedSymbols(prefs.language, prefs.fullWidthPunctuation, updated)
            }
        }
        return outcome.result
    }

    fun reorderPinnedSymbols(visibleReordered: List<String>) {
        val prefs = preferences.value
        val merged = PinnedSymbolManager.mergeReorderedVisible(
            existing = prefs.pinnedSymbolsFor(),
            visibleReordered = visibleReordered
        ) ?: return
        viewModelScope.launch {
            preferencesRepo.setPinnedSymbols(prefs.language, prefs.fullWidthPunctuation, merged)
        }
    }

    fun resetPinnedSymbolsForCurrentMode() {
        val prefs = preferences.value
        viewModelScope.launch {
            preferencesRepo.resetPinnedSymbols(prefs.language, prefs.fullWidthPunctuation)
        }
    }

    fun downloadModel(language: InkLanguage) {
        viewModelScope.launch {
            val ok = inkManager.downloadModel(language)
            if (ok && language == preferences.value.language && _padState.value.strokes.isNotEmpty()) {
                runRecognitionNow(allowAutoClear = preferences.value.autoSendEnabled)
            }
        }
    }

    fun deleteModel(language: InkLanguage) {
        viewModelScope.launch { inkManager.deleteModel(language) }
    }

    // Preferences & BLE Diagnostics
    fun setAutoSendEnabled(enabled: Boolean) {
        if (!enabled) {
            autoSendCountdownJob?.cancel()
            _padState.update { it.copy(autoSendProgress = 0f) }
        }
        viewModelScope.launch { preferencesRepo.setAutoSendEnabled(enabled) }
    }

    fun setAutoSendDelayMs(delayMs: Int) {
        viewModelScope.launch { preferencesRepo.setAutoSendDelayMs(delayMs) }
    }

    fun setRecognitionDelayMs(delayMs: Int) {
        viewModelScope.launch { preferencesRepo.setRecognitionDelayMs(delayMs) }
    }

    fun setFullWidthPunctuation(fullWidth: Boolean) {
        viewModelScope.launch { preferencesRepo.setFullWidthPunctuation(fullWidth) }
    }

    fun setStrokeWidthDp(widthDp: Float) {
        viewModelScope.launch { preferencesRepo.setStrokeWidthDp(widthDp) }
    }

    fun setDarkPaperMode(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setDarkPaperMode(enabled) }
    }

    fun setShowSentOverlay(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setShowSentOverlay(enabled) }
    }

    fun saveBleConfigAndRestart(config: BleServerConfig) {
        viewModelScope.launch {
            preferencesRepo.updateBleConfig(config)
            if (bleState.value.isRunning) {
                bleServer.restart(config)
            } else {
                bleServer.start(config)
            }
        }
    }

    fun sendTestUtf8Packet() {
        bleServer.sendTestUtf8Packet()
        triggerFlash(getApplication<Application>().getString(R.string.flash_test_utf8_sent))
    }

    fun sendTestHidKey() {
        bleServer.sendTestHidKey()
        triggerFlash(getApplication<Application>().getString(R.string.flash_test_hid_sent))
    }

    fun clearBleLogs() {
        bleServer.clearLogs()
    }

    // Internal Pipeline
    private fun applyTransition(transition: HandwritingTransition) {
        if (transition.shouldCancelTimers) {
            cancelTimers()
        }
        _padState.value = transition.state
        transition.textsToSend.forEach { bleServer.sendText(it) }
        transition.controlKeyToSend?.let { bleServer.sendControlKey(it) }
        transition.flashText?.let { triggerFlash(it) }
        if (transition.shouldScheduleRecognition) {
            scheduleRecognition()
        }
    }

    private fun scheduleRecognition() {
        cancelTimers()
        _padState.update { it.copy(autoSendProgress = 0f) }

        recognizeDebounceJob = viewModelScope.launch {
            delay(preferences.value.recognitionDelayMs.toLong())
            runRecognitionNow(allowAutoClear = preferences.value.autoSendEnabled)
        }
    }

    private suspend fun runRecognitionNow(allowAutoClear: Boolean) {
        val snapshot = _padState.value
        if (snapshot.strokes.isEmpty()) return

        _padState.update { it.copy(recognitionState = RecognitionResultState.Recognizing) }
        val prefs = preferences.value
        val result = inkManager.recognize(
            language = prefs.language,
            strokes = snapshot.strokes,
            canvasWidth = snapshot.canvasWidth,
            canvasHeight = snapshot.canvasHeight,
            preContext = snapshot.recognitionPreContext
        )

        result.fold(
            onSuccess = { candidates ->
                _padState.update {
                    it.copy(
                        recognitionState = RecognitionResultState.Candidates(candidates),
                        isPendingCommit = false
                    )
                }
                if (allowAutoClear && candidates.isNotEmpty()) {
                    startAutoClearCountdown(prefs.autoSendDelayMs)
                }
            },
            onFailure = { err ->
                val fallback = getApplication<Application>().getString(R.string.error_recognition_failed)
                _padState.update {
                    it.copy(
                        recognitionState = RecognitionResultState.Error(
                            err.localizedMessage ?: fallback
                        ),
                        isPendingCommit = false,
                        autoSendProgress = 0f
                    )
                }
            }
        )
    }

    private fun startAutoClearCountdown(totalDelayMs: Int) {
        autoSendCountdownJob?.cancel()
        autoSendCountdownJob = viewModelScope.launch {
            val steps = 24
            val stepDelay = (totalDelayMs / steps).coerceAtLeast(16).toLong()
            for (step in 1..steps) {
                delay(stepDelay)
                _padState.update { it.copy(autoSendProgress = step.toFloat() / steps) }
            }
            _padState.update { latest ->
                HandwritingStateReducer.onAutoClearCountdownFinished(
                    state = latest,
                    autoSendEnabled = preferences.value.autoSendEnabled
                )
            }
        }
    }

    private fun triggerFlash(text: String) {
        flashClearJob?.cancel()
        _padState.update { it.copy(lastSentFlashText = text) }
        flashClearJob = viewModelScope.launch {
            delay(FLASH_DURATION_MS)
            _padState.update { it.copy(lastSentFlashText = null) }
        }
    }

    private fun cancelTimers() {
        recognizeDebounceJob?.cancel()
        autoSendCountdownJob?.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        cancelTimers()
        bleServer.release()
        inkManager.release()
    }

    companion object {
        private const val FLASH_DURATION_MS = 1400L
    }
}
