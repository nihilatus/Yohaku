package com.example.ink

/**
 * Supported offline ML Kit Digital Ink Recognition languages.
 */
enum class InkLanguage(
    val bcp47Tag: String,
    val shortLabel: String,
    val fullLabel: String
) {
    ZH_HANT("zh-Hant", "繁中", "繁體中文 (zh-Hant)"),
    EN_US("en-US", "英文", "English (en-US)"),
    JA("ja", "日文", "日本語 (ja)");

    companion object {
        fun fromTag(tag: String): InkLanguage {
            return entries.firstOrNull { it.bcp47Tag == tag } ?: ZH_HANT
        }
    }
}

data class SentOverlayEntry(
    val id: Long,
    val text: String,
    val timestampMs: Long
)

data class InkPoint(
    val x: Float,
    val y: Float,
    val timestampMs: Long
)

data class InkStroke(
    val points: List<InkPoint>
)

sealed interface ModelDownloadState {
    data object Checking : ModelDownloadState
    data object NotDownloaded : ModelDownloadState
    data object Downloading : ModelDownloadState
    data object Ready : ModelDownloadState
    data class Error(val message: String) : ModelDownloadState
}

sealed interface RecognitionResultState {
    data object Idle : RecognitionResultState
    data object Recognizing : RecognitionResultState
    data class Candidates(val items: List<String>) : RecognitionResultState
    data class Error(val message: String) : RecognitionResultState
}
