package com.fast.vid.engine

import com.fast.vid.model.VideoSegment

/**
 * Pure non-destructive trim engine supporting independent per-clip source durations on a multi-clip timeline.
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
     * Adjusts the start and/or end timestamp of a single clip while respecting that clip's OWN
     * source video duration and the minimum segment duration.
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
        val target = sorted[segmentIndex]
        val effectiveSourceDuration = target.resolvedSourceDurationMs(sourceDurationMs)
        if (effectiveSourceDuration <= 0L) {
            return TrimResult.Error("Invalid source video duration.")
        }

        val minDuration = minOf(MIN_SEGMENT_DURATION_MS, effectiveSourceDuration)
        var clampedStart = newStartMs.coerceIn(0L, effectiveSourceDuration - minDuration)
        var clampedEnd = newEndMs.coerceIn(minDuration, effectiveSourceDuration)

        if (clampedEnd - clampedStart < minDuration) {
            if (newStartMs != target.startMs && newEndMs == target.endMs) {
                clampedStart = (clampedEnd - minDuration).coerceAtLeast(0L)
            } else {
                clampedEnd = (clampedStart + minDuration).coerceAtMost(effectiveSourceDuration)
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
            trimStartMs = updated.first().startMs,
            trimEndMs = updated.sumOf { it.durationMs },
        )
    }

    fun trimSegmentStart(
        segments: List<VideoSegment>,
        segmentIndex: Int,
        deltaMs: Long,
        sourceDurationMs: Long,
    ): TrimResult {
        val current = segments.sortedBy { it.orderIndex }.getOrNull(segmentIndex)
            ?: return TrimResult.Error("Selected clip not found.")
        val effectiveDuration = current.resolvedSourceDurationMs(sourceDurationMs)
        val targetStart = (current.startMs + deltaMs)
            .coerceIn(0L, (current.endMs - minOf(MIN_SEGMENT_DURATION_MS, effectiveDuration)).coerceAtLeast(0L))
        return trimSegment(segments, segmentIndex, targetStart, current.endMs, effectiveDuration)
    }

    fun trimSegmentEnd(
        segments: List<VideoSegment>,
        segmentIndex: Int,
        deltaMs: Long,
        sourceDurationMs: Long,
    ): TrimResult {
        val current = segments.sortedBy { it.orderIndex }.getOrNull(segmentIndex)
            ?: return TrimResult.Error("Selected clip not found.")
        val effectiveDuration = current.resolvedSourceDurationMs(sourceDurationMs)
        val minEnd = (current.startMs + minOf(MIN_SEGMENT_DURATION_MS, effectiveDuration))
            .coerceAtMost(effectiveDuration)
        val targetEnd = (current.endMs + deltaMs).coerceIn(minEnd, effectiveDuration)
        return trimSegment(segments, segmentIndex, current.startMs, targetEnd, effectiveDuration)
    }

    /**
     * Resets the selected clip back to its full original source video range (0..clipSourceDurationMs).
     */
    fun resetClipTrim(
        segments: List<VideoSegment>,
        segmentIndex: Int,
        fallbackDurationMs: Long,
    ): List<VideoSegment> {
        val sorted = segments.sortedBy { it.orderIndex }
        if (segmentIndex !in sorted.indices) return sorted
        return sorted.mapIndexed { idx, segment ->
            if (idx == segmentIndex) {
                val full = segment.resolvedSourceDurationMs(fallbackDurationMs)
                segment.copy(startMs = 0L, endMs = full)
            } else {
                segment
            }
        }
    }

    fun resetToFullRange(sourceDurationMs: Long, existingSegmentId: String? = null): List<VideoSegment> {
        val safeDuration = sourceDurationMs.coerceAtLeast(0L)
        val segment = if (existingSegmentId != null) {
            VideoSegment(id = existingSegmentId, orderIndex = 0, startMs = 0L, endMs = safeDuration)
        } else {
            VideoSegment(orderIndex = 0, startMs = 0L, endMs = safeDuration)
        }
        return listOf(segment)
    }

    fun trimmedOutputDurationMs(segments: List<VideoSegment>): Long {
        return segments.sumOf { it.durationMs }
    }
}
