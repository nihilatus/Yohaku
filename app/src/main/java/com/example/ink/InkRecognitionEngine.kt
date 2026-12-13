package com.example.ink

import kotlinx.coroutines.flow.StateFlow

/**
 * Abstraction over offline handwriting recognition to enable deterministic JVM tests
 * for stroke-revision races, cancellation, and language-switch ordering.
 */
interface InkRecognitionEngine {
    val modelStates: StateFlow<Map<InkLanguage, ModelDownloadState>>

    suspend fun checkAllModels()
    suspend fun checkModel(language: InkLanguage): ModelDownloadState
    suspend fun downloadModel(language: InkLanguage): Boolean
    suspend fun deleteModel(language: InkLanguage): Boolean

    suspend fun recognize(
        language: InkLanguage,
        strokes: List<InkStroke>,
        canvasWidth: Float,
        canvasHeight: Float,
        preContext: String = ""
    ): Result<List<String>>

    fun release()
}
