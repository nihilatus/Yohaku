package com.example.ink

data class SymbolCategory(
    val id: String,
    val title: String,
    val symbols: List<String>
)

enum class PinToggleResult {
    PINNED,
    UNPINNED,
    LIMIT_REACHED
}

/**
 * Language-aware punctuation presets, categorized symbol tables, and safe DataStore serialization.
 */
object SymbolCatalog {

    const val MAX_PINNED_SYMBOLS = 32
    private const val DELIMITER = "\u001F"

    fun modeKey(language: InkLanguage, fullWidth: Boolean): String {
        val widthTag = if (fullWidth) "full" else "half"
        return "${language.bcp47Tag}_$widthTag"
    }

    fun defaultFullWidthFor(language: InkLanguage): Boolean = when (language) {
        InkLanguage.ZH_HANT, InkLanguage.JA -> true
        InkLanguage.EN_US -> false
    }

    fun defaultPinnedSymbols(language: InkLanguage, fullWidth: Boolean): List<String> {
        return when (language) {
            InkLanguage.ZH_HANT -> if (fullWidth) {
                listOf("，", "。", "、", "？", "！", "：", "；", "「", "」", "（", "）", "……", "——", "《", "》")
            } else {
                listOf(",", ".", "?", "!", ":", ";", "(", ")", "\"", "'", "-", "/")
            }

            InkLanguage.EN_US -> if (fullWidth) {
                listOf("，", "。", "？", "！", "：", "；", "（", "）", "「", "」", "—", "…")
            } else {
                listOf(",", ".", "?", "!", "'", "\"", ":", ";", "-", "(", ")", "/", "@", "#")
            }

            InkLanguage.JA -> if (fullWidth) {
                listOf("、", "。", "・", "？", "！", "「", "」", "『", "』", "（", "）", "ー", "〜", "…", "：", "；")
            } else {
                listOf(",", ".", "?", "!", "-", "~", "(", ")", ":", ";", "/", "'")
            }
        }
    }

    fun categoriesFor(language: InkLanguage, fullWidth: Boolean): List<SymbolCategory> {
        val zhPunctFull = SymbolCategory(
            id = "zh_punct",
            title = "繁中標點",
            symbols = listOf("，", "。", "、", "？", "！", "：", "；", "……", "——", "·", "．", "～", "｜", "／")
        )
        val zhBrackets = SymbolCategory(
            id = "zh_brackets",
            title = "引號括號",
            symbols = listOf("「", "」", "『", "』", "（", "）", "《", "》", "〈", "〉", "【", "】", "〔", "〕", "｛", "｝")
        )
        val jaPunctFull = SymbolCategory(
            id = "ja_punct",
            title = "日文標點",
            symbols = listOf("、", "。", "・", "ー", "〜", "…", "‥", "？", "！", "：", "；", "々", "〆", "〇", "※")
        )
        val jaBrackets = SymbolCategory(
            id = "ja_brackets",
            title = "日文括號",
            symbols = listOf("「", "」", "『", "』", "（", "）", "【", "】", "〈", "〉", "《", "》", "［", "］", "〝", "〟")
        )
        val enPunctHalf = SymbolCategory(
            id = "en_punct",
            title = "英文標點",
            symbols = listOf(",", ".", "?", "!", "'", "\"", ":", ";", "-", "—", "…", "(", ")", "[", "]", "{", "}", "/", "\\", "_")
        )
        val techAndMath = SymbolCategory(
            id = "tech_math",
            title = "數理與技術",
            symbols = listOf("@", "#", "$", "%", "&", "*", "+", "=", "<", ">", "~", "`", "|", "^", "±", "×", "÷", "≠", "≤", "≥", "°")
        )
        val editorialMarks = SymbolCategory(
            id = "editorial",
            title = "筆記與排版",
            symbols = listOf("•", "◦", "▪", "▫", "→", "←", "↑", "↓", "✓", "✗", "★", "☆", "※", "§", "¶", "¥", "€", "£")
        )

        return when (language) {
            InkLanguage.ZH_HANT -> if (fullWidth) {
                listOf(zhPunctFull, zhBrackets, editorialMarks, techAndMath, enPunctHalf)
            } else {
                listOf(enPunctHalf, techAndMath, editorialMarks, zhPunctFull, zhBrackets)
            }

            InkLanguage.EN_US -> if (fullWidth) {
                listOf(zhPunctFull, zhBrackets, enPunctHalf, techAndMath, editorialMarks)
            } else {
                listOf(enPunctHalf, techAndMath, editorialMarks, zhPunctFull, zhBrackets)
            }

            InkLanguage.JA -> if (fullWidth) {
                listOf(jaPunctFull, jaBrackets, editorialMarks, techAndMath, enPunctHalf)
            } else {
                listOf(enPunctHalf, techAndMath, jaPunctFull, jaBrackets, editorialMarks)
            }
        }
    }

    fun encode(symbols: List<String>): String = symbols.joinToString(DELIMITER)

    fun decode(raw: String): List<String> {
        if (raw.isEmpty()) return emptyList()
        return raw.split(DELIMITER).filter { it.isNotEmpty() }.take(MAX_PINNED_SYMBOLS)
    }
}
