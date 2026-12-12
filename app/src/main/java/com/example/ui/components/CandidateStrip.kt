package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ink.RecognitionResultState
import com.example.ui.theme.LocalEInkColors

@Composable
fun CandidateStrip(
    recognitionState: RecognitionResultState,
    isPendingCommit: Boolean,
    isExpanded: Boolean,
    onCandidateClick: (String) -> Unit,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current
    val candidates = (recognitionState as? RecognitionResultState.Candidates)?.items.orEmpty()
    val hasCandidates = candidates.isNotEmpty()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(96.dp)
            .testTag("candidate_strip"),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = if (isPendingCommit) 1.25.dp else 1.dp,
            color = if (isPendingCommit) eInk.vermilion.copy(alpha = 0.65f) else eInk.hairline
        )
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                when (recognitionState) {
                    is RecognitionResultState.Idle -> {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.candidates_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is RecognitionResultState.Recognizing -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = stringResource(R.string.candidates_recognizing),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is RecognitionResultState.Error -> {
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp)
                        ) {
                            Text(
                                text = recognitionState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = eInk.vermilion,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    is RecognitionResultState.Candidates -> {
                        if (candidates.isEmpty()) {
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.candidates_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            TwoRowCandidateFlow(
                                candidates = candidates,
                                isPendingCommit = isPendingCommit,
                                onCandidateClick = onCandidateClick,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 6.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            VerticalDivider(color = eInk.hairline)

            // Right expand/collapse all candidates button (48.dp touch width x full strip height)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(48.dp)
                    .fillMaxHeight()
                    .clickable(
                        enabled = hasCandidates,
                        role = Role.Button,
                        onClick = onToggleExpand
                    )
                    .testTag("expand_candidates_button")
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = if (isExpanded) {
                            Icons.Filled.KeyboardArrowUp
                        } else {
                            Icons.Filled.KeyboardArrowDown
                        },
                        contentDescription = if (isExpanded) {
                            stringResource(R.string.cd_collapse_candidates)
                        } else {
                            stringResource(R.string.cd_expand_candidates)
                        },
                        tint = if (hasCandidates) {
                            if (isExpanded) eInk.vermilion else MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        },
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = when {
                            isExpanded -> stringResource(R.string.candidates_collapse)
                            hasCandidates -> stringResource(R.string.candidates_all)
                            else -> stringResource(R.string.candidates_expand)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = if (hasCandidates) {
                            if (isExpanded) eInk.vermilion else MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TwoRowCandidateFlow(
    candidates: List<String>,
    isPendingCommit: Boolean,
    onCandidateClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Layout(
        content = {
            candidates.forEachIndexed { index, candidate ->
                CandidateChip(
                    candidate = candidate,
                    isTop = index == 0,
                    isPendingCommit = isPendingCommit,
                    compact = true,
                    onClick = { onCandidateClick(candidate) },
                    modifier = Modifier.testTag("candidate_item_$index")
                )
            }
        },
        modifier = modifier.clipToBounds()
    ) { measurables, constraints ->
        val hGap = 6.dp.roundToPx()
        val vGap = 6.dp.roundToPx()
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val placed = mutableListOf<Triple<Placeable, Int, Int>>()

        var row = 0
        var cursorX = 0
        var cursorY = 0
        var rowHeight = 0

        for (measurable in measurables) {
            val placeable = measurable.measure(childConstraints)
            if (cursorX > 0 && cursorX + placeable.width > constraints.maxWidth) {
                row++
                if (row >= 2) break
                cursorX = 0
                cursorY += rowHeight + vGap
                rowHeight = 0
            }
            if (cursorY + placeable.height > constraints.maxHeight) {
                break
            }
            if (cursorX + placeable.width <= constraints.maxWidth || cursorX == 0) {
                placed.add(Triple(placeable, cursorX, cursorY))
                cursorX += placeable.width + hGap
                if (placeable.height > rowHeight) rowHeight = placeable.height
            }
        }

        layout(constraints.maxWidth, constraints.maxHeight) {
            placed.forEach { (placeable, x, y) ->
                placeable.placeRelative(x, y)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpandedCandidatesPanel(
    candidates: List<String>,
    isPendingCommit: Boolean,
    onCandidateClick: (String) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current

    BackHandler(enabled = true) {
        onCollapse()
    }

    Surface(
        modifier = modifier.testTag("expanded_candidates_panel"),
        shape = MaterialTheme.shapes.medium,
        color = eInk.canvasPaper,
        border = BorderStroke(1.25.dp, eInk.hairline)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.candidates_expanded_header, candidates.size),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = onCollapse,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("collapse_candidates_button")
                ) {
                    Text(
                        text = stringResource(R.string.candidates_collapse),
                        style = MaterialTheme.typography.labelLarge,
                        color = eInk.vermilion
                    )
                }
            }

            HorizontalDivider(color = eInk.hairline)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    candidates.forEachIndexed { index, candidate ->
                        CandidateChip(
                            candidate = candidate,
                            isTop = index == 0,
                            isPendingCommit = isPendingCommit,
                            compact = false,
                            onClick = { onCandidateClick(candidate) },
                            modifier = Modifier.testTag("expanded_candidate_item_$index")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CandidateChip(
    candidate: String,
    isTop: Boolean,
    isPendingCommit: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkColors.current
    val highlightVermilion = isTop && isPendingCommit

    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = when {
            highlightVermilion -> eInk.vermilion
            isTop -> MaterialTheme.colorScheme.primary
            else -> eInk.canvasPaper
        },
        border = BorderStroke(
            1.dp,
            when {
                highlightVermilion -> eInk.vermilion
                isTop -> MaterialTheme.colorScheme.primary
                else -> eInk.hairline
            }
        ),
        modifier = modifier.defaultMinSize(
            minWidth = if (compact) 46.dp else 56.dp,
            minHeight = if (compact) 40.dp else 48.dp
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(
                horizontal = if (compact) 12.dp else 16.dp,
                vertical = if (compact) 5.dp else 8.dp
            )
        ) {
            Text(
                text = candidate,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isTop) FontWeight.Bold else FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = when {
                    highlightVermilion -> MaterialTheme.colorScheme.onSecondary
                    isTop -> MaterialTheme.colorScheme.onPrimary
                    else -> MaterialTheme.colorScheme.onSurface
                }
            )
            if (highlightVermilion) {
                Text(
                    text = stringResource(R.string.candidates_pending_tag),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.85f)
                )
            }
        }
    }
}
