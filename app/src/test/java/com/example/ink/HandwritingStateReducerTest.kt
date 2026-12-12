package com.example.ink

import com.example.ble.ControlKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingStateReducerTest {

    private var nextId = 1L
    private fun idGen(): Long = nextId++

    @Test
    fun strokeLifecycleFiltersTinyJittersAndSchedulesRecognition() {
        var state = HandwritingUiState()
        val start = HandwritingStateReducer.onStrokeStart(
            state = state,
            x = 10f,
            y = 10f,
            strokeTimestampMs = 100L,
            nowMs = 100L,
            nextEntryId = ::idGen
        )
        assertTrue(start.shouldCancelTimers)
        assertTrue(start.textsToSend.isEmpty())
        state = start.state

        // < 2px distance (dx^2 + dy^2 = 2 < 4) should be filtered
        state = HandwritingStateReducer.onStrokeMove(state, 11f, 11f, 110L)
        assertEquals(1, state.activeStrokePoints.size)

        // >= 2px distance should be recorded
        state = HandwritingStateReducer.onStrokeMove(state, 20f, 15f, 120L)
        assertEquals(2, state.activeStrokePoints.size)

        val ended = HandwritingStateReducer.onStrokeEnd(state)
        assertTrue(ended.shouldScheduleRecognition)
        assertEquals(1, ended.state.strokes.size)
        assertTrue(ended.state.activeStrokePoints.isEmpty())
    }

    @Test
    fun undoRemovesLastStrokeAndResetsRecognitionWhenEmpty() {
        val stroke1 = InkStroke(listOf(InkPoint(0f, 0f, 1L)))
        val stroke2 = InkStroke(listOf(InkPoint(10f, 10f, 2L)))
        val initial = HandwritingUiState(
            strokes = listOf(stroke1, stroke2),
            recognitionState = RecognitionResultState.Candidates(listOf("好", "女"))
        )

        val afterFirstUndo = HandwritingStateReducer.undoLastStroke(initial)
        assertEquals(1, afterFirstUndo.state.strokes.size)
        assertTrue(afterFirstUndo.shouldScheduleRecognition)
        assertTrue(afterFirstUndo.state.recognitionState is RecognitionResultState.Candidates)

        val afterSecondUndo = HandwritingStateReducer.undoLastStroke(afterFirstUndo.state)
        assertTrue(afterSecondUndo.state.strokes.isEmpty())
        assertFalse(afterSecondUndo.shouldScheduleRecognition)
        assertEquals(RecognitionResultState.Idle, afterSecondUndo.state.recognitionState)
    }

    @Test
    fun autoClearTransitionsToPendingCommitAndNextStrokeAutoSendsTopCandidate() {
        val written = HandwritingUiState(
            strokes = listOf(InkStroke(listOf(InkPoint(5f, 5f, 1L)))),
            recognitionState = RecognitionResultState.Candidates(listOf("書", "畫", "畫")),
            autoSendProgress = 1f
        )

        // Disabled auto-send leaves strokes untouched
        val unchanged = HandwritingStateReducer.onAutoClearCountdownFinished(written, autoSendEnabled = false)
        assertFalse(unchanged.isPendingCommit)
        assertEquals(1, unchanged.strokes.size)

        // Enabled auto-send clears ink but keeps candidates in pending-commit mode
        val pending = HandwritingStateReducer.onAutoClearCountdownFinished(written, autoSendEnabled = true)
        assertTrue(pending.isPendingCommit)
        assertTrue(pending.strokes.isEmpty())
        assertEquals(listOf("書", "畫", "畫"), pending.candidates)
        assertEquals(0f, pending.autoSendProgress)

        // Starting a new stroke auto-commits the top candidate ("書")
        val nextStroke = HandwritingStateReducer.onStrokeStart(
            state = pending,
            x = 40f,
            y = 40f,
            strokeTimestampMs = 500L,
            nowMs = 500L,
            nextEntryId = ::idGen
        )
        assertEquals(listOf("書"), nextStroke.textsToSend)
        assertEquals("書", nextStroke.flashText)
        assertFalse(nextStroke.state.isPendingCommit)
        assertEquals(RecognitionResultState.Idle, nextStroke.state.recognitionState)
        assertEquals("書", nextStroke.state.recognitionPreContext)
        assertEquals("書", nextStroke.state.sentOverlayEntries.first().text)
    }

    @Test
    fun backspaceCancelsPendingCandidateLocallyWithoutSendingHidKey() {
        val pending = HandwritingUiState(
            recognitionState = RecognitionResultState.Candidates(listOf("錯", "措")),
            isPendingCommit = true,
            recognitionPreContext = "先前"
        )

        val transition = HandwritingStateReducer.onControlKey(
            state = pending,
            key = ControlKey.BACKSPACE,
            nowMs = 1000L,
            nextEntryId = ::idGen
        )

        assertTrue(transition.textsToSend.isEmpty())
        assertNull(transition.controlKeyToSend)
        assertEquals("已取消「錯」", transition.flashText)
        assertFalse(transition.state.isPendingCommit)
        assertEquals(RecognitionResultState.Idle, transition.state.recognitionState)
        assertEquals("先前", transition.state.recognitionPreContext)
    }

    @Test
    fun enterAndPunctuationCommitPendingCandidateBeforeDispatching() {
        val pending = HandwritingUiState(
            recognitionState = RecognitionResultState.Candidates(listOf("茶", "菜")),
            isPendingCommit = true,
            recognitionPreContext = "喝"
        )

        val enterOutcome = HandwritingStateReducer.onControlKey(
            state = pending,
            key = ControlKey.ENTER,
            nowMs = 2000L,
            nextEntryId = ::idGen
        )
        assertEquals(listOf("茶"), enterOutcome.textsToSend)
        assertEquals(ControlKey.ENTER, enterOutcome.controlKeyToSend)
        assertEquals("", enterOutcome.state.recognitionPreContext)
        assertEquals(listOf("↵", "茶"), enterOutcome.state.sentOverlayEntries.map { it.text })

        val punctOutcome = HandwritingStateReducer.sendPunctuation(
            state = pending,
            symbol = "。",
            nowMs = 3000L,
            nextEntryId = ::idGen
        )
        assertEquals(listOf("茶", "。"), punctOutcome.textsToSend)
        assertEquals("喝茶。", punctOutcome.state.recognitionPreContext)
        assertEquals(listOf("。", "茶"), punctOutcome.state.sentOverlayEntries.map { it.text })
    }

    @Test
    fun sentOverlayCapsAtTenEntriesAndPrunesExpiredOnes() {
        var state = HandwritingUiState()
        for (i in 1..14) {
            state = HandwritingStateReducer.recordSentText(
                state = state,
                text = "字$i",
                nowMs = i * 1_000L,
                entryId = idGen()
            )
        }
        assertEquals(HandwritingStateReducer.MAX_SENT_OVERLAY_ENTRIES, state.sentOverlayEntries.size)
        assertEquals("字14", state.sentOverlayEntries.first().text)
        assertEquals("字5", state.sentOverlayEntries.last().text)

        val pruned = HandwritingStateReducer.pruneExpiredSentEntries(state, cutoffTimestampMs = 10_000L)
        assertEquals(listOf("字14", "字13", "字12", "字11"), pruned.sentOverlayEntries.map { it.text })
    }

    @Test
    fun preContextIsBoundedToMaxLength() {
        var state = HandwritingUiState()
        state = HandwritingStateReducer.recordSentText(
            state = state,
            text = "012345678901234567890123456789ABCDE",
            nowMs = 100L,
            entryId = idGen()
        )
        assertEquals(HandwritingStateReducer.MAX_PRE_CONTEXT_LENGTH, state.recognitionPreContext.length)
        assertTrue(state.recognitionPreContext.endsWith("ABCDE"))
    }
}
