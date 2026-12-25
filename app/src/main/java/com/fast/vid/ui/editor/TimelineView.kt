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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMono
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.media.VideoMetadataManager
import com.fast.vid.model.EditorTool
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TimeFormatter
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * CapCut-inspired horizontal multi-clip timeline driven by real segment milliseconds,
 * per-clip video thumbnails, synchronized project-wide text/subtitle/lyric bars,
 * centered playhead needle, dynamic ruler scale, zoom support, draggable trim handles,
 * and an inline '+' Add Clip button at the end of the video track.
 */
@Composable
fun TimelineView(
    fallbackSourceUri: String,
    segments: List<VideoSegment>,
    selectedSegmentIndex: Int,
    textOverlays: List<TextOverlayItem>,
    selectedTextId: String?,
    activeTool: EditorTool,
    playheadMs: Long,
    isPlaying: Boolean,
    zoom: Float,
    thumbnails: Map<String, Bitmap>,
    onSelectSegment: (Int) -> Unit,
    onSelectTextOverlay: (String) -> Unit,
    onTextShiftDrag: (id: String, deltaMs: Long) -> Unit,
    onTextResizeStartDrag: (id: String, deltaMs: Long) -> Unit,
    onTextResizeEndDrag: (id: String, deltaMs: Long) -> Unit,
    onTextTimingDragFinished: () -> Unit,
    onBeginScrub: () -> Unit,
    onScrubToMs: (Long) -> Unit,
    onEndScrub: (Long) -> Unit,
    onTrimStartDrag: (segmentIndex: Int, deltaMs: Long) -> Unit,
    onTrimEndDrag: (segmentIndex: Int, deltaMs: Long) -> Unit,
    onTrimDragFinished: () -> Unit,
    onRequestClipThumbnails: (uriString: String, timestampsMs: List<Long>) -> Unit,
    onAddClipClick: () -> Unit,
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

    var isUserScrolling by remember { mutableStateOf(false) }
    var isHandleDragging by remember { mutableStateOf(false) }
    val latestPxPerSecond by rememberUpdatedState(pxPerSecond)
    val latestTotalDurationMs by rememberUpdatedState(totalDurationMs)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestIsHandleDragging by rememberUpdatedState(isHandleDragging)

    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling && !latestIsPlaying && !latestIsHandleDragging) {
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
                if (isUserScrolling && !latestIsHandleDragging) {
                    val ms = TimelineEngine.clampPlayhead(
                        TimelineEngine.pxToMs(scrollX.toFloat(), latestPxPerSecond),
                        latestTotalDurationMs,
                    )
                    onScrubToMs(ms)
                }
            }
    }

    LaunchedEffect(playheadMs, pxPerSecond, isUserScrolling, isHandleDragging) {
        if (!isUserScrolling && !isHandleDragging) {
            val targetPx = TimelineEngine.msToPx(playheadMs, pxPerSecond).roundToInt()
                .coerceIn(0, scrollState.maxValue.coerceAtLeast(0))
            if (kotlin.math.abs(scrollState.value - targetPx) >= 1) {
                scrollState.scrollTo(targetPx)
            }
        }
    }

    val thumbWidthDp = 56.dp
    val thumbWidthPx = with(density) { thumbWidthDp.toPx() }
    LaunchedEffect(segmentRanges, pxPerSecond, fallbackSourceUri) {
        val grouped = LinkedHashMap<String, LinkedHashSet<Long>>()
        for (range in segmentRanges) {
            val clipUri = range.segment.resolvedSourceUri(fallbackSourceUri)
            if (clipUri.isBlank()) continue
            val segWidthPx = TimelineEngine.msToPx(range.durationMs, pxPerSecond).coerceAtLeast(thumbWidthPx)
            val count = ceil(segWidthPx / thumbWidthPx).toInt().coerceIn(1, 20)
            val set = grouped.getOrPut(clipUri) { LinkedHashSet() }
            for (i in 0 until count) {
                val ratio = if (count == 1) 0f else i.toFloat() / count.toFloat()
                val sourceTs = range.segment.startMs + (range.durationMs * ratio).toLong()
                set.add(sourceTs.coerceIn(range.segment.startMs, range.segment.endMs))
            }
        }
        grouped.forEach { (uri, timestamps) ->
            onRequestClipThumbnails(uri, timestamps.toList())
        }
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
    val hasTextTrack = textOverlays.isNotEmpty()
    val timelineHeight = if (hasTextTrack) 136.dp else 98.dp

    // Assign compact stacked lanes if two text overlays overlap in time so none get hidden!
    val textWithLanes = remember(textOverlays) {
        val sorted = textOverlays.sortedWith(compareBy({ it.startMs }, { it.layerOrder }))
        val laneEndTimes = mutableListOf<Long>()
        sorted.map { item ->
            var lane = laneEndTimes.indexOfFirst { it <= item.startMs }
            if (lane < 0) {
                lane = laneEndTimes.size
                laneEndTimes.add(item.endMs)
            } else {
                laneEndTimes[lane] = item.endMs
            }
            item to lane.coerceAtMost(1) // compact 2-lane visual stack on timeline
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(timelineBg)
            .clipToBounds()
            .testTag("timeline_view"),
    ) {
        val viewportHalfWidth = maxWidth / 2

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(timelineHeight),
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
                            .height(24.dp),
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
                        val endX = TimelineEngine.msToPx(totalDurationMs, pxPerSecond)
                        drawLine(
                            color = rulerTextColor.copy(alpha = 0.7f),
                            start = Offset(endX, size.height - 9.dp.toPx()),
                            end = Offset(endX, size.height),
                            strokeWidth = 1.5f,
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Video clip segments strip
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .background(trackBg, RoundedCornerShape(8.dp)),
                    ) {
                        segmentRanges.forEach { range ->
                            val startPx = TimelineEngine.msToPx(range.timelineStartMs, pxPerSecond)
                            val segWidthPx = TimelineEngine.msToPx(range.durationMs, pxPerSecond)
                                .coerceAtLeast(with(density) { 12.dp.toPx() })
                            val segWidthDp = with(density) { segWidthPx.toDp() }
                            val isSelected = range.index == selectedSegmentIndex && selectedTextId == null
                            val thumbCount = ceil(segWidthPx / thumbWidthPx).toInt().coerceIn(1, 24)

                            val clipUri = range.segment.resolvedSourceUri(fallbackSourceUri)
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(startPx.roundToInt(), 0) }
                                    .width(segWidthDp)
                                    .fillMaxHeight()
                                    .padding(horizontal = if (segmentRanges.size > 1) 1.5.dp else 0.dp)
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
                                Row(modifier = Modifier.fillMaxSize()) {
                                    for (i in 0 until thumbCount) {
                                        val ratio = if (thumbCount == 1) 0f else i.toFloat() / thumbCount.toFloat()
                                        val sampleTs = (range.segment.startMs + (range.durationMs * ratio).toLong())
                                            .coerceIn(range.segment.startMs, range.segment.endMs)
                                        val bmp = findClosestClipThumbnail(thumbnails, clipUri, sampleTs)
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

                                if (segmentRanges.size > 1 && segWidthDp >= 32.dp) {
                                    Text(
                                        text = "#${range.index + 1}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                        ),
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(start = 5.dp, top = 3.dp)
                                            .background(
                                                color = if (isSelected) selectedBorderColor.copy(alpha = 0.85f)
                                                else Color.Black.copy(alpha = 0.65f),
                                                shape = RoundedCornerShape(4.dp),
                                            )
                                            .padding(horizontal = 4.dp, vertical = 1.dp),
                                    )
                                }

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

                                if (showTrimHandles && range.index == selectedSegmentIndex) {
                                    TrimHandle(
                                        isLeft = true,
                                        handleColor = handleBgColor,
                                        gripColor = handleGripColor,
                                        onDragStart = {
                                            isHandleDragging = true
                                            onBeginScrub()
                                        },
                                        onDragPx = { dxPx ->
                                            val deltaMs = ((dxPx / latestPxPerSecond) * 1000f).roundToInt().toLong()
                                            if (deltaMs != 0L) onTrimStartDrag(range.index, deltaMs)
                                        },
                                        onDragEnd = {
                                            isHandleDragging = false
                                            onTrimDragFinished()
                                        },
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .testTag("trim_handle_left"),
                                    )
                                    TrimHandle(
                                        isLeft = false,
                                        handleColor = handleBgColor,
                                        gripColor = handleGripColor,
                                        onDragStart = {
                                            isHandleDragging = true
                                            onBeginScrub()
                                        },
                                        onDragPx = { dxPx ->
                                            val deltaMs = ((dxPx / latestPxPerSecond) * 1000f).roundToInt().toLong()
                                            if (deltaMs != 0L) onTrimEndDrag(range.index, deltaMs)
                                        },
                                        onDragEnd = {
                                            isHandleDragging = false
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

                    // Synchronized Text / Subtitle / Lyrics Timeline Track
                    if (hasTextTrack) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp),
                        ) {
                            textWithLanes.forEach { (item, lane) ->
                                val startPx = TimelineEngine.msToPx(item.startMs, pxPerSecond)
                                val widthPx = TimelineEngine.msToPx(item.durationMs, pxPerSecond)
                                    .coerceAtLeast(with(density) { 28.dp.toPx() })
                                val widthDp = with(density) { widthPx.toDp() }
                                val isSelected = item.id == selectedTextId
                                val yOffsetPx = with(density) { (lane * 19).dp.toPx().roundToInt() }

                                val barColor = when (item.kind) {
                                    TextOverlayKind.MANUAL -> Color(0xFF0B4654)
                                    TextOverlayKind.SUBTITLE -> Color(0xFF5A4300)
                                    TextOverlayKind.LYRICS -> Color(0xFF3A1F5E)
                                }
                                val borderColor = when {
                                    isSelected -> MaterialTheme.colorScheme.primary
                                    item.kind == TextOverlayKind.SUBTITLE -> Color(0xFFFFD54F)
                                    item.kind == TextOverlayKind.LYRICS -> Color(0xFFB388FF)
                                    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                }

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(startPx.roundToInt(), yOffsetPx) }
                                        .width(widthDp)
                                        .height(17.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(barColor)
                                        .border(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = borderColor,
                                            shape = RoundedCornerShape(4.dp),
                                        )
                                        .clickable { onSelectTextOverlay(item.id) }
                                        .pointerInput(item.id) {
                                            detectHorizontalDragGestures(
                                                onDragStart = {
                                                    isHandleDragging = true
                                                    onSelectTextOverlay(item.id)
                                                },
                                                onDragEnd = {
                                                    isHandleDragging = false
                                                    onTextTimingDragFinished()
                                                },
                                                onDragCancel = {
                                                    isHandleDragging = false
                                                    onTextTimingDragFinished()
                                                },
                                                onHorizontalDrag = { change, dx ->
                                                    change.consume()
                                                    val deltaMs = ((dx / latestPxPerSecond) * 1000f).roundToInt().toLong()
                                                    if (deltaMs != 0L) onTextShiftDrag(item.id, deltaMs)
                                                },
                                            )
                                        }
                                        .testTag("timeline_text_${item.id}"),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        text = item.text.replace('\n', ' '),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.sp,
                                            color = Color.White,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                    )

                                    if (isSelected) {
                                        // Left resize handle
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.CenterStart)
                                                .width(10.dp)
                                                .fillMaxHeight()
                                                .background(borderColor)
                                                .pointerInput("start_${item.id}") {
                                                    detectHorizontalDragGestures(
                                                        onDragStart = { isHandleDragging = true },
                                                        onDragEnd = {
                                                            isHandleDragging = false
                                                            onTextTimingDragFinished()
                                                        },
                                                        onDragCancel = {
                                                            isHandleDragging = false
                                                            onTextTimingDragFinished()
                                                        },
                                                        onHorizontalDrag = { change, dx ->
                                                            change.consume()
                                                            val deltaMs = ((dx / latestPxPerSecond) * 1000f).roundToInt().toLong()
                                                            if (deltaMs != 0L) onTextResizeStartDrag(item.id, deltaMs)
                                                        },
                                                    )
                                                },
                                        )
                                        // Right resize handle
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.CenterEnd)
                                                .width(10.dp)
                                                .fillMaxHeight()
                                                .background(borderColor)
                                                .pointerInput("end_${item.id}") {
                                                    detectHorizontalDragGestures(
                                                        onDragStart = { isHandleDragging = true },
                                                        onDragEnd = {
                                                            isHandleDragging = false
                                                            onTextTimingDragFinished()
                                                        },
                                                        onDragCancel = {
                                                            isHandleDragging = false
                                                            onTextTimingDragFinished()
                                                        },
                                                        onHorizontalDrag = { change, dx ->
                                                            change.consume()
                                                            val deltaMs = ((dx / latestPxPerSecond) * 1000f).roundToInt().toLong()
                                                            if (deltaMs != 0L) onTextResizeEndDrag(item.id, deltaMs)
                                                        },
                                                    )
                                                },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Inline CapCut-style '+' Add Clip button at the end of the video track
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.fillMaxHeight()) {
                    Spacer(modifier = Modifier.height(30.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        ),
                        modifier = Modifier
                            .width(48.dp)
                            .height(58.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onAddClipClick)
                            .testTag("timeline_add_clip_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Add clip",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(viewportHalfWidth))
            }

            // Fixed centered playhead needle + cap
            Canvas(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(16.dp)
                    .fillMaxHeight(),
            ) {
                val centerX = size.width / 2f
                val cap = Path().apply {
                    moveTo(centerX - 5.dp.toPx(), 16.dp.toPx())
                    lineTo(centerX + 5.dp.toPx(), 16.dp.toPx())
                    lineTo(centerX, 23.dp.toPx())
                    close()
                }
                drawPath(cap, color = playheadColor)
                drawLine(
                    color = playheadColor,
                    start = Offset(centerX, 22.dp.toPx()),
                    end = Offset(centerX, size.height - 2.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                )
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

private fun findClosestClipThumbnail(
    thumbnails: Map<String, Bitmap>,
    clipUri: String,
    targetMs: Long,
): Bitmap? {
    val exactKey = VideoMetadataManager.thumbnailCacheKey(clipUri, targetMs)
    thumbnails[exactKey]?.let { return it }
    if (thumbnails.isEmpty()) return null
    val prefix = "$clipUri|"
    var bestKey: String? = null
    var bestDiff = Long.MAX_VALUE
    for (key in thumbnails.keys) {
        if (!key.startsWith(prefix)) continue
        val ts = key.removePrefix(prefix).toLongOrNull() ?: continue
        val diff = kotlin.math.abs(ts - targetMs)
        if (diff < bestDiff) {
            bestDiff = diff
            bestKey = key
        }
    }
    return bestKey?.let { thumbnails[it] }
}
