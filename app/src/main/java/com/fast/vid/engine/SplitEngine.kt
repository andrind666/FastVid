package com.fast.vid.engine

import com.fast.vid.model.VideoSegment

/**
 * Pure non-destructive split engine.
 * Splits a clip at the exact playhead timestamp into two segments referencing the same original video.
 */
object SplitEngine {

    const val MIN_CLIP_DURATION_MS = 500L

    sealed interface SplitResult {
        data class Success(
            val segments: List<VideoSegment>,
            val createdRightSegmentIndex: Int,
            val splitSourcePositionMs: Long,
        ) : SplitResult

        data class Error(val reason: String) : SplitResult
    }

    sealed interface DeleteResult {
        data class Success(
            val segments: List<VideoSegment>,
            val nextSelectedIndex: Int,
        ) : DeleteResult

        data class Error(val reason: String) : DeleteResult
    }

    /**
     * Checks whether the playhead is positioned safely inside a segment to allow splitting.
     */
    fun canSplitAt(
        segments: List<VideoSegment>,
        timelinePlayheadMs: Long,
        minClipDurationMs: Long = MIN_CLIP_DURATION_MS,
    ): Boolean {
        val mapping = TimelineEngine.mapTimelineToSource(segments, timelinePlayheadMs) ?: return false
        val segment = mapping.segment
        val leftDuration = mapping.sourcePositionMs - segment.startMs
        val rightDuration = segment.endMs - mapping.sourcePositionMs
        return leftDuration >= minClipDurationMs && rightDuration >= minClipDurationMs
    }

    /**
     * Splits the segment at [timelinePlayheadMs] into two contiguous segments.
     * Both resulting segments reference the exact same source video URI without duplicating files.
     */
    fun splitAtTimelinePosition(
        segments: List<VideoSegment>,
        timelinePlayheadMs: Long,
        minClipDurationMs: Long = MIN_CLIP_DURATION_MS,
    ): SplitResult {
        val sorted = segments.sortedBy { it.orderIndex }
        if (sorted.isEmpty()) {
            return SplitResult.Error("No clip available to split.")
        }

        val mapping = TimelineEngine.mapTimelineToSource(sorted, timelinePlayheadMs)
            ?: return SplitResult.Error("Unable to locate clip at playhead.")

        val target = mapping.segment
        val splitPointMs = mapping.sourcePositionMs
        val leftDuration = splitPointMs - target.startMs
        val rightDuration = target.endMs - splitPointMs

        if (leftDuration < minClipDurationMs || rightDuration < minClipDurationMs) {
            return SplitResult.Error("Move the playhead at least 0.5s away from clip edges to split.")
        }

        val leftSegment = target.copy(
            startMs = target.startMs,
            endMs = splitPointMs,
        )
        val rightSegment = target.copy(
            id = java.util.UUID.randomUUID().toString(),
            orderIndex = target.orderIndex + 1,
            startMs = splitPointMs,
            endMs = target.endMs,
        )

        val result = mutableListOf<VideoSegment>()
        var rightIndex = 0
        sorted.forEachIndexed { idx, segment ->
            if (idx == mapping.segmentIndex) {
                result.add(leftSegment)
                rightIndex = result.size
                result.add(rightSegment)
            } else {
                result.add(segment)
            }
        }

        val reindexed = result.mapIndexed { idx, segment -> segment.copy(orderIndex = idx) }
        return SplitResult.Success(
            segments = reindexed,
            createdRightSegmentIndex = rightIndex,
            splitSourcePositionMs = splitPointMs,
        )
    }

    /**
     * Deletes a segment when more than one segment exists, allowing cut-out edits after splitting.
     */
    fun deleteSegment(
        segments: List<VideoSegment>,
        segmentIndex: Int,
    ): DeleteResult {
        val sorted = segments.sortedBy { it.orderIndex }
        if (sorted.size <= 1) {
            return DeleteResult.Error("Cannot delete the only remaining clip.")
        }
        if (segmentIndex !in sorted.indices) {
            return DeleteResult.Error("Selected clip index is out of range.")
        }
        val remaining = sorted
            .filterIndexed { idx, _ -> idx != segmentIndex }
            .mapIndexed { idx, segment -> segment.copy(orderIndex = idx) }
        val nextSelected = segmentIndex.coerceAtMost(remaining.lastIndex)
        return DeleteResult.Success(
            segments = remaining,
            nextSelectedIndex = nextSelected,
        )
    }
}
