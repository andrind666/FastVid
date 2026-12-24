package com.fast.vid.model

import java.util.Locale
import java.util.UUID

/**
 * Metadata extracted from a source video via MediaMetadataRetriever (and MediaExtractor fallback).
 */
data class VideoMetadata(
    val uriString: String,
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val frameRate: Float?,
    val mimeType: String?,
) {
    /** Display width accounting for 90/270-degree container rotation metadata. */
    val displayWidth: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

    /** Display height accounting for 90/270-degree container rotation metadata. */
    val displayHeight: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height

    val aspectRatio: Float
        get() = if (displayWidth > 0 && displayHeight > 0) {
            displayWidth.toFloat() / displayHeight.toFloat()
        } else {
            16f / 9f
        }
}

/**
 * A non-destructive reference to a millisecond range inside the project's original source video.
 * Splitting never duplicates video files; it produces two VideoSegment entries referencing the same URI.
 */
data class VideoSegment(
    val id: String = UUID.randomUUID().toString(),
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Persisted FastVid project containing metadata, non-destructive trim bounds, and split segments.
 */
data class VideoProject(
    val id: Long = 0L,
    val title: String,
    val sourceUri: String,
    val thumbnailPath: String?,
    val originalDurationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val frameRate: Float?,
    val mimeType: String?,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val playheadMs: Long,
    val segments: List<VideoSegment>,
    val createdAtMs: Long,
    val updatedAtMs: Long,
) {
    val displayWidth: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

    val displayHeight: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height

    val effectiveTimelineDurationMs: Long
        get() = if (segments.isEmpty()) {
            (trimEndMs - trimStartMs).coerceAtLeast(0L)
        } else {
            segments.sumOf { it.durationMs }
        }
}

/**
 * Bottom toolbar modes in the FastVid editor.
 */
enum class EditorTool {
    SELECT,
    TRIM,
    SPLIT,
    EXPORT,
}

/**
 * Real-time export workflow states driven by ExportEngine and Media3 Transformer.
 */
sealed interface ExportState {
    data object Idle : ExportState
    data object Preparing : ExportState
    data class Exporting(val progressPercent: Int) : ExportState
    data object Saving : ExportState
    data class Success(val fileName: String, val outputUri: String) : ExportState
    data object Cancelled : ExportState
    data class Error(val message: String) : ExportState
}

/**
 * Accurate millisecond timecode formatter for ruler ticks, playhead, and trim readouts.
 */
object TimeFormatter {
    fun formatMmSs(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatPrecise(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val tenths = (safe % 1000L) / 100L
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    fun formatMillis(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val millis = safe % 1000L
        return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
    }

    fun formatFps(fps: Float?): String? {
        if (fps == null || fps <= 0f) return null
        val rounded = Math.round(fps * 10f) / 10f
        return if (rounded % 1f == 0f) {
            rounded.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }
}
