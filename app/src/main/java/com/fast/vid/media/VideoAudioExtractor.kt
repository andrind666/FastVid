package com.fast.vid.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/**
 * Decodes video audio tracks across ALL clips in a multi-clip timeline into lightweight
 * 16kHz mono 16-bit PCM chunks on disk using MediaExtractor and MediaCodec.
 */
class VideoAudioExtractor(private val context: Context) {

    data class AudioChunk(
        val file: File,
        val timelineStartMs: Long,
        val timelineEndMs: Long,
        val rmsEnergy: Double,
    )

    companion object {
        const val TARGET_SAMPLE_RATE = 16_000
        private const val CHUNK_DURATION_MS = 20_000L
        private const val MIN_RMS_SPEECH_THRESHOLD = 40.0
    }

    suspend fun hasAudioTrack(uriString: String): Boolean = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, Uri.parse(uriString), null)
            findAudioTrackIndex(extractor) >= 0
        } catch (_: Exception) {
            false
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    suspend fun extractPcmChunks(
        fallbackUriString: String,
        segments: List<VideoSegment>,
        onProgress: (Float) -> Unit = {},
    ): Result<List<AudioChunk>> = withContext(Dispatchers.IO) {
        val outDir = File(context.cacheDir, "audio_chunks").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val sortedSegments = segments.sortedBy { it.orderIndex }
        val totalTimelineMs = sortedSegments.sumOf { it.durationMs }.coerceAtLeast(1L)

        val chunks = mutableListOf<AudioChunk>()
        var timelineCursorMs = 0L
        var chunkIndex = 0

        try {
            for (segment in sortedSegments) {
                val segUri = Uri.parse(segment.resolvedSourceUri(fallbackUriString))
                var segStart = segment.startMs
                while (segStart < segment.endMs) {
                    coroutineContext.ensureActive()
                    val segEnd = minOf(segStart + CHUNK_DURATION_MS, segment.endMs)
                    val chunkTimelineStart = timelineCursorMs
                    val chunkDuration = (segEnd - segStart).coerceAtLeast(0L)
                    val chunkTimelineEnd = chunkTimelineStart + chunkDuration

                    val outFile = File(outDir, "chunk_${chunkIndex++}.pcm")
                    val rms = decodeSegmentToPcm16kMono(
                        uri = segUri,
                        startMs = segStart,
                        endMs = segEnd,
                        outputFile = outFile,
                    )

                    if (outFile.exists() && outFile.length() > 3_200L && rms >= MIN_RMS_SPEECH_THRESHOLD) {
                        chunks.add(
                            AudioChunk(
                                file = outFile,
                                timelineStartMs = chunkTimelineStart,
                                timelineEndMs = chunkTimelineEnd,
                                rmsEnergy = rms,
                            )
                        )
                    } else if (outFile.exists()) {
                        outFile.delete()
                    }

                    timelineCursorMs = chunkTimelineEnd
                    segStart = segEnd
                    onProgress((timelineCursorMs.toFloat() / totalTimelineMs.toFloat()).coerceIn(0f, 1f))
                }
            }
            Result.success(chunks)
        } catch (e: Exception) {
            cleanupChunks(chunks)
            Result.failure(e)
        }
    }

    fun cleanupChunks(chunks: List<AudioChunk>) {
        chunks.forEach { chunk ->
            try {
                if (chunk.file.exists()) chunk.file.delete()
            } catch (_: Exception) {
            }
        }
        try {
            val dir = File(context.cacheDir, "audio_chunks")
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {
        }
    }

    private fun decodeSegmentToPcm16kMono(
        uri: Uri,
        startMs: Long,
        endMs: Long,
        outputFile: File,
    ): Double {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var sumSquares = 0.0
        var totalOutSamples = 0L

        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = findAudioTrackIndex(extractor)
            if (trackIndex < 0) return 0.0

            extractor.selectTrack(trackIndex)
            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return 0.0
            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44_100
            }
            var channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            val startUs = startMs.coerceAtLeast(0L) * 1000L
            val endUs = endMs.coerceAtLeast(startMs + 100L) * 1000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val resampleBuf = ByteArray(8192)
            var resamplePhase = 0.0

            FileOutputStream(outputFile).use { fos ->
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val size = extractor.readSampleData(inBuf, 0)
                                val ptsUs = extractor.sampleTime
                                if (size < 0 || ptsUs > endUs + 250_000L) {
                                    codec.queueInputBuffer(
                                        inIdx, 0, 0, 0L,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                    )
                                    inputDone = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, size, ptsUs, 0)
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFormat = codec.outputFormat
                            if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channelCount = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            }
                        }

                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            val ptsUs = bufferInfo.presentationTimeUs
                            if (outBuf != null && bufferInfo.size > 0 && ptsUs >= startUs - 50_000L && ptsUs <= endUs) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val step = sampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
                                val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                val totalFrames = shortBuf.remaining() / channelCount
                                var frameIdx = resamplePhase
                                var outPos = 0

                                while (frameIdx < totalFrames) {
                                    val fi = frameIdx.toInt().coerceIn(0, (totalFrames - 1).coerceAtLeast(0))
                                    var mixed = 0
                                    for (c in 0 until channelCount) {
                                        mixed += shortBuf.get(fi * channelCount + c).toInt()
                                    }
                                    val monoSample = (mixed / channelCount).coerceIn(-32768, 32767)
                                    sumSquares += monoSample.toDouble() * monoSample.toDouble()
                                    totalOutSamples++

                                    resampleBuf[outPos++] = (monoSample and 0xFF).toByte()
                                    resampleBuf[outPos++] = ((monoSample shr 8) and 0xFF).toByte()
                                    if (outPos >= resampleBuf.size - 2) {
                                        fos.write(resampleBuf, 0, outPos)
                                        outPos = 0
                                    }
                                    frameIdx += step
                                }
                                resamplePhase = (frameIdx - totalFrames).coerceAtLeast(0.0)
                                if (outPos > 0) {
                                    fos.write(resampleBuf, 0, outPos)
                                }
                            }

                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || ptsUs > endUs) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }

        return if (totalOutSamples > 0L) sqrt(sumSquares / totalOutSamples) else 0.0
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }
}
