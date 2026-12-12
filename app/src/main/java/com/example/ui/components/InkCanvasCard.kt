package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ink.InkPoint
import com.example.ink.InkStroke
import com.example.ink.SentOverlayEntry
import com.example.ui.theme.CleanSansFamily
import com.example.ui.theme.LocalEInkColors
import kotlinx.coroutines.delay

private const val SENT_OVERLAY_DURATION_MS = 30_000L
private val INNER_FRAME_PADDING_DP = 18.dp
private val INNER_OVERLAY_PADDING_DP = 28.dp

@Composable
fun InkCanvasCard(
    strokes: List<InkStroke>,
    activeStrokePoints: List<InkPoint>,
    strokeWidthDp: Float,
    autoSendEnabled: Boolean,
    autoSendProgress: Float,
    modelReady: Boolean,
    pendingTopCandidate: String?,
    showSentOverlay: Boolean,
    sentOverlayEntries: List<SentOverlayEntry>,
    onPruneExpiredSentEntries: (Long) -> Unit,
    onCanvasSizeChanged: (Float, Float) -> Unit,
    onStrokeStart: (Float, Float, Long) -> Unit,
    onStrokeMove: (Float, Float, Long) -> Unit,
    onStrokeEnd: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onManualRecognize: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInkColors = LocalEInkColors.current
    val hasInk = strokes.isNotEmpty() || activeStrokePoints.isNotEmpty()
    val latestOnStrokeStart by rememberUpdatedState(onStrokeStart)
    val latestOnStrokeMove by rememberUpdatedState(onStrokeMove)
    val latestOnStrokeEnd by rememberUpdatedState(onStrokeEnd)

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(showSentOverlay, sentOverlayEntries) {
        if (!showSentOverlay || sentOverlayEntries.isEmpty()) return@LaunchedEffect
        while (true) {
            val current = System.currentTimeMillis()
            nowMs = current
            val cutoff = current - SENT_OVERLAY_DURATION_MS
            if (sentOverlayEntries.any { it.timestampMs <= cutoff }) {
                onPruneExpiredSentEntries(cutoff)
            }
            delay(250L)
        }
    }

    val visibleSentEntries = if (showSentOverlay && sentOverlayEntries.isNotEmpty()) {
        sentOverlayEntries.mapNotNull { entry ->
            val elapsed = (nowMs - entry.timestampMs).coerceAtLeast(0L)
            if (elapsed >= SENT_OVERLAY_DURATION_MS) {
                null
            } else {
                val remaining = 1f - (elapsed.toFloat() / SENT_OVERLAY_DURATION_MS.toFloat())
                val alpha = (0.76f * remaining).coerceIn(0f, 0.76f)
                if (alpha > 0.01f) entry to alpha else null
            }
        }
    } else {
        emptyList()
    }

    Surface(
        modifier = modifier.testTag("handwriting_canvas_card"),
        shape = MaterialTheme.shapes.medium,
        color = eInkColors.canvasPaper,
        border = BorderStroke(1.25.dp, eInkColors.hairline)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Interactive handwriting canvas
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("handwriting_canvas")
                    .onSizeChanged { size ->
                        onCanvasSizeChanged(size.width.toFloat(), size.height.toFloat())
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            latestOnStrokeStart(
                                down.position.x,
                                down.position.y,
                                System.currentTimeMillis()
                            )

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    change?.consume()
                                    latestOnStrokeEnd()
                                    break
                                }
                                change.consume()
                                latestOnStrokeMove(
                                    change.position.x,
                                    change.position.y,
                                    System.currentTimeMillis()
                                )
                            }
                        }
                    }
            ) {
                drawInnerPaperFrame(frameColor = eInkColors.hairline)

                val strokePx = strokeWidthDp.dp.toPx()
                strokes.forEach { stroke ->
                    drawSmoothStroke(
                        points = stroke.points,
                        color = eInkColors.inkStroke,
                        strokeWidthPx = strokePx
                    )
                }
                if (activeStrokePoints.isNotEmpty()) {
                    drawSmoothStroke(
                        points = activeStrokePoints,
                        color = eInkColors.inkStroke,
                        strokeWidthPx = strokePx
                    )
                }
            }

            // Ghost watermark hint when empty
            AnimatedVisibility(
                visible = !hasInk,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Draw,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = when {
                            !modelReady -> stringResource(R.string.canvas_hint_select_language)
                            pendingTopCandidate != null -> stringResource(
                                R.string.canvas_hint_pending_commit,
                                pendingTopCandidate
                            )
                            else -> stringResource(R.string.canvas_hint)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                }
            }

            // Non-interactive top-left sent history inside the inner frame (newest at top-left,
            // older sends pushed downward, up to 10 sends, each fading over 30s, never touching frame lines)
            if (visibleSentEntries.isNotEmpty()) {
                Layout(
                    content = {
                        visibleSentEntries.forEachIndexed { index, (entry, alpha) ->
                            Text(
                                text = entry.text,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = CleanSansFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 19.sp,
                                    lineHeight = 24.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .padding(end = if (index < 2) 144.dp else 0.dp)
                                    .testTag("canvas_sent_overlay_item_$index")
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(INNER_OVERLAY_PADDING_DP)
                        .clipToBounds()
                        .testTag("canvas_sent_overlay_list")
                ) { measurables, constraints ->
                    val spacingPx = 2.dp.roundToPx()
                    val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
                    val placed = mutableListOf<Pair<Placeable, Int>>()
                    var currentY = 0
                    for (measurable in measurables) {
                        val placeable = measurable.measure(childConstraints)
                        if (currentY + placeable.height > constraints.maxHeight) {
                            break
                        }
                        placed.add(placeable to currentY)
                        currentY += placeable.height + spacingPx
                    }
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placed.forEach { (placeable, y) ->
                            placeable.placeRelative(0, y)
                        }
                    }
                }
            }

            // Top-right floating ink actions neatly aligned inside the inner frame
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = INNER_FRAME_PADDING_DP, end = INNER_FRAME_PADDING_DP)
            ) {
                IconButton(
                    onClick = onManualRecognize,
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.testTag("recognize_now_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = stringResource(R.string.action_recognize),
                        tint = if (strokes.isNotEmpty()) {
                            eInkColors.vermilion
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        }
                    )
                }
                IconButton(
                    onClick = onUndo,
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.testTag("undo_stroke_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = stringResource(R.string.action_undo),
                        tint = if (strokes.isNotEmpty()) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        }
                    )
                }
                val canClear = hasInk || pendingTopCandidate != null
                IconButton(
                    onClick = onClear,
                    enabled = canClear,
                    modifier = Modifier.testTag("clear_canvas_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.action_clear),
                        tint = if (canClear) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        }
                    )
                }
            }

            // Subtle non-interactive continuous handwriting status at bottom-right inside inner frame
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = INNER_OVERLAY_PADDING_DP, end = INNER_OVERLAY_PADDING_DP)
                    .testTag("canvas_auto_send_status")
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            if (autoSendEnabled) {
                                eInkColors.moss.copy(alpha = 0.78f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                            }
                        )
                )
                Text(
                    text = if (autoSendEnabled) {
                        stringResource(R.string.canvas_auto_send_on)
                    } else {
                        stringResource(R.string.canvas_auto_send_off)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = if (autoSendEnabled) 0.72f else 0.45f
                    )
                )
            }

            // Bottom vermilion progress indicator during auto-send countdown
            if (autoSendProgress > 0f) {
                LinearProgressIndicator(
                    progress = { autoSendProgress.coerceIn(0f, 1f) },
                    color = eInkColors.vermilion,
                    trackColor = eInkColors.hairline.copy(alpha = 0.4f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.5.dp)
                        .testTag("auto_send_progress")
                )
            }
        }
    }
}

private fun DrawScope.drawInnerPaperFrame(frameColor: Color) {
    val pad = INNER_FRAME_PADDING_DP.toPx()
    val width = size.width - pad * 2f
    val height = size.height - pad * 2f
    if (width <= 0f || height <= 0f) return

    drawRect(
        color = frameColor.copy(alpha = 0.55f),
        topLeft = Offset(pad, pad),
        size = Size(width, height),
        style = Stroke(width = 1.dp.toPx())
    )
}

private fun DrawScope.drawSmoothStroke(
    points: List<InkPoint>,
    color: Color,
    strokeWidthPx: Float
) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        drawCircle(
            color = color,
            radius = strokeWidthPx * 0.55f,
            center = Offset(points[0].x, points[0].y)
        )
        return
    }

    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val midX = (prev.x + curr.x) / 2f
            val midY = (prev.y + curr.y) / 2f
            quadraticTo(prev.x, prev.y, midX, midY)
        }
        val last = points.last()
        lineTo(last.x, last.y)
    }

    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = strokeWidthPx,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}
