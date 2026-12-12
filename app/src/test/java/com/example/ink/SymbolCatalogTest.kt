package com.example.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SymbolCatalogTest {

    @Test
    fun languageDefaultsAdaptPunctuationAndWidth() {
        assertTrue(SymbolCatalog.defaultFullWidthFor(InkLanguage.ZH_HANT))
        assertTrue(SymbolCatalog.defaultFullWidthFor(InkLanguage.JA))
        assertFalse(SymbolCatalog.defaultFullWidthFor(InkLanguage.EN_US))

        val zh = SymbolCatalog.defaultPinnedSymbols(InkLanguage.ZH_HANT, fullWidth = true)
        val en = SymbolCatalog.defaultPinnedSymbols(InkLanguage.EN_US, fullWidth = false)
        val ja = SymbolCatalog.defaultPinnedSymbols(InkLanguage.JA, fullWidth = true)

        assertTrue("，".let { it in zh })
        assertTrue("「".let { it in zh })
        assertTrue(",".let { it in en })
        assertTrue("?".let { it in en })
        assertTrue("、".let { it in ja })
        assertTrue("・".let { it in ja })
        assertTrue("ー".let { it in ja })
    }

    @Test
    fun encodeDecodePreservesArbitraryPunctuationAndCustomSymbols() {
        val original = listOf("，", ",", "|", "\"", "'", "※", "【】", "→")
        val encoded = SymbolCatalog.encode(original)
        val decoded = SymbolCatalog.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun decodeEnforcesMax32PinnedSymbols() {
        val oversized = (1..45).map { "S$it" }
        val decoded = SymbolCatalog.decode(SymbolCatalog.encode(oversized))
        assertEquals(SymbolCatalog.MAX_PINNED_SYMBOLS, decoded.size)
        assertEquals("S1", decoded.first())
        assertEquals("S32", decoded.last())
    }
}
