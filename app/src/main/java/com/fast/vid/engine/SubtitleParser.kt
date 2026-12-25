package com.fast.vid.engine

import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TextStylePreset
import com.fast.vid.model.applyPreset
import java.util.UUID

/**
 * Pure parser and phrase segmenter for Subtitles (SRT) and Lyrics (LRC), plus turning raw
 * recognized speech transcripts into accurately timestamped TextOverlayItems.
 */
object SubtitleParser {

    data class TimedLine(
        val text: String,
        val startMs: Long,
        val endMs: Long,
    )

    private val SRT_TIME_REGEX = Regex(
        """(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[,.](\d{3})"""
    )
    private val LRC_TAG_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

    /**
     * Parses SRT subtitle file contents into timed lines.
     */
    fun parseSrt(content: String): List<TimedLine> {
        val blocks = content.replace("\r\n", "\n").trim().split(Regex("""\n{2,}"""))
        val result = mutableListOf<TimedLine>()
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue
            val timeLineIdx = lines.indexOfFirst { SRT_TIME_REGEX.containsMatchIn(it) }
            if (timeLineIdx < 0) continue
            val match = SRT_TIME_REGEX.find(lines[timeLineIdx]) ?: continue
            val g = match.groupValues
            val startMs = hmsMs(g[1].toLong(), g[2].toLong(), g[3].toLong(), g[4].toLong())
            val endMs = hmsMs(g[5].toLong(), g[6].toLong(), g[7].toLong(), g[8].toLong())
            val text = lines.drop(timeLineIdx + 1).joinToString("\n").trim()
            if (text.isNotEmpty() && endMs > startMs) {
                result.add(TimedLine(text = text, startMs = startMs, endMs = endMs))
            }
        }
        return result.sortedBy { it.startMs }
    }

    /**
     * Parses LRC synced lyrics contents into timed lines.
     */
    fun parseLrc(content: String, totalDurationMs: Long): List<TimedLine> {
        val rawEntries = mutableListOf<Pair<Long, String>>()
        for (line in content.replace("\r\n", "\n").lines()) {
            val matches = LRC_TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue
            val lyricText = line.replace(LRC_TAG_REGEX, "").trim()
            if (lyricText.isEmpty()) continue
            for (match in matches) {
                val mins = match.groupValues[1].toLong()
                val secs = match.groupValues[2].toLong()
                val fracRaw = match.groupValues[3]
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> fracRaw.toLong() * 100L
                    2 -> fracRaw.toLong() * 10L
                    else -> fracRaw.take(3).toLong()
                }
                val timestamp = mins * 60_000L + secs * 1_000L + millis
                rawEntries.add(timestamp to lyricText)
            }
        }
        val sorted = rawEntries.sortedBy { it.first }
        return sorted.mapIndexed { idx, (start, text) ->
            val nextStart = sorted.getOrNull(idx + 1)?.first
            val end = (nextStart?.minus(80L) ?: (start + 3_500L))
                .coerceAtMost(totalDurationMs.coerceAtLeast(start + 800L))
                .coerceAtLeast(start + 600L)
            TimedLine(text = text, startMs = start, endMs = end)
        }
    }

    /**
     * Auto-detects SRT vs LRC by syntax.
     */
    fun parseAuto(content: String, totalDurationMs: Long): List<TimedLine> {
        return if (SRT_TIME_REGEX.containsMatchIn(content)) {
            parseSrt(content)
        } else {
            parseLrc(content, totalDurationMs)
        }
    }

    /**
     * Breaks a continuous recognized transcript into natural subtitle or lyric lines with
     * proportional timestamps across [chunkStartMs..chunkEndMs].
     */
    fun segmentRecognizedTranscript(
        transcript: String,
        chunkStartMs: Long,
        chunkEndMs: Long,
        mode: TextOverlayKind,
    ): List<TimedLine> {
        val cleaned = transcript.trim().replace(Regex("""\s+"""), " ")
        if (cleaned.isEmpty()) return emptyList()
        val maxCharsPerLine = if (mode == TextOverlayKind.LYRICS) 30 else 42
        val words = cleaned.split(" ")
        val lines = mutableListOf<String>()
        val current = StringBuilder()

        for (word in words) {
            val candidateLen = if (current.isEmpty()) word.length else current.length + 1 + word.length
            val endsSentence = current.isNotEmpty() && (
                current.endsWith(".") || current.endsWith("?") || current.endsWith("!") || current.endsWith(",")
                )
            if (current.isNotEmpty() && (candidateLen > maxCharsPerLine || (mode == TextOverlayKind.LYRICS && endsSentence))) {
                lines.add(current.toString().trim())
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) lines.add(current.toString().trim())

        val totalChars = lines.sumOf { it.length.coerceAtLeast(1) }.coerceAtLeast(1)
        val totalSpan = (chunkEndMs - chunkStartMs).coerceAtLeast(lines.size * 600L)
        var cursor = chunkStartMs
        return lines.mapIndexed { idx, line ->
            val share = if (idx == lines.lastIndex) {
                (chunkStartMs + totalSpan) - cursor
            } else {
                ((line.length.coerceAtLeast(1).toDouble() / totalChars.toDouble()) * totalSpan)
                    .toLong()
                    .coerceAtLeast(600L)
            }
            val start = cursor
            val end = (start + share).coerceAtLeast(start + 500L)
            cursor = end
            TimedLine(text = line, startMs = start, endMs = end)
        }
    }

    /**
     * Converts parsed timed lines into styled TextOverlayItems ready for the timeline & database.
     */
    fun toOverlayItems(
        lines: List<TimedLine>,
        mode: TextOverlayKind,
        startingLayerOrder: Int,
        totalDurationMs: Long,
    ): List<TextOverlayItem> {
        val preset = if (mode == TextOverlayKind.LYRICS) {
            TextStylePreset.LYRICS
        } else {
            TextStylePreset.CLASSIC_SUBTITLE
        }
        return lines.mapIndexedNotNull { idx, line ->
            val clampedStart = line.startMs.coerceIn(0L, totalDurationMs.coerceAtLeast(0L))
            val clampedEnd = line.endMs.coerceIn(clampedStart + 300L, totalDurationMs.coerceAtLeast(clampedStart + 300L))
            if (line.text.isBlank()) return@mapIndexedNotNull null
            TextOverlayItem(
                id = UUID.randomUUID().toString(),
                kind = mode,
                text = line.text.trim(),
                startMs = clampedStart,
                endMs = clampedEnd,
                layerOrder = startingLayerOrder + idx,
            ).applyPreset(preset)
        }
    }

    private fun hmsMs(h: Long, m: Long, s: Long, ms: Long): Long {
        return h * 3_600_000L + m * 60_000L + s * 1_000L + ms
    }
}
