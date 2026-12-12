package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.ble.ControlKey
import com.example.ink.PinnedSymbolManager
import com.example.ui.theme.LocalEInkColors

private const val DRAG_CLICK_DEBOUNCE_MS = 180L
private val DOCK_SPACING = 6.dp
private val WIDTH_TOGGLE_WIDTH = 54.dp
private val EXPAND_SHEET_WIDTH = 68.dp

@Composable
fun PunctuationAndControlDock(
    fullWidthMode: Boolean,
    pinnedSymbols: List<String>,
    onToggleWidthMode: () -> Unit,
    onPunctuationClick: (String) -> Unit,
    onReorderPinnedSymbols: (List<String>) -> Unit,
    onExpandSymbolSheet: () -> Unit,
    onControlKeyClick: (ControlKey) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        PinnedSymbolsMultiRowArea(
            fullWidthMode = fullWidthMode,
            pinnedSymbols = pinnedSymbols,
            onToggleWidthMode = onToggleWidthMode,
            onPunctuationClick = onPunctuationClick,
            onReorderPinnedSymbols = onReorderPinnedSymbols,
            onExpandSymbolSheet = onExpandSymbolSheet
        )

        ControlKeysRow(onControlKeyClick = onControlKeyClick)
    }
}

@Composable
private fun PinnedSymbolsMultiRowArea(
    fullWidthMode: Boolean,
    pinnedSymbols: List<String>,
    onToggleWidthMode: () -> Unit,
    onPunctuationClick: (String) -> Unit,
    onReorderPinnedSymbols: (List<String>) -> Unit,
    onExpandSymbolSheet: () -> Unit
) {
    val eInk = LocalEInkColors.current
    val haptics = LocalHapticFeedback.current

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val slotLayout = remember(maxWidth) {
            PinnedSymbolManager.computeDockSlotLayout(
                maxWidthDp = maxWidth.value,
                spacingDp = DOCK_SPACING.value,
                widthToggleWidthDp = WIDTH_TOGGLE_WIDTH.value,
                expandButtonWidthDp = EXPAND_SHEET_WIDTH.value
            )
        }
        val visibleFromPrefs = remember(pinnedSymbols, slotLayout.visibleCapacity) {
            pinnedSymbols.take(slotLayout.visibleCapacity)
        }

        var workingSymbols by remember { mutableStateOf(visibleFromPrefs) }
        var draggingIndex by remember { mutableStateOf<Int?>(null) }
        var dragOffset by remember { mutableStateOf(Offset.Zero) }
        var lastDragEndMs by remember { mutableLongStateOf(0L) }
        var containerRootBounds by remember { mutableStateOf(Rect.Zero) }
        val tileRootBounds = remember { mutableStateMapOf<Int, Rect>() }

        val latestVisible by rememberUpdatedState(visibleFromPrefs)
        val latestOnReorder by rememberUpdatedState(onReorderPinnedSymbols)

        LaunchedEffect(visibleFromPrefs) {
            if (draggingIndex == null) {
                workingSymbols = visibleFromPrefs
                tileRootBounds.keys.filter { it >= visibleFromPrefs.size }.forEach {
                    tileRootBounds.remove(it)
                }
            }
        }

        val rows = remember(workingSymbols.size, slotLayout) {
            PinnedSymbolManager.partitionRows(workingSymbols.size, slotLayout)
        }

        val handleSymbolTap: (Int) -> Unit = { idx ->
            if (draggingIndex == null &&
                System.currentTimeMillis() - lastDragEndMs > DRAG_CLICK_DEBOUNCE_MS &&
                idx in workingSymbols.indices
            ) {
                onPunctuationClick(workingSymbols[idx])
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords -> containerRootBounds = coords.boundsInRoot() }
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { localOffset ->
                            val rootPoint = Offset(
                                containerRootBounds.left + localOffset.x,
                                containerRootBounds.top + localOffset.y
                            )
                            val hit = tileRootBounds.entries.firstOrNull { (idx, rect) ->
                                idx in workingSymbols.indices && rect.contains(rootPoint)
                            }
                            if (hit != null) {
                                draggingIndex = hit.key
                                dragOffset = Offset.Zero
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        },
                        onDrag = { change, dragAmount ->
                            val currentIdx = draggingIndex ?: return@detectDragGesturesAfterLongPress
                            change.consume()
                            dragOffset += dragAmount

                            val currentRect = tileRootBounds[currentIdx]
                                ?: return@detectDragGesturesAfterLongPress
                            val draggedCenter = currentRect.center + dragOffset

                            val target = tileRootBounds.entries.firstOrNull { (idx, rect) ->
                                idx != currentIdx &&
                                    idx in workingSymbols.indices &&
                                    rect.contains(draggedCenter)
                            }
                            if (target != null) {
                                val mutable = workingSymbols.toMutableList()
                                val moved = mutable.removeAt(currentIdx)
                                mutable.add(target.key, moved)
                                workingSymbols = mutable
                                draggingIndex = target.key
                                dragOffset -= (target.value.center - currentRect.center)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragEnd = {
                            val finalOrder = workingSymbols
                            draggingIndex = null
                            dragOffset = Offset.Zero
                            lastDragEndMs = System.currentTimeMillis()
                            if (finalOrder != latestVisible) {
                                latestOnReorder(finalOrder)
                            }
                        },
                        onDragCancel = {
                            draggingIndex = null
                            dragOffset = Offset.Zero
                            lastDragEndMs = System.currentTimeMillis()
                            workingSymbols = latestVisible
                        }
                    )
                }
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(DOCK_SPACING),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (rows.extraRow2Indices.isNotEmpty()) {
                    OverflowPinnedSymbolRow(
                        indices = rows.extraRow2Indices,
                        totalSlots = slotLayout.fullRowSlots,
                        workingSymbols = workingSymbols,
                        draggingIndex = draggingIndex,
                        dragOffset = dragOffset,
                        spacing = DOCK_SPACING,
                        onPositioned = { idx, rect -> tileRootBounds[idx] = rect },
                        onSymbolClick = handleSymbolTap
                    )
                }

                if (rows.extraRow1Indices.isNotEmpty()) {
                    OverflowPinnedSymbolRow(
                        indices = rows.extraRow1Indices,
                        totalSlots = slotLayout.fullRowSlots,
                        workingSymbols = workingSymbols,
                        draggingIndex = draggingIndex,
                        dragOffset = dragOffset,
                        spacing = DOCK_SPACING,
                        onPositioned = { idx, rect -> tileRootBounds[idx] = rect },
                        onSymbolClick = handleSymbolTap
                    )
                }

                // Base Row: [全形/半形] + pinned symbols + [符號]
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DOCK_SPACING),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        onClick = onToggleWidthMode,
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, eInk.hairline),
                        modifier = Modifier
                            .width(WIDTH_TOGGLE_WIDTH)
                            .height(48.dp)
                            .testTag("punctuation_width_toggle")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (fullWidthMode) {
                                    stringResource(R.string.punct_fullwidth)
                                } else {
                                    stringResource(R.string.punct_halfwidth)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = eInk.vermilion
                            )
                        }
                    }

                    rows.baseIndices.forEach { idx ->
                        DraggablePinnedSymbolKey(
                            symbol = workingSymbols[idx],
                            isDragging = draggingIndex == idx,
                            dragOffset = if (draggingIndex == idx) dragOffset else Offset.Zero,
                            onPositioned = { tileRootBounds[idx] = it },
                            onClick = { handleSymbolTap(idx) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat((slotLayout.baseRowSlots - rows.baseIndices.size).coerceAtLeast(0)) {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    Surface(
                        onClick = onExpandSymbolSheet,
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, eInk.hairline),
                        modifier = Modifier
                            .width(EXPAND_SHEET_WIDTH)
                            .height(48.dp)
                            .testTag("expand_symbol_sheet_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GridView,
                                contentDescription = stringResource(R.string.symbols_open_sheet),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.symbols_button_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverflowPinnedSymbolRow(
    indices: List<Int>,
    totalSlots: Int,
    workingSymbols: List<String>,
    draggingIndex: Int?,
    dragOffset: Offset,
    spacing: Dp,
    onPositioned: (Int, Rect) -> Unit,
    onSymbolClick: (Int) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        indices.forEach { idx ->
            DraggablePinnedSymbolKey(
                symbol = workingSymbols[idx],
                isDragging = draggingIndex == idx,
                dragOffset = if (draggingIndex == idx) dragOffset else Offset.Zero,
                onPositioned = { onPositioned(idx, it) },
                onClick = { onSymbolClick(idx) },
                modifier = Modifier.weight(1f)
            )
        }
        repeat((totalSlots - indices.size).coerceAtLeast(0)) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ControlKeysRow(
    onControlKeyClick: (ControlKey) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(DOCK_SPACING),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        ControlIconKey(
            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            contentDesc = stringResource(R.string.ctrl_left),
            testTag = "ctrl_left_button",
            onClick = { onControlKeyClick(ControlKey.ARROW_LEFT) },
            modifier = Modifier.weight(1f)
        )
        ControlIconKey(
            icon = Icons.Filled.KeyboardArrowUp,
            contentDesc = stringResource(R.string.ctrl_up),
            testTag = "ctrl_up_button",
            onClick = { onControlKeyClick(ControlKey.ARROW_UP) },
            modifier = Modifier.weight(1f)
        )
        ControlIconKey(
            icon = Icons.Filled.KeyboardArrowDown,
            contentDesc = stringResource(R.string.ctrl_down),
            testTag = "ctrl_down_button",
            onClick = { onControlKeyClick(ControlKey.ARROW_DOWN) },
            modifier = Modifier.weight(1f)
        )
        ControlIconKey(
            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDesc = stringResource(R.string.ctrl_right),
            testTag = "ctrl_right_button",
            onClick = { onControlKeyClick(ControlKey.ARROW_RIGHT) },
            modifier = Modifier.weight(1f)
        )
        ControlIconKey(
            icon = Icons.Filled.SpaceBar,
            contentDesc = stringResource(R.string.ctrl_space),
            testTag = "ctrl_space_button",
            onClick = { onControlKeyClick(ControlKey.SPACE) },
            modifier = Modifier.weight(1.3f)
        )
        ControlIconKey(
            icon = Icons.AutoMirrored.Filled.Backspace,
            contentDesc = stringResource(R.string.ctrl_backspace),
            testTag = "ctrl_backspace_button",
            onClick = { onControlKeyClick(ControlKey.BACKSPACE) },
            modifier = Modifier.weight(1.25f)
        )
        ControlIconKey(
            icon = Icons.AutoMirrored.Filled.KeyboardReturn,
            contentDesc = stringResource(R.string.ctrl_enter),
            testTag = "ctrl_enter_button",
            emphasized = true,
            onClick = { onControlKeyClick(ControlKey.ENTER) },
            modifier = Modifier.weight(1.3f)
        )
    }
}

@Composable
private fun DraggablePinnedSymbolKey(
    symbol: String,
    isDragging: Boolean,
    dragOffset: Offset,
    onPositioned: (Rect) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current
    Box(
        modifier = modifier
            .height(48.dp)
            .onGloballyPositioned { coords -> onPositioned(coords.boundsInRoot()) }
            .zIndex(if (isDragging) 2f else 0f)
    ) {
        Surface(
            onClick = onClick,
            shape = MaterialTheme.shapes.small,
            color = eInk.canvasPaper,
            shadowElevation = if (isDragging) 6.dp else 0.dp,
            border = BorderStroke(
                width = if (isDragging) 1.5.dp else 1.dp,
                color = if (isDragging) eInk.vermilion else eInk.hairline
            ),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = if (isDragging) dragOffset.x else 0f
                    translationY = if (isDragging) dragOffset.y else 0f
                    scaleX = if (isDragging) 1.08f else 1f
                    scaleY = if (isDragging) 1.08f else 1f
                }
                .testTag("punct_key_$symbol")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = symbol,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ControlIconKey(
    icon: ImageVector,
    contentDesc: String,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    val eInk = LocalEInkColors.current
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = if (emphasized) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = BorderStroke(
            1.dp,
            if (emphasized) MaterialTheme.colorScheme.primary else eInk.hairline
        ),
        modifier = modifier
            .height(48.dp)
            .testTag(testTag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDesc,
                tint = if (emphasized) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
