package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ink.InkLanguage
import com.example.ink.PinToggleResult
import com.example.ink.SymbolCatalog
import com.example.ui.theme.LocalEInkColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SymbolPickerSheet(
    language: InkLanguage,
    fullWidthMode: Boolean,
    pinnedSymbols: List<String>,
    lastSentFlashText: String?,
    onDismiss: () -> Unit,
    onSendSymbol: (String) -> Unit,
    onTogglePinSymbol: (String) -> PinToggleResult,
    onResetPinnedSymbols: () -> Unit
) {
    val eInk = LocalEInkColors.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val categories = remember(language, fullWidthMode) {
        SymbolCatalog.categoriesFor(language, fullWidthMode)
    }

    var selectedCategoryId by remember(language, fullWidthMode) {
        mutableStateOf(categories.first().id)
    }
    var pinFeedbackText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pinFeedbackText) {
        if (pinFeedbackText != null) {
            delay(1600L)
            pinFeedbackText = null
        }
    }

    val activeCategory = categories.firstOrNull { it.id == selectedCategoryId } ?: categories.first()
    val pinnedSet = remember(pinnedSymbols) { pinnedSymbols.toSet() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.testTag("symbol_picker_sheet")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            // Clean Header: Title + concise gesture hint + Reset Defaults action
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val widthLabel = stringResource(
                        if (fullWidthMode) R.string.punct_fullwidth else R.string.punct_halfwidth
                    )
                    Text(
                        text = stringResource(
                            R.string.symbols_sheet_title,
                            language.shortLabel,
                            widthLabel
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = when {
                            pinFeedbackText != null -> pinFeedbackText.orEmpty()
                            lastSentFlashText != null -> stringResource(
                                R.string.symbols_sent_flash,
                                lastSentFlashText
                            )
                            else -> stringResource(R.string.symbols_long_press_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pinFeedbackText != null) {
                            eInk.vermilion
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    onClick = {
                        onResetPinnedSymbols()
                        pinFeedbackText = context.getString(
                            R.string.symbols_reset_feedback,
                            language.shortLabel
                        )
                    },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, eInk.hairline),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("symbol_sheet_reset_pins_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.RestartAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.symbols_reset_defaults),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Category selector tabs
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(categories, key = { it.id }) { category ->
                    val selected = category.id == activeCategory.id
                    Surface(
                        onClick = { selectedCategoryId = category.id },
                        shape = MaterialTheme.shapes.small,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else eInk.hairline
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("symbol_cat_${category.id}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = category.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = eInk.hairline)

            // Categorized symbol grid: tap to send, long-press to pin/unpin
            val rows = remember(activeCategory) { activeCategory.symbols.chunked(5) }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 210.dp, max = 340.dp)
                    .testTag("symbol_grid_list")
            ) {
                items(rows) { rowSymbols ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowSymbols.forEach { sym ->
                            val isPinned = sym in pinnedSet
                            SymbolGridTile(
                                symbol = sym,
                                isPinned = isPinned,
                                onClick = { onSendSymbol(sym) },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    pinFeedbackText = when (onTogglePinSymbol(sym)) {
                                        PinToggleResult.PINNED -> context.getString(
                                            R.string.symbols_pinned_feedback,
                                            sym,
                                            pinnedSymbols.size + 1,
                                            SymbolCatalog.MAX_PINNED_SYMBOLS
                                        )
                                        PinToggleResult.UNPINNED -> context.getString(
                                            R.string.symbols_unpinned_feedback,
                                            sym
                                        )
                                        PinToggleResult.LIMIT_REACHED -> context.getString(
                                            R.string.symbols_limit_reached_feedback,
                                            SymbolCatalog.MAX_PINNED_SYMBOLS
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(5 - rowSymbols.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SymbolGridTile(
    symbol: String,
    isPinned: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current
    val shape = MaterialTheme.shapes.small

    Surface(
        shape = shape,
        color = if (isPinned) eInk.vermilionContainer.copy(alpha = 0.5f) else eInk.canvasPaper,
        border = BorderStroke(
            width = if (isPinned) 1.25.dp else 1.dp,
            color = if (isPinned) eInk.vermilion.copy(alpha = 0.7f) else eInk.hairline
        ),
        modifier = modifier
            .height(52.dp)
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(
                    if (isPinned) R.string.symbols_action_unpin else R.string.symbols_action_pin
                )
            )
            .testTag("symbol_tile_$symbol")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Text(
                text = symbol,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isPinned) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.Center)
            )

            if (isPinned) {
                Icon(
                    imageVector = Icons.Filled.PushPin,
                    contentDescription = stringResource(R.string.cd_symbol_pinned),
                    tint = eInk.vermilion,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(11.dp)
                )
            }
        }
    }
}
