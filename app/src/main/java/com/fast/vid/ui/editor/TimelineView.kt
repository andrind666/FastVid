package com.fast.vid.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMono
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.model.EditorTool
import com.fast.vid.model.TimeFormatter
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * CapCut-inspired horizontal timeline driven by real segment milliseconds, actual video thumbnails,
 * a centered playhead needle, dynamic ruler scale, zoom support, and draggable trim handles.
 */
@Composable
fun TimelineView(
    segments: List<VideoSegment>,
    selectedSegmentIndex: Int,
    activeTool: EditorTool,
    playheadMs: Long,
    isPlaying: Boolean,
    zoom: Float,
    thumbnails: Map<Long, Bitmap>,
    onSelectSegment: (Int) -> Unit,
    onBeginScrub: () -> Unit,
    onScrubToMs: (Long) -> Unit,
    onEndScrub: (Long) -> Unit,
    onTrimStartDrag: (segmentIndex: Int, deltaMs: Long) -> Unit,
    onTrimEndDrag: (segmentIndex: Int, deltaMs: Long) -> Unit,
    onTrimDragFinished: () -> Unit,
    onRequestThumbnails: (List<Long>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val scrollState: ScrollState = rememberScrollState()

    val totalDurationMs = remember(segments) { TimelineEngine.totalTimelineDurationMs(segments) }
    val segmentRanges = remember(segments) { TimelineEngine.buildSegmentRanges(segments) }

    val pxPerSecond = with(density) { TimelineEngine.dpPerSecond(zoom).dp.toPx() }
    val contentWidthPx = remember(totalDurationMs, pxPerSecond) {
        TimelineEngine.msToPx(totalDurationMs, pxPerSecond).coerceAtLeast(1f)
    }
    val contentWidthDp = with(density) { contentWidthPx.toDp() }

    // Track whether the user is actively dragging the scroll container vs programmatic updates.
    var isUserScrolling by remember { mutableStateOf(false) }
    var isTrimDragging by remember { mutableStateOf(false) }
    val latestPxPerSecond by rememberUpdatedState(pxPerSecond)
    val latestTotalDurationMs by rememberUpdatedState(totalDurationMs)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestIsTrimDragging by rememberUpdatedState(isTrimDragging)

    // Detect user-initiated timeline scroll to scrub playback position.
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling && !latestIsPlaying && !latestIsTrimDragging) {
                    isUserScrolling = true
                    onBeginScrub()
                } else if (!scrolling && isUserScrolling) {
                    isUserScrolling = false
                    val ms = TimelineEngine.clampPlayhead(
                        TimelineEngine.pxToMs(scrollState.value.toFloat(), latestPxPerSecond),
                        latestTotalDurationMs,
                    )
                    onEndScrub(ms)
                }
            }
    }

    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.value }
            .distinctUntilChanged()
            .collect { scrollX ->
                if (isUserScrolling && !latestIsTrimDragging) {
                    val ms = TimelineEngine.clampPlayhead(
                        TimelineEngine.pxToMs(scrollX.toFloat(), latestPxPerSecond),
                        latestTotalDurationMs,
                    )
                    onScrubToMs(ms)
                }
            }
    }

    // Sync timeline scroll position from real ExoPlayer playhead position when not manually dragging.
    LaunchedEffect(playheadMs, pxPerSecond, isUserScrolling, isTrimDragging) {
        if (!isUserScrolling && !isTrimDragging) {
            val targetPx = TimelineEngine.msToPx(playheadMs, pxPerSecond).roundToInt()
                .coerceIn(0, scrollState.maxValue.coerceAtLeast(0))
            if (kotlin.math.abs(scrollState.value - targetPx) >= 1) {
                scrollState.scrollTo(targetPx)
            }
        }
    }

    // Compute needed thumbnail source timestamps for visible segments and request async extraction.
    val thumbWidthDp = 56.dp
    val thumbWidthPx = with(density) { thumbWidthDp.toPx() }
    LaunchedEffect(segmentRanges, pxPerSecond) {
        val neededTimestamps = LinkedHashSet<Long>()
        for (range in segmentRanges) {
            val segWidthPx = TimelineEngine.msToPx(range.durationMs, pxPerSecond).coerceAtLeast(thumbWidthPx)
            val count = ceil(segWidthPx / thumbWidthPx).toInt().coerceIn(1, 24)
            for (i in 0 until count) {
                val ratio = if (count == 1) 0f else i.toFloat() / count.toFloat()
                val sourceTs = range.segment.startMs + (range.durationMs * ratio).toLong()
                neededTimestamps.add(sourceTs.coerceIn(range.segment.startMs, range.segment.endMs))
            }
        }
        onRequestThumbnails(neededTimestamps.toList())
    }

    val rulerTextColor = MaterialTheme.colorScheme.onSurfaceVariant
    val rulerTickColor = MaterialTheme.colorScheme.outline
    val playheadColor = Color.White
    val selectedBorderColor = MaterialTheme.colorScheme.primary
    val handleBgColor = MaterialTheme.colorScheme.primary
    val handleGripColor = MaterialTheme.colorScheme.onPrimary
    val timelineBg = MaterialTheme.colorScheme.surface
    val trackBg = MaterialTheme.colorScheme.surfaceContainer

    val showTrimHandles = activeTool == EditorTool.TRIM

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(timelineBg)
            .clipToBounds()
            .testTag("timeline_view"),
    ) {
        val viewportHalfWidth = maxWidth / 2

        Column(modifier = Modifier.fillMaxWidth()) {
            // Scrollable ruler + clip track padded on both sides by half viewport width so
            // 00:00 and end align squarely under the centered playhead line.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(scrollState),
                    verticalAlignment = Alignment.Top,
                ) {
                    Spacer(modifier = Modifier.width(viewportHalfWidth))

                    Column(
                        modifier = Modifier
                            .width(contentWidthDp)
                            .fillMaxHeight(),
                    ) {
                        // Time scale ruler
                        val tickStyle = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMono,
                            fontSize = 9.sp,
                            color = rulerTextColor,
                        )
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp),
                        ) {
                            val majorIntervalMs = TimelineEngine.calculateMajorTickIntervalMs(pxPerSecond)
                            val minorIntervalMs = (majorIntervalMs / 2L).coerceAtLeast(250L)

                            var t = 0L
                            while (t <= totalDurationMs) {
                                val x = TimelineEngine.msToPx(t, pxPerSecond)
                                val isMajor = t % majorIntervalMs == 0L
                                val tickTop = if (isMajor) size.height - 9.dp.toPx() else size.height - 5.dp.toPx()
                                drawLine(
                                    color = if (isMajor) rulerTextColor.copy(alpha = 0.7f) else rulerTickColor,
                                    start = Offset(x, tickTop),
                                    end = Offset(x, size.height),
                                    strokeWidth = if (isMajor) 1.5f else 1f,
                                )
                                if (isMajor) {
                                    val label = TimeFormatter.formatMmSs(t)
                                    val measured = textMeasurer.measure(label, style = tickStyle)
                                    drawText(
                                        textLayoutResult = measured,
                                        topLeft = Offset(
                                            x = (x + 2.dp.toPx()).coerceAtMost(
                                                (size.width - measured.size.width).coerceAtLeast(0f)
                                            ),
                                            y = 2.dp.toPx(),
                                        ),
                                    )
                                }
                                t += minorIntervalMs
                            }
                            // Final baseline tick at exact clip end
                            val endX = TimelineEngine.msToPx(totalDurationMs, pxPerSecond)
                            drawLine(
                                color = rulerTextColor.copy(alpha = 0.7f),
                                start = Offset(endX, size.height - 9.dp.toPx()),
                                end = Offset(endX, size.height),
                                strokeWidth = 1.5f,
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // Clip segments strip
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(60.dp)
                                .background(trackBg, RoundedCornerShape(8.dp)),
                        ) {
                            segmentRanges.forEach { range ->
                                val startPx = TimelineEngine.msToPx(range.timelineStartMs, pxPerSecond)
                                val segWidthPx = TimelineEngine.msToPx(range.durationMs, pxPerSecond)
                                    .coerceAtLeast(with(density) { 12.dp.toPx() })
                                val segWidthDp = with(density) { segWidthPx.toDp() }
                                val isSelected = range.index == selectedSegmentIndex

                                val thumbCount = ceil(segWidthPx / thumbWidthPx).toInt().coerceIn(1, 24)

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(startPx.roundToInt(), 0) }
                                        .width(segWidthDp)
                                        .fillMaxHeight()
                                        .padding(horizontal = if (segmentRanges.size > 1) 1.dp else 0.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        .border(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) selectedBorderColor else MaterialTheme.colorScheme.outline,
                                            shape = RoundedCornerShape(8.dp),
                                        )
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { onSelectSegment(range.index) },
                                        )
                                        .testTag("timeline_segment_${range.index}"),
                                ) {
                                    // Actual video thumbnail strip
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        for (i in 0 until thumbCount) {
                                            val ratio = if (thumbCount == 1) 0f else i.toFloat() / thumbCount.toFloat()
                                            val sampleTs = (range.segment.startMs + (range.durationMs * ratio).toLong())
                                                .coerceIn(range.segment.startMs, range.segment.endMs)
                                            val bmp = findClosestThumbnail(thumbnails, sampleTs)
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                            ) {
                                                if (bmp != null && !bmp.isRecycled) {
                                                    Image(
                                                        bitmap = bmp.asImageBitmap(),
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Subtle clip badge overlay
                                    if (segWidthDp >= 44.dp) {
                                        Text(
                                            text = TimeFormatter.formatPrecise(range.durationMs),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White,
                                            ),
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(start = 6.dp, bottom = 3.dp)
                                                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                                                .padding(horizontal = 4.dp, vertical = 1.dp),
                                        )
                                    }

                                    // Trim handles shown on the selected segment in Trim mode
                                    if (showTrimHandles && isSelected) {
                                        // Left trim handle
                                        TrimHandle(
                                            isLeft = true,
                                            handleColor = handleBgColor,
                                            gripColor = handleGripColor,
                                            onDragStart = {
                                                isTrimDragging = true
                                                onBeginScrub()
                                            },
                                            onDragPx = { dxPx ->
                                                val deltaMs = ((dxPx / latestPxPerSecond) * 1000f).roundToInt().toLong()
                                                if (deltaMs != 0L) {
                                                    onTrimStartDrag(range.index, deltaMs)
                                                }
                                            },
                                            onDragEnd = {
                                                isTrimDragging = false
                                                onTrimDragFinished()
                                            },
                                            modifier = Modifier
                                                .align(Alignment.CenterStart)
                                                .testTag("trim_handle_left"),
                                        )

                                        // Right trim handle
                                        TrimHandle(
                                            isLeft = false,
                                            handleColor = handleBgColor,
                                            gripColor = handleGripColor,
                                            onDragStart = {
                                                isTrimDragging = true
                                                onBeginScrub()
                                            },
                                            onDragPx = { dxPx ->
                                                val deltaMs = ((dxPx / latestPxPerSecond) * 1000f).roundToInt().toLong()
                                                if (deltaMs != 0L) {
                                                    onTrimEndDrag(range.index, deltaMs)
                                                }
                                            },
                                            onDragEnd = {
                                                isTrimDragging = false
                                                onTrimDragFinished()
                                            },
                                            modifier = Modifier
                                                .align(Alignment.CenterEnd)
                                                .testTag("trim_handle_right"),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(viewportHalfWidth))
                }

                // Fixed centered playhead needle + top cap
                Canvas(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .width(16.dp)
                        .fillMaxHeight(),
                ) {
                    val centerX = size.width / 2f
                    // Top triangle cap
                    val cap = Path().apply {
                        moveTo(centerX - 5.dp.toPx(), 18.dp.toPx())
                        lineTo(centerX + 5.dp.toPx(), 18.dp.toPx())
                        lineTo(centerX, 25.dp.toPx())
                        close()
                    }
                    drawPath(cap, color = playheadColor)
                    // Playhead line
                    drawLine(
                        color = playheadColor,
                        start = Offset(centerX, 24.dp.toPx()),
                        end = Offset(centerX, size.height - 4.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
            }
        }
    }
}

@Composable
private fun TrimHandle(
    isLeft: Boolean,
    handleColor: Color,
    gripColor: Color,
    onDragStart: () -> Unit,
    onDragPx: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragPx by rememberUpdatedState(onDragPx)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)

    val shape = if (isLeft) {
        RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)
    } else {
        RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp)
    }

    Box(
        modifier = modifier
            .width(18.dp)
            .fillMaxHeight()
            .background(handleColor, shape)
            .pointerInput(isLeft) {
                detectHorizontalDragGestures(
                    onDragStart = { latestOnDragStart() },
                    onDragEnd = { latestOnDragEnd() },
                    onDragCancel = { latestOnDragEnd() },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        latestOnDragPx(dragAmount)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(22.dp)
                .background(gripColor, RoundedCornerShape(2.dp)),
        )
    }
}

private fun findClosestThumbnail(thumbnails: Map<Long, Bitmap>, targetMs: Long): Bitmap? {
    thumbnails[targetMs]?.let { return it }
    if (thumbnails.isEmpty()) return null
    var bestKey: Long? = null
    var bestDiff = Long.MAX_VALUE
    for (key in thumbnails.keys) {
        val diff = kotlin.math.abs(key - targetMs)
        if (diff < bestDiff) {
            bestDiff = diff
            bestKey = key
        }
    }
    return bestKey?.let { thumbnails[it] }
}
