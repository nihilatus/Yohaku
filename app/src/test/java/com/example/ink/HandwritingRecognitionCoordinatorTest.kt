package com.example.ink

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HandwritingRecognitionCoordinatorTest {

    private data class PendingRecognitionCall(
        val language: InkLanguage,
        val strokeCount: Int,
        val deferred: CompletableDeferred<Result<List<String>>>
    )

    private class FakeInkRecognitionEngine : InkRecognitionEngine {
        override val modelStates: StateFlow<Map<InkLanguage, ModelDownloadState>> = MutableStateFlow(
            InkLanguage.entries.associateWith { ModelDownloadState.Ready }
        )

        val calls = mutableListOf<PendingRecognitionCall>()

        override suspend fun checkAllModels() = Unit
        override suspend fun checkModel(language: InkLanguage): ModelDownloadState = ModelDownloadState.Ready
        override suspend fun downloadModel(language: InkLanguage): Boolean = true
        override suspend fun deleteModel(language: InkLanguage): Boolean = true

        override suspend fun recognize(
            language: InkLanguage,
            strokes: List<InkStroke>,
            canvasWidth: Float,
            canvasHeight: Float,
            preContext: String
        ): Result<List<String>> {
            val deferred = CompletableDeferred<Result<List<String>>>()
            calls.add(PendingRecognitionCall(language, strokes.size, deferred))
            return deferred.await()
        }

        override fun release() = Unit
    }

    private fun drawOneStroke(coordinator: HandwritingRecognitionCoordinator, baseX: Float = 10f) {
        coordinator.onStrokeStart(baseX, 10f, 100L)
        coordinator.onStrokeMove(baseX + 20f, 30f, 120L)
        coordinator.onStrokeEnd()
    }

    @Test
    fun revisionUnchangedAcceptsRecognitionResult() = runTest {
        val engine = FakeInkRecognitionEngine()
        val coordinator = HandwritingRecognitionCoordinator(
            scope = backgroundScope,
            engine = engine,
            recognitionDelayMsProvider = { 200 },
            autoSendEnabledProvider = { false },
            autoSendDelayMsProvider = { 800 },
            recognitionFailedFallbackProvider = { "辨識失敗" },
            onSendText = {},
            onSendControlKey = {},
            onFlash = {}
        )

        drawOneStroke(coordinator)
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(1, engine.calls.size)

        engine.calls[0].deferred.complete(Result.success(listOf("山", "出")))
        runCurrent()

        assertEquals(listOf("山", "出"), coordinator.padState.value.candidates)
        assertEquals(coordinator.padState.value.strokeRevision, coordinator.padState.value.recognizedRevision)
    }

    @Test
    fun staleResultDiscardedWhenRevisionChangesDuringRecognition() = runTest {
        val engine = FakeInkRecognitionEngine()
        var autoSendEnabled = true
        val sentTexts = mutableListOf<String>()
        val coordinator = HandwritingRecognitionCoordinator(
            scope = backgroundScope,
            engine = engine,
            recognitionDelayMsProvider = { 200 },
            autoSendEnabledProvider = { autoSendEnabled },
            autoSendDelayMsProvider = { 500 },
            recognitionFailedFallbackProvider = { "辨識失敗" },
            onSendText = { sentTexts.add(it) },
            onSendControlKey = {},
            onFlash = {}
        )

        // First stroke starts recognition
        drawOneStroke(coordinator, baseX = 10f)
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(1, engine.calls.size)
        val staleCall = engine.calls[0]

        // User starts writing a second stroke BEFORE first recognition returns!
        coordinator.onStrokeStart(50f, 50f, 400L)
        coordinator.onStrokeMove(70f, 70f, 420L)

        // Late completion of first call MUST NOT update candidates or trigger auto-send
        staleCall.deferred.complete(Result.success(listOf("舊字")))
        advanceTimeBy(1000L)
        runCurrent()

        assertFalse(coordinator.padState.value.candidates.contains("舊字"))
        assertFalse(coordinator.padState.value.isPendingCommit)
        assertTrue(sentTexts.isEmpty())
    }

    @Test
    fun undoWhileRecognizingDiscardsStaleCandidatesAndReRecognizesRemainingStroke() = runTest {
        val engine = FakeInkRecognitionEngine()
        val coordinator = HandwritingRecognitionCoordinator(
            scope = backgroundScope,
            engine = engine,
            recognitionDelayMsProvider = { 200 },
            autoSendEnabledProvider = { false },
            autoSendDelayMsProvider = { 500 },
            recognitionFailedFallbackProvider = { "辨識失敗" },
            onSendText = {},
            onSendControlKey = {},
            onFlash = {}
        )

        drawOneStroke(coordinator, baseX = 10f)
        drawOneStroke(coordinator, baseX = 60f)
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(1, engine.calls.size)
        assertEquals(2, engine.calls[0].strokeCount)

        // Undo second stroke while recognition of 2-stroke ink is in flight
        coordinator.undoLastStroke()
        // Old result finishes late -> MUST be discarded
        engine.calls[0].deferred.complete(Result.success(listOf("二筆舊字")))
        runCurrent()
        assertFalse(coordinator.padState.value.candidates.contains("二筆舊字"))

        // Debounce triggers fresh recognition for remaining 1 stroke
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(2, engine.calls.size)
        assertEquals(1, engine.calls[1].strokeCount)
        engine.calls[1].deferred.complete(Result.success(listOf("一筆新字")))
        runCurrent()

        assertEquals(listOf("一筆新字"), coordinator.padState.value.candidates)
    }

    @Test
    fun clearCanvasWhileRecognizingPreventsStaleCandidatesFromReappearing() = runTest {
        val engine = FakeInkRecognitionEngine()
        val coordinator = HandwritingRecognitionCoordinator(
            scope = backgroundScope,
            engine = engine,
            recognitionDelayMsProvider = { 200 },
            autoSendEnabledProvider = { true },
            autoSendDelayMsProvider = { 500 },
            recognitionFailedFallbackProvider = { "辨識失敗" },
            onSendText = {},
            onSendControlKey = {},
            onFlash = {}
        )

        drawOneStroke(coordinator)
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(1, engine.calls.size)

        // Clear canvas while recognition is in flight
        coordinator.clearCanvas()
        // Stale result returns late -> MUST NOT re-populate candidates or start countdown
        engine.calls[0].deferred.complete(Result.success(listOf("幽靈字")))
        advanceTimeBy(1000L)
        runCurrent()

        assertEquals(RecognitionResultState.Idle, coordinator.padState.value.recognitionState)
        assertTrue(coordinator.padState.value.candidates.isEmpty())
        assertFalse(coordinator.padState.value.isPendingCommit)
    }

    @Test
    fun languageSwitchDiscardsOldLanguageResultAndUsesNewLanguageImmediately() = runTest {
        val engine = FakeInkRecognitionEngine()
        val coordinator = HandwritingRecognitionCoordinator(
            scope = backgroundScope,
            engine = engine,
            recognitionDelayMsProvider = { 200 },
            autoSendEnabledProvider = { false },
            autoSendDelayMsProvider = { 500 },
            recognitionFailedFallbackProvider = { "辨識失敗" },
            onSendText = {},
            onSendControlKey = {},
            onFlash = {},
            initialLanguage = InkLanguage.ZH_HANT
        )

        drawOneStroke(coordinator)
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(1, engine.calls.size)
        assertEquals(InkLanguage.ZH_HANT, engine.calls[0].language)

        // Switch language synchronously to EN_US before ZH_HANT completes
        coordinator.onLanguageSelected(InkLanguage.EN_US)
        coordinator.triggerImmediateRecognition(allowAutoClear = false)
        runCurrent()

        assertEquals(2, engine.calls.size)
        assertEquals(InkLanguage.EN_US, engine.calls[1].language)

        // Old ZH_HANT result arrives AFTER EN_US result -> MUST NOT overwrite EN_US
        engine.calls[1].deferred.complete(Result.success(listOf("A")))
        runCurrent()
        assertEquals(listOf("A"), coordinator.padState.value.candidates)

        engine.calls[0].deferred.complete(Result.success(listOf("中")))
        advanceUntilIdle()
        assertEquals(listOf("A"), coordinator.padState.value.candidates)
        assertEquals(InkLanguage.EN_US, coordinator.padState.value.recognizedLanguage)
    }

    @Test
    fun concurrentManualAndAutoRecognitionNeverCrossContaminate() = runTest {
        val engine = FakeInkRecognitionEngine()
        val coordinator = HandwritingRecognitionCoordinator(
            scope = backgroundScope,
            engine = engine,
            recognitionDelayMsProvider = { 200 },
            autoSendEnabledProvider = { true },
            autoSendDelayMsProvider = { 500 },
            recognitionFailedFallbackProvider = { "辨識失敗" },
            onSendText = {},
            onSendControlKey = {},
            onFlash = {}
        )

        drawOneStroke(coordinator)
        // Auto recognition starts at 200ms
        advanceTimeBy(210L)
        runCurrent()
        assertEquals(1, engine.calls.size)

        // User taps manual recognize while auto recognition is still running
        coordinator.triggerImmediateRecognition(allowAutoClear = false)
        runCurrent()
        assertEquals(2, engine.calls.size)

        // First (cancelled auto) completes late with different result, second completes with manual result
        engine.calls[1].deferred.complete(Result.success(listOf("手動結果")))
        engine.calls[0].deferred.complete(Result.success(listOf("過期自動結果")))
        runCurrent()

        assertEquals(listOf("手動結果"), coordinator.padState.value.candidates)
        // Because manual recognition had allowAutoClear=false, it should NOT enter pendingCommit
        assertFalse(coordinator.padState.value.isPendingCommit)
    }

    @Test
    fun autoSendCountdownValidatesRevisionAndAutoSendToggleBeforeCommit() = runTest {
        val engine = FakeInkRecognitionEngine()
        var autoSendEnabled = true
        val coordinator = HandwritingRecognitionCoordinator(
            scope = backgroundScope,
            engine = engine,
            recognitionDelayMsProvider = { 200 },
            autoSendEnabledProvider = { autoSendEnabled },
            autoSendDelayMsProvider = { 600 },
            recognitionFailedFallbackProvider = { "辨識失敗" },
            onSendText = {},
            onSendControlKey = {},
            onFlash = {}
        )

        // Scenario A: autoSend disabled halfway through countdown
        drawOneStroke(coordinator)
        advanceTimeBy(250L)
        runCurrent()
        engine.calls[0].deferred.complete(Result.success(listOf("墨")))
        runCurrent()

        advanceTimeBy(300L)
        autoSendEnabled = false
        coordinator.onAutoSendEnabledChanged(false)
        advanceTimeBy(500L)
        runCurrent()
        assertFalse(coordinator.padState.value.isPendingCommit)
        assertEquals(1, coordinator.padState.value.strokes.size)

        // Scenario B: Reducer-level direct check when revision mismatches expectedRevision
        val validState = coordinator.padState.value
        val staleRevisionResult = HandwritingStateReducer.onAutoClearCountdownFinished(
            state = validState,
            autoSendEnabled = true,
            expectedRevision = validState.strokeRevision - 1L,
            expectedLanguage = InkLanguage.ZH_HANT
        )
        assertFalse(staleRevisionResult.isPendingCommit)
        assertEquals(1, staleRevisionResult.strokes.size)

        // Scenario C: Reducer-level direct check when revision & language match -> transitions to pendingCommit
        val matchingResult = HandwritingStateReducer.onAutoClearCountdownFinished(
            state = validState,
            autoSendEnabled = true,
            expectedRevision = validState.strokeRevision,
            expectedLanguage = InkLanguage.ZH_HANT
        )
        assertTrue(matchingResult.isPendingCommit)
        assertTrue(matchingResult.strokes.isEmpty())
    }
}
