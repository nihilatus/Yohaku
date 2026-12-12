package com.example.ink

import com.example.data.PreferenceConstraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedSymbolManagerTest {

    @Test
    fun togglePinAddsRemovesAndEnforcesMaxLimit() {
        val base = listOf("，", "。")

        val pinned = PinnedSymbolManager.togglePin(base, "？")
        assertEquals(PinToggleResult.PINNED, pinned.result)
        assertEquals(listOf("，", "。", "？"), pinned.updatedSymbols)

        val unpinned = PinnedSymbolManager.togglePin(pinned.updatedSymbols!!, "。")
        assertEquals(PinToggleResult.UNPINNED, unpinned.result)
        assertEquals(listOf("，", "？"), unpinned.updatedSymbols)

        val blank = PinnedSymbolManager.togglePin(base, "   ")
        assertEquals(PinToggleResult.UNPINNED, blank.result)
        assertNull(blank.updatedSymbols)

        val fullList = (1..SymbolCatalog.MAX_PINNED_SYMBOLS).map { "S$it" }
        val limitHit = PinnedSymbolManager.togglePin(fullList, "NEW")
        assertEquals(PinToggleResult.LIMIT_REACHED, limitHit.result)
        assertNull(limitHit.updatedSymbols)
    }

    @Test
    fun mergeReorderedVisiblePreservesOverflowTailAndDetectsNoOp() {
        val existing = listOf("A", "B", "C", "D", "E", "F")

        // Reorder first 4 visible items; overflow items E, F must remain appended in order
        val merged = PinnedSymbolManager.mergeReorderedVisible(
            existing = existing,
            visibleReordered = listOf("D", "A", "C", "B")
        )
        assertEquals(listOf("D", "A", "C", "B", "E", "F"), merged)

        // Identical order returns null (no write needed)
        val noOp = PinnedSymbolManager.mergeReorderedVisible(
            existing = existing,
            visibleReordered = listOf("A", "B", "C", "D")
        )
        assertNull(noOp)
    }

    @Test
    fun computeDockSlotLayoutAndPartitionRowsRespectCapacityAcrossScreenWidths() {
        val phoneLayout = PinnedSymbolManager.computeDockSlotLayout(maxWidthDp = 360f)
        assertTrue(phoneLayout.baseRowSlots >= 2)
        assertTrue(phoneLayout.fullRowSlots >= 4)
        assertTrue(phoneLayout.visibleCapacity <= SymbolCatalog.MAX_PINNED_SYMBOLS)

        val partitioned = PinnedSymbolManager.partitionRows(
            totalCount = phoneLayout.visibleCapacity,
            layout = phoneLayout
        )
        assertEquals(phoneLayout.baseRowSlots, partitioned.baseIndices.size)
        assertEquals(phoneLayout.fullRowSlots, partitioned.extraRow1Indices.size)
        assertEquals(
            phoneLayout.visibleCapacity,
            partitioned.baseIndices.size + partitioned.extraRow1Indices.size + partitioned.extraRow2Indices.size
        )

        // Wide tablet caps visible capacity cleanly at MAX_PINNED_SYMBOLS
        val tabletLayout = PinnedSymbolManager.computeDockSlotLayout(maxWidthDp = 1200f)
        assertEquals(SymbolCatalog.MAX_PINNED_SYMBOLS, tabletLayout.visibleCapacity)
    }

    @Test
    fun preferenceConstraintsClampToExactSliderBounds() {
        assertEquals(
            PreferenceConstraints.AUTO_SEND_DELAY_MIN_MS,
            PreferenceConstraints.clampAutoSendDelay(100)
        )
        assertEquals(
            PreferenceConstraints.AUTO_SEND_DELAY_MAX_MS,
            PreferenceConstraints.clampAutoSendDelay(9999)
        )
        assertEquals(
            PreferenceConstraints.RECOGNITION_DELAY_MIN_MS,
            PreferenceConstraints.clampRecognitionDelay(50)
        )
        assertEquals(
            PreferenceConstraints.RECOGNITION_DELAY_MAX_MS,
            PreferenceConstraints.clampRecognitionDelay(5000)
        )
        assertEquals(
            PreferenceConstraints.STROKE_WIDTH_MIN_DP,
            PreferenceConstraints.clampStrokeWidth(0.5f),
            0.001f
        )
        assertEquals(
            PreferenceConstraints.STROKE_WIDTH_MAX_DP,
            PreferenceConstraints.clampStrokeWidth(20f),
            0.001f
        )
    }
}
