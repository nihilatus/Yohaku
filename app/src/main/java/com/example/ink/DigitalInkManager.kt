package com.example.ink

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Manages offline Google ML Kit Digital Ink Recognition models and inference for
 * Traditional Chinese (zh-Hant), English (en-US), and Japanese (ja).
 */
class DigitalInkManager : InkRecognitionEngine {

    private val remoteModelManager: RemoteModelManager by lazy {
        RemoteModelManager.getInstance()
    }

    private val models = ConcurrentHashMap<InkLanguage, DigitalInkRecognitionModel>()
    private val recognizers = ConcurrentHashMap<InkLanguage, DigitalInkRecognizer>()

    private val _modelStates = MutableStateFlow<Map<InkLanguage, ModelDownloadState>>(
        InkLanguage.entries.associateWith { ModelDownloadState.Checking }
    )
    override val modelStates: StateFlow<Map<InkLanguage, ModelDownloadState>> = _modelStates.asStateFlow()

    private fun getOrCreateModel(language: InkLanguage): DigitalInkRecognitionModel {
        return models.getOrPut(language) {
            val identifier = DigitalInkRecognitionModelIdentifier.fromLanguageTag(language.bcp47Tag)
                ?: throw IllegalStateException("不支援的語言標籤：${language.bcp47Tag}")
            DigitalInkRecognitionModel.builder(identifier).build()
        }
    }

    private fun getOrCreateRecognizer(language: InkLanguage): DigitalInkRecognizer {
        return recognizers.getOrPut(language) {
            val model = getOrCreateModel(language)
            DigitalInkRecognition.getClient(
                DigitalInkRecognizerOptions.builder(model).build()
            )
        }
    }

    override suspend fun checkAllModels() {
        InkLanguage.entries.forEach { lang ->
            checkModel(lang)
        }
    }

    override suspend fun checkModel(language: InkLanguage): ModelDownloadState = withContext(Dispatchers.IO) {
        updateModelState(language, ModelDownloadState.Checking)
        try {
            val model = getOrCreateModel(language)
            val downloaded = remoteModelManager.isModelDownloaded(model).awaitResult()
            val next = if (downloaded) ModelDownloadState.Ready else ModelDownloadState.NotDownloaded
            updateModelState(language, next)
            next
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val err = ModelDownloadState.Error("無法檢查模型狀態：${e.localizedMessage ?: "未知錯誤"}")
            updateModelState(language, err)
            err
        }
    }

    override suspend fun downloadModel(language: InkLanguage): Boolean = withContext(Dispatchers.IO) {
        updateModelState(language, ModelDownloadState.Downloading)
        try {
            val model = getOrCreateModel(language)
            val conditions = DownloadConditions.Builder().build()
            remoteModelManager.download(model, conditions).awaitResult()
            val verified = remoteModelManager.isModelDownloaded(model).awaitResult()
            if (verified) {
                updateModelState(language, ModelDownloadState.Ready)
                true
            } else {
                updateModelState(language, ModelDownloadState.Error("模型下載後驗證未完成，請重試"))
                false
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            updateModelState(
                language,
                ModelDownloadState.Error("下載失敗：${e.localizedMessage ?: "請檢查網路連線"}")
            )
            false
        }
    }

    override suspend fun deleteModel(language: InkLanguage): Boolean = withContext(Dispatchers.IO) {
        try {
            recognizers.remove(language)?.close()
            val model = getOrCreateModel(language)
            remoteModelManager.deleteDownloadedModel(model).awaitResult()
            updateModelState(language, ModelDownloadState.NotDownloaded)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            updateModelState(
                language,
                ModelDownloadState.Error("刪除失敗：${e.localizedMessage ?: "未知錯誤"}")
            )
            false
        }
    }

    override suspend fun recognize(
        language: InkLanguage,
        strokes: List<InkStroke>,
        canvasWidth: Float,
        canvasHeight: Float,
        preContext: String
    ): Result<List<String>> = withContext(Dispatchers.Default) {
        if (strokes.isEmpty()) return@withContext Result.success(emptyList())
        ensureActive()

        val currentState = _modelStates.value[language]
        if (currentState !is ModelDownloadState.Ready) {
            val checked = checkModel(language)
            ensureActive()
            if (checked !is ModelDownloadState.Ready) {
                return@withContext Result.failure(
                    IllegalStateException("${language.fullLabel} 離線模型尚未下載")
                )
            }
        }

        try {
            val inkBuilder = Ink.builder()
            strokes.forEach { stroke ->
                if (stroke.points.isNotEmpty()) {
                    val strokeBuilder = Ink.Stroke.builder()
                    stroke.points.forEach { pt ->
                        strokeBuilder.addPoint(Ink.Point.create(pt.x, pt.y, pt.timestampMs))
                    }
                    inkBuilder.addStroke(strokeBuilder.build())
                }
            }
            val ink = inkBuilder.build()

            val recognizer = getOrCreateRecognizer(language)
            val result = if (canvasWidth > 0f && canvasHeight > 0f) {
                val context = RecognitionContext.builder()
                    .setPreContext(preContext.takeLast(20))
                    .setWritingArea(WritingArea(canvasWidth, canvasHeight))
                    .build()
                recognizer.recognize(ink, context).awaitResult()
            } else {
                recognizer.recognize(ink).awaitResult()
            }
            ensureActive()
            val candidates = result.candidates
                .map { it.text.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(30)
            Result.success(candidates)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun release() {
        recognizers.values.forEach { recognizer ->
            try {
                recognizer.close()
            } catch (_: Exception) {
            }
        }
        recognizers.clear()
    }

    private fun updateModelState(language: InkLanguage, state: ModelDownloadState) {
        _modelStates.update { current ->
            current.toMutableMap().apply { put(language, state) }
        }
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { value ->
            if (cont.isActive) cont.resume(value)
        }
        addOnFailureListener { exception ->
            if (cont.isActive) cont.resumeWithException(exception)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }
}
