package com.fast.vid.engine

import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TextStylePreset
import com.fast.vid.model.applyPreset
import java.util.UUID

/**
 * Pure management engine for creating, duplicating, deleting, layering, and timing text overlays.
 */
object TextOverlayEngine {

    const val MIN_TEXT_DURATION_MS = 300L
    const val DEFAULT_TEXT_DURATION_MS = 3_000L

    fun createDefaultText(
        existing: List<TextOverlayItem>,
        playheadMs: Long,
        totalDurationMs: Long,
        text: String = "Your text",
        preset: TextStylePreset? = null,
        kind: TextOverlayKind = TextOverlayKind.MANUAL,
    ): TextOverlayItem {
        val safeTotal = totalDurationMs.coerceAtLeast(MIN_TEXT_DURATION_MS)
        val start = playheadMs.coerceIn(0L, (safeTotal - MIN_TEXT_DURATION_MS).coerceAtLeast(0L))
        val end = (start + DEFAULT_TEXT_DURATION_MS).coerceAtMost(safeTotal)
            .coerceAtLeast(start + minOf(MIN_TEXT_DURATION_MS, safeTotal))
        val nextLayer = (existing.maxOfOrNull { it.layerOrder } ?: -1) + 1
        val base = TextOverlayItem(
            id = UUID.randomUUID().toString(),
            kind = kind,
            text = text,
            startMs = start,
            endMs = end,
            layerOrder = nextLayer,
        )
        return if (preset != null) base.applyPreset(preset) else base
    }

    fun duplicate(
        overlays: List<TextOverlayItem>,
        sourceId: String,
        totalDurationMs: Long,
    ): Pair<List<TextOverlayItem>, TextOverlayItem?> {
        val source = overlays.firstOrNull { it.id == sourceId } ?: return overlays to null
        val duration = source.durationMs.coerceAtLeast(MIN_TEXT_DURATION_MS)
        val shiftedStart = (source.startMs + 250L).coerceIn(0L, (totalDurationMs - duration).coerceAtLeast(0L))
        val shiftedEnd = (shiftedStart + duration).coerceAtMost(totalDurationMs)
        val nextLayer = (overlays.maxOfOrNull { it.layerOrder } ?: -1) + 1
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            startMs = shiftedStart,
            endMs = shiftedEnd,
            layerOrder = nextLayer,
            positionY = (source.positionY + 0.06f).coerceIn(0.08f, 0.92f),
        )
        return (overlays + copy) to copy
    }

    fun updateItem(
        overlays: List<TextOverlayItem>,
        updated: TextOverlayItem,
    ): List<TextOverlayItem> {
        return overlays.map { if (it.id == updated.id) updated else it }
    }

    fun deleteItem(
        overlays: List<TextOverlayItem>,
        id: String,
    ): List<TextOverlayItem> {
        return overlays
            .filterNot { it.id == id }
            .sortedBy { it.layerOrder }
            .mapIndexed { idx, item -> item.copy(layerOrder = idx) }
    }

    fun moveLayerForward(overlays: List<TextOverlayItem>, id: String): List<TextOverlayItem> {
        val sorted = overlays.sortedBy { it.layerOrder }.toMutableList()
        val idx = sorted.indexOfFirst { it.id == id }
        if (idx < 0 || idx >= sorted.lastIndex) return overlays
        val current = sorted[idx]
        sorted[idx] = sorted[idx + 1]
        sorted[idx + 1] = current
        return sorted.mapIndexed { order, item -> item.copy(layerOrder = order) }
    }

    fun moveLayerBackward(overlays: List<TextOverlayItem>, id: String): List<TextOverlayItem> {
        val sorted = overlays.sortedBy { it.layerOrder }.toMutableList()
        val idx = sorted.indexOfFirst { it.id == id }
        if (idx <= 0) return overlays
        val current = sorted[idx]
        sorted[idx] = sorted[idx - 1]
        sorted[idx - 1] = current
        return sorted.mapIndexed { order, item -> item.copy(layerOrder = order) }
    }

    fun shiftTiming(
        item: TextOverlayItem,
        deltaMs: Long,
        totalDurationMs: Long,
    ): TextOverlayItem {
        val duration = item.durationMs.coerceAtLeast(MIN_TEXT_DURATION_MS)
        val maxStart = (totalDurationMs - duration).coerceAtLeast(0L)
        val newStart = (item.startMs + deltaMs).coerceIn(0L, maxStart)
        return item.copy(startMs = newStart, endMs = newStart + duration)
    }

    fun resizeStart(
        item: TextOverlayItem,
        deltaMs: Long,
        totalDurationMs: Long,
    ): TextOverlayItem {
        val maxStart = (item.endMs - minOf(MIN_TEXT_DURATION_MS, totalDurationMs)).coerceAtLeast(0L)
        val newStart = (item.startMs + deltaMs).coerceIn(0L, maxStart)
        return item.copy(startMs = newStart)
    }

    fun resizeEnd(
        item: TextOverlayItem,
        deltaMs: Long,
        totalDurationMs: Long,
    ): TextOverlayItem {
        val minEnd = (item.startMs + minOf(MIN_TEXT_DURATION_MS, totalDurationMs)).coerceAtMost(totalDurationMs)
        val newEnd = (item.endMs + deltaMs).coerceIn(minEnd, totalDurationMs)
        return item.copy(endMs = newEnd)
    }

    fun setTiming(
        item: TextOverlayItem,
        newStartMs: Long,
        newEndMs: Long,
        totalDurationMs: Long,
    ): TextOverlayItem {
        val minDur = minOf(MIN_TEXT_DURATION_MS, totalDurationMs.coerceAtLeast(1L))
        val clampedStart = newStartMs.coerceIn(0L, (totalDurationMs - minDur).coerceAtLeast(0L))
        val clampedEnd = newEndMs.coerceIn(clampedStart + minDur, totalDurationMs.coerceAtLeast(minDur))
        return item.copy(startMs = clampedStart, endMs = clampedEnd)
    }

    fun visibleOverlaysAt(
        overlays: List<TextOverlayItem>,
        timelinePositionMs: Long,
    ): List<TextOverlayItem> {
        return overlays
            .filter { timelinePositionMs in it.startMs..it.endMs && it.text.isNotBlank() }
            .sortedBy { it.layerOrder }
    }
}
