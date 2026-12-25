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
 * Output resolution preset chosen by the user for multi-clip composition and export.
 */
enum class ExportResolutionPreset(
    val label: String,
    val width: Int,
    val height: Int,
) {
    MATCH_FIRST("Match Clip 1", 0, 0),
    HD_720P_PORTRAIT("720p (9:16)", 720, 1280),
    FHD_1080P_PORTRAIT("1080p (9:16)", 1080, 1920),
    HD_720P_LANDSCAPE("720p (16:9)", 1280, 720),
    FHD_1080P_LANDSCAPE("1080p (16:9)", 1920, 1080),
    SQUARE_1080("1080p (1:1)", 1080, 1080);

    fun resolveDimensions(firstClipWidth: Int, firstClipHeight: Int): Pair<Int, Int> {
        if (width > 0 && height > 0) return width to height
        val rawW = firstClipWidth.coerceAtLeast(360)
        val rawH = firstClipHeight.coerceAtLeast(360)
        val maxEdge = maxOf(rawW, rawH)
        val scale = if (maxEdge > 1920) 1920f / maxEdge.toFloat() else 1f
        // Ensure even dimensions required by H.264 encoders.
        val outW = (((rawW * scale).toInt() / 2) * 2).coerceAtLeast(240)
        val outH = (((rawH * scale).toInt() / 2) * 2).coerceAtLeast(240)
        return outW to outH
    }
}

/**
 * Where newly imported clips should be inserted on the multi-clip timeline.
 */
enum class ClipInsertMode(val label: String) {
    AT_END("End of Timeline"),
    AFTER_SELECTED("After Selected Clip"),
    AT_PLAYHEAD("At Playhead"),
}

/**
 * A non-destructive clip segment on the multi-clip timeline.
 * Each clip holds its own source URI, source duration, dimensions, rotation, thumbnail,
 * and trim range (startMs..endMs). Splitting creates two clips referencing the same source URI.
 */
data class VideoSegment(
    val id: String = UUID.randomUUID().toString(),
    val orderIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val sourceUri: String = "",
    val sourceDurationMs: Long = 0L,
    val displayName: String = "",
    val thumbnailPath: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val frameRate: Float? = null,
    val mimeType: String? = null,
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    val displayWidth: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

    val displayHeight: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height

    val aspectRatio: Float
        get() = if (displayWidth > 0 && displayHeight > 0) {
            displayWidth.toFloat() / displayHeight.toFloat()
        } else {
            16f / 9f
        }

    fun resolvedSourceUri(fallbackUri: String): String =
        sourceUri.ifBlank { fallbackUri }

    fun resolvedSourceDurationMs(fallbackDurationMs: Long): Long =
        if (sourceDurationMs > 0L) sourceDurationMs else maxOf(fallbackDurationMs, endMs)
}

/**
 * Persisted FastVid project containing ordered multi-clip segments, project-wide text/subtitle/lyric
 * layers, and export resolution settings.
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
    val textOverlays: List<TextOverlayItem> = emptyList(),
    val exportResolution: ExportResolutionPreset = ExportResolutionPreset.MATCH_FIRST,
    val createdAtMs: Long,
    val updatedAtMs: Long,
) {
    val displayWidth: Int
        get() {
            val first = segments.minByOrNull { it.orderIndex }
            return if (first != null && first.displayWidth > 0) first.displayWidth
            else if (rotationDegrees == 90 || rotationDegrees == 270) height else width
        }

    val displayHeight: Int
        get() {
            val first = segments.minByOrNull { it.orderIndex }
            return if (first != null && first.displayHeight > 0) first.displayHeight
            else if (rotationDegrees == 90 || rotationDegrees == 270) width else height
        }

    val effectiveTimelineDurationMs: Long
        get() = if (segments.isEmpty()) {
            (trimEndMs - trimStartMs).coerceAtLeast(0L)
        } else {
            segments.sumOf { it.durationMs }
        }

    val resolvedExportDimensions: Pair<Int, Int>
        get() = exportResolution.resolveDimensions(displayWidth, displayHeight)
}

/**
 * Bottom toolbar modes in the FastVid editor.
 */
enum class EditorTool {
    SELECT,
    TRIM,
    SPLIT,
    TEXT,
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
