package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ble.BleConstants
import com.example.ble.BleServerConfig
import com.example.ink.InkLanguage
import com.example.ink.SymbolCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.koboInkPadDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kobo_inkpad_preferences"
)

/**
 * Single source of truth for user preference bounds and defaults shared by DataStore persistence
 * and Settings UI sliders.
 */
object PreferenceConstraints {
    const val AUTO_SEND_DELAY_MIN_MS = 500
    const val AUTO_SEND_DELAY_MAX_MS = 2000
    const val AUTO_SEND_DELAY_DEFAULT_MS = 950
    const val AUTO_SEND_SLIDER_STEPS = 14

    const val RECOGNITION_DELAY_MIN_MS = 200
    const val RECOGNITION_DELAY_MAX_MS = 1000
    const val RECOGNITION_DELAY_DEFAULT_MS = 420
    const val RECOGNITION_SLIDER_STEPS = 15

    const val STROKE_WIDTH_MIN_DP = 2.5f
    const val STROKE_WIDTH_MAX_DP = 8.0f
    const val STROKE_WIDTH_DEFAULT_DP = 4.5f

    fun clampAutoSendDelay(delayMs: Int): Int =
        delayMs.coerceIn(AUTO_SEND_DELAY_MIN_MS, AUTO_SEND_DELAY_MAX_MS)

    fun clampRecognitionDelay(delayMs: Int): Int =
        delayMs.coerceIn(RECOGNITION_DELAY_MIN_MS, RECOGNITION_DELAY_MAX_MS)

    fun clampStrokeWidth(widthDp: Float): Float =
        widthDp.coerceIn(STROKE_WIDTH_MIN_DP, STROKE_WIDTH_MAX_DP)
}

data class AppPreferences(
    val language: InkLanguage = InkLanguage.ZH_HANT,
    val autoSendEnabled: Boolean = true,
    val autoSendDelayMs: Int = PreferenceConstraints.AUTO_SEND_DELAY_DEFAULT_MS,
    val recognitionDelayMs: Int = PreferenceConstraints.RECOGNITION_DELAY_DEFAULT_MS,
    val fullWidthPunctuation: Boolean = true,
    val strokeWidthDp: Float = PreferenceConstraints.STROKE_WIDTH_DEFAULT_DP,
    val darkPaperMode: Boolean = false,
    val showSentOverlay: Boolean = true,
    val bleConfig: BleServerConfig = BleServerConfig(),
    val trustedBleDevices: Set<String> = emptySet(),
    val selectedBleTarget: String? = null,
    val customPinnedSymbols: Map<String, List<String>> = emptyMap()
) {
    fun pinnedSymbolsFor(
        targetLanguage: InkLanguage = language,
        fullWidth: Boolean = fullWidthPunctuation
    ): List<String> {
        val key = SymbolCatalog.modeKey(targetLanguage, fullWidth)
        return customPinnedSymbols[key]
            ?: SymbolCatalog.defaultPinnedSymbols(targetLanguage, fullWidth)
    }
}

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language_tag")
        val AUTO_SEND_ENABLED = booleanPreferencesKey("auto_send_enabled")
        val AUTO_SEND_DELAY_MS = intPreferencesKey("auto_send_delay_ms")
        val RECOGNITION_DELAY_MS = intPreferencesKey("recognition_delay_ms")
        val FULL_WIDTH_PUNCT = booleanPreferencesKey("full_width_punct")
        val STROKE_WIDTH_DP = floatPreferencesKey("stroke_width_dp")
        val DARK_PAPER_MODE = booleanPreferencesKey("dark_paper_mode")
        val SHOW_SENT_OVERLAY = booleanPreferencesKey("show_sent_overlay")

        val DEVICE_NAME = stringPreferencesKey("ble_device_name")
        val SERVICE_UUID = stringPreferencesKey("ble_custom_service_uuid")
        val TX_UUID = stringPreferencesKey("ble_custom_tx_uuid")
        val RX_UUID = stringPreferencesKey("ble_custom_rx_uuid")
        val MIRROR_ASCII_HID = booleanPreferencesKey("ble_mirror_ascii_hid")
        val VERBOSE_PAYLOAD_LOGGING = booleanPreferencesKey("ble_verbose_payload_logging")
        val REQUIRE_ENCRYPTED_UTF8 = booleanPreferencesKey("ble_require_encrypted_utf8_link")
        val TRUSTED_BLE_DEVICES = stringSetPreferencesKey("ble_trusted_devices")
        val SELECTED_BLE_TARGET = stringPreferencesKey("ble_selected_target")

        fun pinnedSymbolsKey(modeKey: String) = stringPreferencesKey("pinned_symbols_$modeKey")
    }

    val preferencesFlow: Flow<AppPreferences> = context.koboInkPadDataStore.data.map { prefs ->
        val pinnedMap = buildMap<String, List<String>> {
            for (lang in InkLanguage.entries) {
                for (full in listOf(true, false)) {
                    val mKey = SymbolCatalog.modeKey(lang, full)
                    val stored = prefs[Keys.pinnedSymbolsKey(mKey)]
                    if (stored != null) {
                        put(mKey, SymbolCatalog.decode(stored))
                    }
                }
            }
        }

        AppPreferences(
            language = InkLanguage.fromTag(prefs[Keys.LANGUAGE] ?: InkLanguage.ZH_HANT.bcp47Tag),
            autoSendEnabled = prefs[Keys.AUTO_SEND_ENABLED] ?: true,
            autoSendDelayMs = PreferenceConstraints.clampAutoSendDelay(
                prefs[Keys.AUTO_SEND_DELAY_MS] ?: PreferenceConstraints.AUTO_SEND_DELAY_DEFAULT_MS
            ),
            recognitionDelayMs = PreferenceConstraints.clampRecognitionDelay(
                prefs[Keys.RECOGNITION_DELAY_MS] ?: PreferenceConstraints.RECOGNITION_DELAY_DEFAULT_MS
            ),
            fullWidthPunctuation = prefs[Keys.FULL_WIDTH_PUNCT] ?: true,
            strokeWidthDp = PreferenceConstraints.clampStrokeWidth(
                prefs[Keys.STROKE_WIDTH_DP] ?: PreferenceConstraints.STROKE_WIDTH_DEFAULT_DP
            ),
            darkPaperMode = prefs[Keys.DARK_PAPER_MODE] ?: false,
            showSentOverlay = prefs[Keys.SHOW_SENT_OVERLAY] ?: true,
            bleConfig = BleServerConfig(
                deviceName = prefs[Keys.DEVICE_NAME] ?: BleConstants.DEFAULT_DEVICE_NAME,
                customServiceUuid = prefs[Keys.SERVICE_UUID] ?: BleConstants.DEFAULT_KOBO_SERVICE_UUID,
                customTxUuid = prefs[Keys.TX_UUID] ?: BleConstants.DEFAULT_KOBO_TX_UUID,
                customRxUuid = prefs[Keys.RX_UUID] ?: BleConstants.DEFAULT_KOBO_RX_UUID,
                mirrorAsciiOverHid = prefs[Keys.MIRROR_ASCII_HID] ?: true,
                verbosePayloadLogging = prefs[Keys.VERBOSE_PAYLOAD_LOGGING] ?: false,
                requireEncryptedUtf8Link = prefs[Keys.REQUIRE_ENCRYPTED_UTF8] ?: false
            ),
            trustedBleDevices = prefs[Keys.TRUSTED_BLE_DEVICES] ?: emptySet(),
            selectedBleTarget = prefs[Keys.SELECTED_BLE_TARGET],
            customPinnedSymbols = pinnedMap
        )
    }

    suspend fun setLanguageAndDefaultWidth(language: InkLanguage) {
        context.koboInkPadDataStore.edit {
            it[Keys.LANGUAGE] = language.bcp47Tag
            it[Keys.FULL_WIDTH_PUNCT] = SymbolCatalog.defaultFullWidthFor(language)
        }
    }

    suspend fun setPinnedSymbols(language: InkLanguage, fullWidth: Boolean, symbols: List<String>) {
        val mKey = SymbolCatalog.modeKey(language, fullWidth)
        context.koboInkPadDataStore.edit {
            it[Keys.pinnedSymbolsKey(mKey)] = SymbolCatalog.encode(symbols)
        }
    }

    suspend fun resetPinnedSymbols(language: InkLanguage, fullWidth: Boolean) {
        val mKey = SymbolCatalog.modeKey(language, fullWidth)
        context.koboInkPadDataStore.edit {
            it.remove(Keys.pinnedSymbolsKey(mKey))
        }
    }

    suspend fun setAutoSendEnabled(enabled: Boolean) {
        context.koboInkPadDataStore.edit { it[Keys.AUTO_SEND_ENABLED] = enabled }
    }

    suspend fun setAutoSendDelayMs(delayMs: Int) {
        context.koboInkPadDataStore.edit {
            it[Keys.AUTO_SEND_DELAY_MS] = PreferenceConstraints.clampAutoSendDelay(delayMs)
        }
    }

    suspend fun setRecognitionDelayMs(delayMs: Int) {
        context.koboInkPadDataStore.edit {
            it[Keys.RECOGNITION_DELAY_MS] = PreferenceConstraints.clampRecognitionDelay(delayMs)
        }
    }

    suspend fun setFullWidthPunctuation(fullWidth: Boolean) {
        context.koboInkPadDataStore.edit { it[Keys.FULL_WIDTH_PUNCT] = fullWidth }
    }

    suspend fun setStrokeWidthDp(widthDp: Float) {
        context.koboInkPadDataStore.edit {
            it[Keys.STROKE_WIDTH_DP] = PreferenceConstraints.clampStrokeWidth(widthDp)
        }
    }

    suspend fun setDarkPaperMode(enabled: Boolean) {
        context.koboInkPadDataStore.edit { it[Keys.DARK_PAPER_MODE] = enabled }
    }

    suspend fun setShowSentOverlay(enabled: Boolean) {
        context.koboInkPadDataStore.edit { it[Keys.SHOW_SENT_OVERLAY] = enabled }
    }

    suspend fun setVerbosePayloadLogging(enabled: Boolean) {
        context.koboInkPadDataStore.edit { it[Keys.VERBOSE_PAYLOAD_LOGGING] = enabled }
    }

    suspend fun updateTrustedDevices(trustedAddresses: Set<String>, selectedTarget: String?) {
        context.koboInkPadDataStore.edit {
            it[Keys.TRUSTED_BLE_DEVICES] = trustedAddresses
            if (selectedTarget != null) {
                it[Keys.SELECTED_BLE_TARGET] = selectedTarget
            } else {
                it.remove(Keys.SELECTED_BLE_TARGET)
            }
        }
    }

    suspend fun updateBleConfig(config: BleServerConfig) {
        context.koboInkPadDataStore.edit {
            it[Keys.DEVICE_NAME] = config.deviceName.trim().ifEmpty { BleConstants.DEFAULT_DEVICE_NAME }
            it[Keys.SERVICE_UUID] = config.customServiceUuid.trim()
            it[Keys.TX_UUID] = config.customTxUuid.trim()
            it[Keys.RX_UUID] = config.customRxUuid.trim()
            it[Keys.MIRROR_ASCII_HID] = config.mirrorAsciiOverHid
            it[Keys.VERBOSE_PAYLOAD_LOGGING] = config.verbosePayloadLogging
            it[Keys.REQUIRE_ENCRYPTED_UTF8] = config.requireEncryptedUtf8Link
        }
    }
}
