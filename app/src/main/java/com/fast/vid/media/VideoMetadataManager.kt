package com.fast.vid.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import com.fast.vid.model.VideoMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Extracts video metadata and memory-bounded thumbnails off the main thread using MediaMetadataRetriever.
 * Never loads entire videos into RAM and never duplicates source video files.
 */
class VideoMetadataManager(
    private val context: Context,
    private val importManager: VideoImportManager,
) {

    // Small bounded LRU cache (~6 MB max) for timeline strip frames to stay friendly on low-RAM devices.
    private val frameCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    sealed interface MetadataResult {
        data class Success(val metadata: VideoMetadata, val thumbnailPath: String?) : MetadataResult
        data class Error(val message: String) : MetadataResult
    }

    /**
     * Reads duration, dimensions, rotation, frame rate, mimeType, and saves a small JPEG cover thumbnail.
     */
    suspend fun readMetadataAndCover(uri: Uri): MetadataResult = withContext(Dispatchers.IO) {
        val uriString = uri.toString()
        if (!importManager.isUriAccessible(uriString)) {
            return@withContext MetadataResult.Error("Selected video file is not accessible.")
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)

            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L

            if (durationMs <= 0L) {
                return@withContext MetadataResult.Error("Selected video has no playable duration.")
            }

            val width = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val mimeType = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                ?: importManager.resolveMimeType(uri)

            if (width <= 0 || height <= 0) {
                return@withContext MetadataResult.Error(
                    "Unable to read video dimensions. The file may be audio-only or unsupported."
                )
            }

            val captureFps = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull()
                ?.takeIf { it > 0f }
                ?: extractFrameRateFallback(uri)

            val displayName = importManager.resolveDisplayName(uri)
            val thumbnailPath = saveCoverThumbnail(retriever, durationMs)

            MetadataResult.Success(
                metadata = VideoMetadata(
                    uriString = uriString,
                    displayName = displayName,
                    durationMs = durationMs,
                    width = width,
                    height = height,
                    rotationDegrees = rotation,
                    frameRate = captureFps,
                    mimeType = mimeType,
                ),
                thumbnailPath = thumbnailPath,
            )
        } catch (e: Exception) {
            MetadataResult.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Unable to read this video format."
            )
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore release errors on broken sources.
            }
        }
    }

    /**
     * Extracts low-resolution timeline thumbnails at the requested source timestamps (ms).
     * Reuses cached frames whenever possible so zooming or scrolling stays fast and lightweight.
     */
    suspend fun loadTimelineThumbnails(
        uriString: String,
        timestampsMs: List<Long>,
        targetHeightPx: Int = 96,
    ): Map<Long, Bitmap> = withContext(Dispatchers.IO) {
        if (timestampsMs.isEmpty()) return@withContext emptyMap()

        val result = LinkedHashMap<Long, Bitmap>(timestampsMs.size)
        val missing = mutableListOf<Long>()

        for (ts in timestampsMs) {
            val bucketMs = (ts / 250L) * 250L
            val key = "$uriString|$bucketMs|$targetHeightPx"
            val cached = frameCache.get(key)
            if (cached != null && !cached.isRecycled) {
                result[ts] = cached
            } else {
                missing.add(ts)
            }
        }

        if (missing.isEmpty()) return@withContext result

        val uri = Uri.parse(uriString)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val targetWidth = (targetHeightPx * 16f / 9f).roundToInt().coerceAtLeast(64)

            for (ts in missing) {
                val timeUs = ts.coerceAtLeast(0L) * 1000L
                val frame = extractScaledFrame(retriever, timeUs, targetWidth, targetHeightPx)
                if (frame != null) {
                    val bucketMs = (ts / 250L) * 250L
                    val key = "$uriString|$bucketMs|$targetHeightPx"
                    frameCache.put(key, frame)
                    result[ts] = frame
                }
            }
        } catch (_: Exception) {
            // Keep whatever thumbnails were already loaded successfully.
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
        result
    }

    /**
     * Multi-clip thumbnail loader keyed by "$uriString|$bucketMs" so clips from different
     * source videos sharing timestamp 0L never collide in the timeline map.
     */
    suspend fun loadClipThumbnails(
        uriString: String,
        timestampsMs: List<Long>,
        targetHeightPx: Int = 96,
    ): Map<String, Bitmap> {
        val byTimestamp = loadTimelineThumbnails(uriString, timestampsMs, targetHeightPx)
        if (byTimestamp.isEmpty()) return emptyMap()
        val keyed = LinkedHashMap<String, Bitmap>(byTimestamp.size)
        for ((ts, bmp) in byTimestamp) {
            keyed[thumbnailCacheKey(uriString, ts)] = bmp
        }
        return keyed
    }

    fun deleteThumbnailFile(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val file = File(path)
            if (file.exists()) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun clearMemoryCache() {
        frameCache.evictAll()
    }

    private fun extractFrameRateFallback(uri: Uri): Float? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    return try {
                        format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat().takeIf { it > 0f }
                    } catch (_: ClassCastException) {
                        format.getFloat(MediaFormat.KEY_FRAME_RATE).takeIf { it > 0f }
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun saveCoverThumbnail(retriever: MediaMetadataRetriever, durationMs: Long): String? {
        return try {
            val sampleMs = (durationMs * 0.1f).toLong().coerceIn(0L, max(0L, durationMs - 100L))
            val bitmap = extractScaledFrame(retriever, sampleMs * 1000L, 480, 270) ?: return null
            val dir = File(context.filesDir, "thumbnails").apply { mkdirs() }
            val file = File(dir, "thumb_${UUID.randomUUID()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            bitmap.recycle()
            file.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun extractScaledFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        maxWidth: Int,
        maxHeight: Int,
    ): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxWidth,
                    maxHeight,
                )
            } else {
                val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: return null
                val scale = minOf(
                    maxWidth.toFloat() / raw.width.coerceAtLeast(1),
                    maxHeight.toFloat() / raw.height.coerceAtLeast(1),
                    1f,
                )
                val w = (raw.width * scale).roundToInt().coerceAtLeast(1)
                val h = (raw.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
                if (scaled !== raw) raw.recycle()
                scaled
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        fun thumbnailCacheKey(uriString: String, timestampMs: Long): String {
            val bucketMs = (timestampMs.coerceAtLeast(0L) / 250L) * 250L
            return "$uriString|$bucketMs"
        }
    }
}
