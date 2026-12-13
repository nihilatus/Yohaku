package com.example.ui

import android.content.Intent
import android.os.BatteryManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.ble.AdvertisingState
import com.example.ble.AndroidBatteryMonitor
import com.example.ble.BleBondState
import com.example.ble.BleDispatcherState
import com.example.ble.BleServerState
import com.example.ble.ConnectedBleClient
import com.example.data.AppPreferences
import com.example.ui.screens.BleDebugScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.KoboInkPadTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BleDebugAndSettingsRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun bleDebugScreenShowsMaskedMacTrustAndRecoveryControls() {
        var trustedAddr: String? = null
        var trustedFlag: Boolean? = null
        var recovered = false
        var verboseToggled: Boolean? = null

        val client = ConnectedBleClient(
            address = "AA:BB:CC:DD:EE:FF",
            name = "Kobo Libra",
            mtu = 247,
            hidSubscribed = true,
            utf8Subscribed = true,
            bondState = BleBondState.BONDED,
            isTrusted = false,
            isSelectedTarget = false
        )
        val state = BleServerState(
            bluetoothEnabled = true,
            hasPermissions = true,
            advertisingState = AdvertisingState.Advertising(includeCustomUuidInScanResponse = true),
            dispatcherState = BleDispatcherState.Desynchronized(
                deviceAddress = client.address,
                reason = "callback timeout"
            ),
            connectedClients = listOf(client),
            totalPacketsSent = 5,
            totalPacketsFailed = 1,
            totalBytesSent = 42,
            batteryLevelPercent = 73
        )

        composeTestRule.setContent {
            KoboInkPadTheme {
                BleDebugScreen(
                    bleState = state,
                    logs = emptyList(),
                    actions = BleDebugActions(
                        onSendTestUtf8 = {},
                        onSendTestHid = {},
                        onClearLogs = {},
                        onToggleTrustDevice = { addr, trust ->
                            trustedAddr = addr
                            trustedFlag = trust
                        },
                        onSelectTargetDevice = {},
                        onToggleVerboseLogging = { verboseToggled = it },
                        onRecoverLink = { recovered = true }
                    )
                )
            }
        }
        composeTestRule.waitForIdle()

        // Masked MAC is displayed (full MAC is NOT displayed)
        composeTestRule.onNodeWithText("Kobo Libra (AA:BB:••:••:EE:FF)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("debug_error_banner").assertIsDisplayed()

        composeTestRule.onNodeWithTag("debug_trust_button_AA:BB:••:••:EE:FF").performClick()
        composeTestRule.onNodeWithTag("debug_recover_link_button").performClick()
        composeTestRule.onNodeWithTag("ble_debug_log_list")
            .performScrollToNode(hasTestTag("debug_verbose_logging_switch"))
        composeTestRule.onNodeWithTag("debug_verbose_logging_switch").performClick()
        composeTestRule.waitForIdle()

        assertEquals("AA:BB:CC:DD:EE:FF", trustedAddr)
        assertEquals(true, trustedFlag)
        assertTrue(recovered)
        assertEquals(true, verboseToggled)
    }

    @Test
    fun settingsScreenDisplaysReadOnlySystemBluetoothNameAndSecurityToggles() {
        composeTestRule.setContent {
            KoboInkPadTheme {
                SettingsScreen(
                    preferences = AppPreferences(),
                    systemBluetoothName = "Pixel 9",
                    modelStates = emptyMap(),
                    actions = SettingsActions(
                        onSaveBleConfig = {},
                        onDownloadModel = {},
                        onDeleteModel = {},
                        onSetAutoSendEnabled = {},
                        onSetAutoSendDelayMs = {},
                        onSetRecognitionDelayMs = {},
                        onSetStrokeWidthDp = {},
                        onSetDarkPaperMode = {},
                        onSetShowSentOverlay = {}
                    )
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_system_bt_name_info")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("系統藍牙名稱：Pixel 9").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_encrypted_utf8_switch")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_verbose_log_switch")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun androidBatteryMonitorExtractsRealPercentageAndClampsBounds() {
        val intent = Intent(Intent.ACTION_BATTERY_CHANGED).apply {
            putExtra(BatteryManager.EXTRA_LEVEL, 64)
            putExtra(BatteryManager.EXTRA_SCALE, 100)
        }
        assertEquals(64, AndroidBatteryMonitor.extractPercentFromIntent(intent))
        assertArrayEquals(byteArrayOf(64.toByte()), AndroidBatteryMonitor.toBatteryCharacteristicBytes(64))
        assertArrayEquals(byteArrayOf(100.toByte()), AndroidBatteryMonitor.toBatteryCharacteristicBytes(150))
        assertArrayEquals(byteArrayOf(0.toByte()), AndroidBatteryMonitor.toBatteryCharacteristicBytes(-5))
    }
}
