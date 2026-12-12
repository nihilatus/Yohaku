package com.example.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.AppPreferences
import com.example.ink.HandwritingUiState
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ink.PinToggleResult
import com.example.ink.RecognitionResultState
import com.example.ui.screens.HandwritingPadScreen
import com.example.ui.theme.KoboInkPadTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HandwritingPadRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun stringResourcesFormatCleanlyWithoutMissingPlaceholders() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertEquals("手寫板", context.getString(R.string.nav_pad))
        assertEquals("GATT 日誌", context.getString(R.string.nav_debug))
        assertEquals("設定", context.getString(R.string.nav_settings))
        assertEquals(
            "已連線 Kobo · MTU 247",
            context.getString(R.string.status_connected_client, "Kobo", 247)
        )
        assertEquals(
            "全部候選字（共 6 個）",
            context.getString(R.string.candidates_expanded_header, 6)
        )
        assertTrue(
            context.getString(R.string.settings_stroke_width_label, 4.5f).contains("4.5")
        )
    }

    @Test
    fun expandingCandidatesShowsAllPanelAndSelectingTriggersCallback() {
        var selectedCandidate: String? = null
        val candidates = listOf("墨", "黑", "默", "點", "黛", "黔")
        val actions = HandwritingPadActions(
            onCanvasSizeChanged = { _, _ -> },
            onStrokeStart = { _, _, _ -> },
            onStrokeMove = { _, _, _ -> },
            onStrokeEnd = {},
            onUndo = {},
            onClearCanvas = {},
            onManualRecognize = {},
            onSelectCandidate = { selectedCandidate = it },
            onTogglePunctuationWidth = {},
            onSendPunctuation = {},
            onTogglePinSymbol = { PinToggleResult.PINNED },
            onReorderPinnedSymbols = {},
            onResetPinnedSymbols = {},
            onSendControlKey = {},
            onPruneExpiredSentEntries = {}
        )

        composeTestRule.setContent {
            KoboInkPadTheme {
                HandwritingPadScreen(
                    preferences = AppPreferences(),
                    padState = HandwritingUiState(
                        recognitionState = RecognitionResultState.Candidates(candidates),
                        isPendingCommit = true
                    ),
                    modelStates = mapOf(InkLanguage.ZH_HANT to ModelDownloadState.Ready),
                    actions = actions
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("expand_candidates_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("expanded_candidates_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("expanded_candidate_item_2").performClick()
        composeTestRule.waitForIdle()

        assertEquals("默", selectedCandidate)
    }
}
