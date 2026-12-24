package com.fast.vid.engine

import com.fast.vid.model.VideoSegment

/**
 * Pure non-destructive trim engine.
 * Validates millisecond trim ranges and never modifies the underlying video file.
 */
object TrimEngine {

    const val MIN_SEGMENT_DURATION_MS = 500L

    sealed interface TrimResult {
        data class Success(
            val segments: List<VideoSegment>,
            val trimStartMs: Long,
            val trimEndMs: Long,
        ) : TrimResult

        data class Error(val reason: String) : TrimResult
    }

    /**
     * Adjusts the start and/or end timestamp of a single segment while respecting the original
     * source duration and minimum segment duration.
     */
    fun trimSegment(
        segments: List<VideoSegment>,
        segmentIndex: Int,
        newStartMs: Long,
        newEndMs: Long,
        sourceDurationMs: Long,
    ): TrimResult {
        if (segments.isEmpty()) {
            return TrimResult.Error("No clips available to trim.")
        }
        val sorted = segments.sortedBy { it.orderIndex }
        if (segmentIndex !in sorted.indices) {
            return TrimResult.Error("Selected clip index is out of range.")
        }
        if (sourceDurationMs <= 0L) {
            return TrimResult.Error("Invalid source video duration.")
        }

        val minDuration = minOf(MIN_SEGMENT_DURATION_MS, sourceDurationMs)
        var clampedStart = newStartMs.coerceIn(0L, sourceDurationMs - minDuration)
        var clampedEnd = newEndMs.coerceIn(minDuration, sourceDurationMs)

        if (clampedEnd - clampedStart < minDuration) {
            val target = sorted[segmentIndex]
            if (newStartMs != target.startMs && newEndMs == target.endMs) {
                clampedStart = (clampedEnd - minDuration).coerceAtLeast(0L)
            } else {
                clampedEnd = (clampedStart + minDuration).coerceAtMost(sourceDurationMs)
            }
        }

        val updated = sorted.mapIndexed { idx, segment ->
            val next = if (idx == segmentIndex) {
                segment.copy(startMs = clampedStart, endMs = clampedEnd)
            } else {
                segment
            }
            next.copy(orderIndex = idx)
        }

        return TrimResult.Success(
            segments = updated,
            trimStartMs = updated.minOf { it.startMs },
            trimEndMs = updated.maxOf { it.endMs },
        )
    }

    /**
     * Adjusts the left (start) trim handle of the selected segment.
     */
    fun trimSegmentStart(
        segments: List<VideoSegment>,
        segmentIndex: Int,
        deltaMs: Long,
        sourceDurationMs: Long,
    ): TrimResult {
        val current = segments.sortedBy { it.orderIndex }.getOrNull(segmentIndex)
            ?: return TrimResult.Error("Selected clip not found.")
        val targetStart = (current.startMs + deltaMs)
            .coerceIn(0L, (current.endMs - minOf(MIN_SEGMENT_DURATION_MS, sourceDurationMs)).coerceAtLeast(0L))
        return trimSegment(segments, segmentIndex, targetStart, current.endMs, sourceDurationMs)
    }

    /**
     * Adjusts the right (end) trim handle of the selected segment.
     */
    fun trimSegmentEnd(
        segments: List<VideoSegment>,
        segmentIndex: Int,
        deltaMs: Long,
        sourceDurationMs: Long,
    ): TrimResult {
        val current = segments.sortedBy { it.orderIndex }.getOrNull(segmentIndex)
            ?: return TrimResult.Error("Selected clip not found.")
        val minEnd = (current.startMs + minOf(MIN_SEGMENT_DURATION_MS, sourceDurationMs))
            .coerceAtMost(sourceDurationMs)
        val targetEnd = (current.endMs + deltaMs).coerceIn(minEnd, sourceDurationMs)
        return trimSegment(segments, segmentIndex, current.startMs, targetEnd, sourceDurationMs)
    }

    /**
     * Resets the selected segment back to the full source video bounds (0..sourceDurationMs)
     * or if a single clip exists, restores full original duration.
     */
    fun resetToFullRange(sourceDurationMs: Long, existingSegmentId: String? = null): List<VideoSegment> {
        val safeDuration = sourceDurationMs.coerceAtLeast(0L)
        val segment = if (existingSegmentId != null) {
            VideoSegment(id = existingSegmentId, orderIndex = 0, startMs = 0L, endMs = safeDuration)
        } else {
            VideoSegment(orderIndex = 0, startMs = 0L, endMs = safeDuration)
        }
        return listOf(segment)
    }

    /**
     * Returns the exact duration of the trimmed output across all active segments.
     */
    fun trimmedOutputDurationMs(segments: List<VideoSegment>): Long {
        return segments.sumOf { it.durationMs }
    }
}
