package com.example.ink

data class PinToggleOutcome(
    val result: PinToggleResult,
    val updatedSymbols: List<String>?
)

data class DockSlotLayout(
    val baseRowSlots: Int,
    val fullRowSlots: Int,
    val visibleCapacity: Int
)

data class PinnedSymbolRows(
    val baseIndices: List<Int>,
    val extraRow1Indices: List<Int>,
    val extraRow2Indices: List<Int>
)

/**
 * Pure pinned-symbol mutation, reorder merging, and responsive multi-row slot calculation.
 */
object PinnedSymbolManager {

    fun togglePin(
        current: List<String>,
        symbol: String,
        maxPinned: Int = SymbolCatalog.MAX_PINNED_SYMBOLS
    ): PinToggleOutcome {
        val trimmed = symbol.trim()
        if (trimmed.isEmpty()) {
            return PinToggleOutcome(result = PinToggleResult.UNPINNED, updatedSymbols = null)
        }
        if (trimmed in current) {
            return PinToggleOutcome(
                result = PinToggleResult.UNPINNED,
                updatedSymbols = current.filterNot { it == trimmed }
            )
        }
        if (current.size >= maxPinned) {
            return PinToggleOutcome(result = PinToggleResult.LIMIT_REACHED, updatedSymbols = null)
        }
        return PinToggleOutcome(
            result = PinToggleResult.PINNED,
            updatedSymbols = current + trimmed
        )
    }

    /**
     * Merges a user-reordered subset of visible pinned symbols back with any off-screen overflow
     * symbols, preserving order and enforcing [maxPinned]. Returns null when nothing changed.
     */
    fun mergeReorderedVisible(
        existing: List<String>,
        visibleReordered: List<String>,
        maxPinned: Int = SymbolCatalog.MAX_PINNED_SYMBOLS
    ): List<String>? {
        val cleanedVisible = visibleReordered
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val overflowTail = existing.filterNot { it in cleanedVisible }
        val merged = (cleanedVisible + overflowTail).take(maxPinned)
        return if (merged == existing) null else merged
    }

    /**
     * Calculates how many symbol keys fit in the base row (flanked by width-toggle and sheet button)
     * plus up to 2 full-width overflow rows above it, capped at [maxPinned].
     */
    fun computeDockSlotLayout(
        maxWidthDp: Float,
        spacingDp: Float = 6f,
        minTileWidthDp: Float = 48f,
        widthToggleWidthDp: Float = 54f,
        expandButtonWidthDp: Float = 68f,
        maxPinned: Int = SymbolCatalog.MAX_PINNED_SYMBOLS
    ): DockSlotLayout {
        val fullRowSlots = ((maxWidthDp + spacingDp) / (minTileWidthDp + spacingDp))
            .toInt()
            .coerceAtLeast(4)
        val baseMiddleWidth = (maxWidthDp - widthToggleWidthDp - expandButtonWidthDp - spacingDp * 2f)
            .coerceAtLeast(minTileWidthDp * 2f)
        val baseRowSlots = ((baseMiddleWidth + spacingDp) / (minTileWidthDp + spacingDp))
            .toInt()
            .coerceAtLeast(2)
        val visibleCapacity = (baseRowSlots + fullRowSlots * 2).coerceAtMost(maxPinned)
        return DockSlotLayout(
            baseRowSlots = baseRowSlots,
            fullRowSlots = fullRowSlots,
            visibleCapacity = visibleCapacity
        )
    }

    fun partitionRows(totalCount: Int, layout: DockSlotLayout): PinnedSymbolRows {
        val safeCount = totalCount.coerceAtLeast(0)
        val baseEnd = safeCount.coerceAtMost(layout.baseRowSlots)
        val baseIndices = (0 until baseEnd).toList()

        val row1Start = layout.baseRowSlots
        val row1End = safeCount.coerceAtMost(layout.baseRowSlots + layout.fullRowSlots)
        val extraRow1Indices = if (row1End > row1Start) (row1Start until row1End).toList() else emptyList()

        val row2Start = layout.baseRowSlots + layout.fullRowSlots
        val row2End = safeCount.coerceAtMost(layout.baseRowSlots + layout.fullRowSlots * 2)
        val extraRow2Indices = if (row2End > row2Start) (row2Start until row2End).toList() else emptyList()

        return PinnedSymbolRows(
            baseIndices = baseIndices,
            extraRow1Indices = extraRow1Indices,
            extraRow2Indices = extraRow2Indices
        )
    }
}
