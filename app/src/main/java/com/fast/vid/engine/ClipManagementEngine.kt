package com.fast.vid.engine

import com.fast.vid.model.ClipInsertMode
import com.fast.vid.model.VideoMetadata
import com.fast.vid.model.VideoSegment
import java.util.UUID

/**
 * Pure multi-clip management engine supporting add (end / after selected / at playhead),
 * duplicate, reorder, move, replace, and delete while keeping contiguous timeline order indices.
 */
object ClipManagementEngine {

    data class InsertResult(
        val segments: List<VideoSegment>,
        val firstInsertedIndex: Int,
        val focusTimelinePositionMs: Long,
    )

    fun createSegmentFromMetadata(
        metadata: VideoMetadata,
        thumbnailPath: String?,
        orderIndex: Int = 0,
    ): VideoSegment = VideoSegment(
        id = UUID.randomUUID().toString(),
        orderIndex = orderIndex,
        startMs = 0L,
        endMs = metadata.durationMs,
        sourceUri = metadata.uriString,
        sourceDurationMs = metadata.durationMs,
        displayName = metadata.displayName,
        thumbnailPath = thumbnailPath,
        width = metadata.width,
        height = metadata.height,
        rotationDegrees = metadata.rotationDegrees,
        frameRate = metadata.frameRate,
        mimeType = metadata.mimeType,
    )

    /**
     * Inserts one or more clips at the end of timeline, after the selected clip,
     * or at the exact playhead position (splitting the underlying clip when playhead is inside it).
     */
    fun insertClips(
        existing: List<VideoSegment>,
        newClips: List<Pair<VideoMetadata, String?>>,
        mode: ClipInsertMode,
        selectedIndex: Int,
        playheadMs: Long,
    ): InsertResult {
        val sorted = existing.sortedBy { it.orderIndex }
        if (newClips.isEmpty()) {
            return InsertResult(sorted, selectedIndex.coerceIn(0, sorted.lastIndex.coerceAtLeast(0)), playheadMs)
        }
        val toInsert = newClips.map { (meta, thumb) -> createSegmentFromMetadata(meta, thumb) }

        if (sorted.isEmpty()) {
            val reindexed = reindex(toInsert)
            return InsertResult(reindexed, 0, 0L)
        }

        val working: MutableList<VideoSegment>
        val insertionPoint: Int

        when (mode) {
            ClipInsertMode.AT_END -> {
                working = sorted.toMutableList()
                insertionPoint = working.size
            }

            ClipInsertMode.AFTER_SELECTED -> {
                working = sorted.toMutableList()
                val safeSelected = selectedIndex.coerceIn(sorted.indices)
                insertionPoint = (safeSelected + 1).coerceAtMost(working.size)
            }

            ClipInsertMode.AT_PLAYHEAD -> {
                val total = TimelineEngine.totalTimelineDurationMs(sorted)
                val clampedPlayhead = TimelineEngine.clampPlayhead(playheadMs, total)
                if (clampedPlayhead <= 50L) {
                    working = sorted.toMutableList()
                    insertionPoint = 0
                } else if (clampedPlayhead >= total - 50L) {
                    working = sorted.toMutableList()
                    insertionPoint = working.size
                } else if (SplitEngine.canSplitAt(sorted, clampedPlayhead)) {
                    val split = SplitEngine.splitAtTimelinePosition(sorted, clampedPlayhead)
                    if (split is SplitEngine.SplitResult.Success) {
                        working = split.segments.toMutableList()
                        insertionPoint = split.createdRightSegmentIndex
                    } else {
                        working = sorted.toMutableList()
                        insertionPoint = (TimelineEngine.segmentIndexAtPlayhead(sorted, clampedPlayhead) + 1)
                            .coerceAtMost(working.size)
                    }
                } else {
                    val ranges = TimelineEngine.buildSegmentRanges(sorted)
                    val nearest = ranges.firstOrNull { clampedPlayhead in it.timelineStartMs..it.timelineEndMs }
                    working = sorted.toMutableList()
                    insertionPoint = if (nearest != null) {
                        val distToStart = clampedPlayhead - nearest.timelineStartMs
                        val distToEnd = nearest.timelineEndMs - clampedPlayhead
                        if (distToStart <= distToEnd) nearest.index else (nearest.index + 1)
                    } else {
                        working.size
                    }
                }
            }
        }

        working.addAll(insertionPoint.coerceIn(0, working.size), toInsert)
        val reindexed = reindex(working)
        val insertedRanges = TimelineEngine.buildSegmentRanges(reindexed)
        val focusMs = insertedRanges.getOrNull(insertionPoint)?.timelineStartMs ?: 0L
        return InsertResult(
            segments = reindexed,
            firstInsertedIndex = insertionPoint.coerceIn(0, reindexed.lastIndex),
            focusTimelinePositionMs = focusMs,
        )
    }

    /**
     * Duplicates a clip right next to itself using a fresh ID and the same source URI (no file copy).
     */
    fun duplicateClip(segments: List<VideoSegment>, clipIndex: Int): Pair<List<VideoSegment>, Int> {
        val sorted = segments.sortedBy { it.orderIndex }
        if (clipIndex !in sorted.indices) return sorted to clipIndex.coerceIn(0, sorted.lastIndex.coerceAtLeast(0))
        val target = sorted[clipIndex]
        val copy = target.copy(id = UUID.randomUUID().toString())
        val updated = sorted.toMutableList().apply { add(clipIndex + 1, copy) }
        return reindex(updated) to (clipIndex + 1)
    }

    /**
     * Moves a clip from [fromIndex] to [toIndex] and reindexes all clips.
     */
    fun moveClip(segments: List<VideoSegment>, fromIndex: Int, toIndex: Int): Pair<List<VideoSegment>, Int> {
        val sorted = segments.sortedBy { it.orderIndex }
        if (fromIndex !in sorted.indices || toIndex !in sorted.indices || fromIndex == toIndex) {
            return sorted to fromIndex.coerceIn(0, sorted.lastIndex.coerceAtLeast(0))
        }
        val list = sorted.toMutableList()
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        return reindex(list) to toIndex
    }

    fun moveClipLeft(segments: List<VideoSegment>, clipIndex: Int): Pair<List<VideoSegment>, Int> =
        if (clipIndex <= 0) segments.sortedBy { it.orderIndex } to 0
        else moveClip(segments, clipIndex, clipIndex - 1)

    fun moveClipRight(segments: List<VideoSegment>, clipIndex: Int): Pair<List<VideoSegment>, Int> {
        val sorted = segments.sortedBy { it.orderIndex }
        return if (clipIndex >= sorted.lastIndex) sorted to sorted.lastIndex.coerceAtLeast(0)
        else moveClip(sorted, clipIndex, clipIndex + 1)
    }

    /**
     * Replaces a specific clip's video source URI and metadata in-place while preserving timeline order.
     */
    fun replaceClip(
        segments: List<VideoSegment>,
        clipIndex: Int,
        newMetadata: VideoMetadata,
        thumbnailPath: String?,
    ): List<VideoSegment> {
        val sorted = segments.sortedBy { it.orderIndex }
        if (clipIndex !in sorted.indices) return sorted
        return sorted.mapIndexed { idx, segment ->
            if (idx == clipIndex) {
                segment.copy(
                    startMs = 0L,
                    endMs = newMetadata.durationMs,
                    sourceUri = newMetadata.uriString,
                    sourceDurationMs = newMetadata.durationMs,
                    displayName = newMetadata.displayName,
                    thumbnailPath = thumbnailPath,
                    width = newMetadata.width,
                    height = newMetadata.height,
                    rotationDegrees = newMetadata.rotationDegrees,
                    frameRate = newMetadata.frameRate,
                    mimeType = newMetadata.mimeType,
                )
            } else {
                segment
            }
        }
    }

    fun reindex(segments: List<VideoSegment>): List<VideoSegment> =
        segments.mapIndexed { idx, seg -> seg.copy(orderIndex = idx) }
}
