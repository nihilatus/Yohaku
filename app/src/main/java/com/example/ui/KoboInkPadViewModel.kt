package com.example.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.ble.BleEnqueueResult
import com.example.ble.BleLogEntry
import com.example.ble.BleRejectReason
import com.example.ble.BleServerConfig
import com.example.ble.BleServerState
import com.example.ble.ControlKey
import com.example.ble.KoboBleGattServer
import com.example.data.AppPreferences
import com.example.data.UserPreferencesRepository
import com.example.ink.DigitalInkManager
import com.example.ink.HandwritingRecognitionCoordinator
import com.example.ink.HandwritingUiState
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ink.PinToggleResult
import com.example.ink.PinnedSymbolManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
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

    private var flashClearJob: Job? = null

    private val coordinator = HandwritingRecognitionCoordinator(
        scope = viewModelScope,
        engine = inkManager,
        recognitionDelayMsProvider = { preferences.value.recognitionDelayMs },
        autoSendEnabledProvider = { preferences.value.autoSendEnabled },
        autoSendDelayMsProvider = { preferences.value.autoSendDelayMs },
        recognitionFailedFallbackProvider = {
            getApplication<Application>().getString(R.string.error_recognition_failed)
        },
        onSendText = { text ->
            val result = bleServer.sendText(text)
            if (result is BleEnqueueResult.Rejected && result.reason != BleRejectReason.NO_CONNECTED_CLIENT) {
                triggerFlash(result.message)
            }
        },
        onSendControlKey = { key ->
            val result = bleServer.sendControlKey(key)
            if (result is BleEnqueueResult.Rejected && result.reason != BleRejectReason.NO_CONNECTED_CLIENT) {
                triggerFlash(result.message)
            }
        },
        onFlash = ::triggerFlash
    )

    val padState: StateFlow<HandwritingUiState> = coordinator.padState
    val activeLanguage: StateFlow<InkLanguage> = coordinator.activeLanguage

    private val _currentDestination = MutableStateFlow(KoboDestination.PAD)
    val currentDestination: StateFlow<KoboDestination> = _currentDestination.asStateFlow()

    @Volatile
    private var hasSyncedInitialLanguage = false

    init {
        viewModelScope.launch {
            inkManager.checkAllModels()
        }
        viewModelScope.launch {
            preferencesRepo.preferencesFlow.collect { prefs ->
                if (!hasSyncedInitialLanguage) {
                    hasSyncedInitialLanguage = true
                    coordinator.syncLanguageFromPreferences(prefs.language)
                }
                bleServer.updateLiveConfig(prefs.bleConfig)
                bleServer.syncTrustPreferences(
                    trustedAddresses = prefs.trustedBleDevices,
                    selectedTarget = prefs.selectedBleTarget
                )
            }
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

    // Lifecycle & BLE Hardware Facade
    fun requiredBlePermissions(): Array<String> = bleServer.requiredPermissions()

    fun refreshBluetoothHardware() {
        bleServer.refreshHardwareState()
    }

    fun onAppForegrounded() {
        bleServer.onAppForegrounded()
    }

    fun onAppBackgrounded() {
        coordinator.onAppBackgrounded()
        bleServer.onAppBackgrounded()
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

    fun setDeviceTrusted(address: String, trusted: Boolean) {
        val updated = bleServer.setDeviceTrusted(address, trusted)
        val target = bleState.value.selectedTargetAddress
        viewModelScope.launch {
            preferencesRepo.updateTrustedDevices(updated, target)
        }
    }

    fun selectTargetDevice(address: String) {
        if (bleServer.selectTargetDevice(address)) {
            val trusted = bleState.value.trustedDeviceAddresses
            viewModelScope.launch {
                preferencesRepo.updateTrustedDevices(trusted, address)
            }
        }
    }

    fun setVerbosePayloadLogging(enabled: Boolean) {
        val nextConfig = preferences.value.bleConfig.copy(verbosePayloadLogging = enabled)
        bleServer.updateLiveConfig(nextConfig)
        viewModelScope.launch {
            preferencesRepo.setVerbosePayloadLogging(enabled)
        }
    }

    fun recoverBleLink() {
        bleServer.recoverDesynchronizedLink()
        triggerFlash(getApplication<Application>().getString(R.string.flash_ble_recovering))
    }

    // Handwriting & Input Actions
    fun updateCanvasSize(width: Float, height: Float) {
        coordinator.updateCanvasSize(width, height)
    }

    fun onStrokeStart(x: Float, y: Float, timestampMs: Long) {
        coordinator.onStrokeStart(x, y, timestampMs)
    }

    fun onStrokeMove(x: Float, y: Float, timestampMs: Long) {
        coordinator.onStrokeMove(x, y, timestampMs)
    }

    fun onStrokeEnd() {
        coordinator.onStrokeEnd()
    }

    fun undoLastStroke() {
        coordinator.undoLastStroke()
    }

    fun clearCanvas() {
        coordinator.clearCanvas()
    }

    fun triggerImmediateRecognition() {
        coordinator.triggerImmediateRecognition(allowAutoClear = false)
    }

    fun selectCandidateAndSend(text: String) {
        coordinator.selectCandidateAndSend(text)
    }

    fun sendPunctuation(symbol: String) {
        coordinator.sendPunctuation(symbol)
    }

    fun sendControlKey(key: ControlKey) {
        coordinator.sendControlKey(key)
    }

    fun pruneExpiredSentEntries(cutoffTimestampMs: Long) {
        coordinator.pruneExpiredSentEntries(cutoffTimestampMs)
    }

    // Language, Symbols & Offline Models
    fun selectLanguage(language: InkLanguage) {
        // Update authoritative language synchronously and invalidate any in-flight recognition
        // before DataStore finishes writing asynchronously.
        hasSyncedInitialLanguage = true
        coordinator.onLanguageSelected(language)

        viewModelScope.launch {
            preferencesRepo.setLanguageAndDefaultWidth(language)
            val state = modelStates.value[language]
            if (state !is ModelDownloadState.Ready) {
                inkManager.checkModel(language)
            }
            if (coordinator.activeLanguage.value == language && padState.value.strokes.isNotEmpty()) {
                coordinator.triggerImmediateRecognition(allowAutoClear = false)
            }
        }
    }

    fun togglePinSymbol(symbol: String): PinToggleResult {
        val prefs = preferences.value
        val lang = activeLanguage.value
        val outcome = PinnedSymbolManager.togglePin(
            current = prefs.pinnedSymbolsFor(targetLanguage = lang),
            symbol = symbol
        )
        outcome.updatedSymbols?.let { updated ->
            viewModelScope.launch {
                preferencesRepo.setPinnedSymbols(lang, prefs.fullWidthPunctuation, updated)
            }
        }
        return outcome.result
    }

    fun reorderPinnedSymbols(visibleReordered: List<String>) {
        val prefs = preferences.value
        val lang = activeLanguage.value
        val merged = PinnedSymbolManager.mergeReorderedVisible(
            existing = prefs.pinnedSymbolsFor(targetLanguage = lang),
            visibleReordered = visibleReordered
        ) ?: return
        viewModelScope.launch {
            preferencesRepo.setPinnedSymbols(lang, prefs.fullWidthPunctuation, merged)
        }
    }

    fun resetPinnedSymbolsForCurrentMode() {
        val prefs = preferences.value
        val lang = activeLanguage.value
        viewModelScope.launch {
            preferencesRepo.resetPinnedSymbols(lang, prefs.fullWidthPunctuation)
        }
    }

    fun downloadModel(language: InkLanguage) {
        viewModelScope.launch {
            val ok = inkManager.downloadModel(language)
            if (ok && language == activeLanguage.value && padState.value.strokes.isNotEmpty()) {
                coordinator.triggerImmediateRecognition(allowAutoClear = preferences.value.autoSendEnabled)
            }
        }
    }

    fun deleteModel(language: InkLanguage) {
        viewModelScope.launch { inkManager.deleteModel(language) }
    }

    // Preferences & BLE Diagnostics
    fun setAutoSendEnabled(enabled: Boolean) {
        coordinator.onAutoSendEnabledChanged(enabled)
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
        val result = bleServer.sendTestUtf8Packet()
        val msg = when (result) {
            is BleEnqueueResult.Enqueued ->
                getApplication<Application>().getString(R.string.flash_test_utf8_queued)
            is BleEnqueueResult.Rejected -> result.message
        }
        triggerFlash(msg)
    }

    fun sendTestHidKey() {
        val result = bleServer.sendTestHidKey()
        val msg = when (result) {
            is BleEnqueueResult.Enqueued ->
                getApplication<Application>().getString(R.string.flash_test_hid_queued)
            is BleEnqueueResult.Rejected -> result.message
        }
        triggerFlash(msg)
    }

    fun clearBleLogs() {
        bleServer.clearLogs()
    }

    private fun triggerFlash(text: String) {
        flashClearJob?.cancel()
        coordinator.updateFlashText(text)
        flashClearJob = viewModelScope.launch {
            delay(FLASH_DURATION_MS)
            coordinator.updateFlashText(null)
        }
    }

    override fun onCleared() {
        super.onCleared()
        flashClearJob?.cancel()
        coordinator.cancelAllJobs()
        bleServer.release()
        inkManager.release()
    }

    companion object {
        private const val FLASH_DURATION_MS = 1800L
    }
}
