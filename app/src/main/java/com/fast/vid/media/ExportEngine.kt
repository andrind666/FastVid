package com.fast.vid.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.model.ExportState
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Exports multi-clip, trimmed, and split timelines AND burns in all text, subtitle, and lyric layers
 * (including fonts, styles, colors, outlines, shadows, glows, rotations, and animations)
 * using AndroidX Media3 Transformer Composition + Presentation + OverlayEffect.
 */
@OptIn(UnstableApi::class)
class ExportEngine(
    private val context: Context,
    private val textOverlayRenderer: TextOverlayRenderer,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeTransformer: Transformer? = null
    private var tempOutputFile: File? = null
    private var isExportCancelled = false
    private var progressRunnable: Runnable? = null

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    fun startExport(
        sourceUriString: String,
        segments: List<VideoSegment>,
        textOverlays: List<TextOverlayItem> = emptyList(),
        outputWidth: Int = 1080,
        outputHeight: Int = 1920,
    ) {
        if (segments.isEmpty()) {
            _exportState.value = ExportState.Error("No clips to export.")
            return
        }

        cancelInternal(updateStateToCancelled = false)
        isExportCancelled = false
        _exportState.value = ExportState.Preparing

        val sortedRanges = TimelineEngine.buildSegmentRanges(segments)
        val activeOverlays = textOverlays.filter { it.text.isNotBlank() }.sortedBy { it.layerOrder }
        val exportTimestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outputFileName = "FastVid_Export_${exportTimestamp}.mp4"

        // H.264 requires even dimensions; cap max edge at 1920 for safe RAM usage.
        val maxEdge = max(outputWidth, outputHeight).coerceAtLeast(360)
        val scale = if (maxEdge > 1920) 1920f / maxEdge.toFloat() else 1f
        val evenWidth = (((outputWidth * scale).roundToInt().coerceAtLeast(256)) / 2) * 2
        val evenHeight = (((outputHeight * scale).roundToInt().coerceAtLeast(256)) / 2) * 2

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val tempFile = File(exportDir, outputFileName)
        if (tempFile.exists()) tempFile.delete()
        tempOutputFile = tempFile

        mainHandler.post {
            try {
                val shouldApplyPresentation = sortedRanges.size > 1 || activeOverlays.isNotEmpty()
                val editedItems = sortedRanges.map { range ->
                    val clipUriString = range.segment.resolvedSourceUri(sourceUriString)
                    val clipUri = Uri.parse(clipUriString)
                    val clipping = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(range.segment.startMs.coerceAtLeast(0L))
                        .setEndPositionMs(range.segment.endMs.coerceAtLeast(range.segment.startMs + 100L))
                        .build()

                    val mediaItem = MediaItem.Builder()
                        .setUri(clipUri)
                        .setClippingConfiguration(clipping)
                        .build()

                    val videoEffects = buildList {
                        if (shouldApplyPresentation) {
                            add(
                                Presentation.createForWidthAndHeight(
                                    evenWidth,
                                    evenHeight,
                                    Presentation.LAYOUT_SCALE_TO_FIT,
                                )
                            )
                        }
                        if (activeOverlays.isNotEmpty()) {
                            val overlay = FastVidTextBitmapOverlay(
                                renderer = textOverlayRenderer,
                                overlays = activeOverlays,
                                timelineOffsetMs = range.timelineStartMs,
                                fallbackWidth = evenWidth,
                                fallbackHeight = evenHeight,
                            )
                            add(OverlayEffect(listOf<TextureOverlay>(overlay)))
                        }
                    }

                    val effects = if (videoEffects.isNotEmpty()) {
                        Effects(emptyList(), videoEffects)
                    } else {
                        Effects.EMPTY
                    }

                    EditedMediaItem.Builder(mediaItem)
                        .setEffects(effects)
                        .build()
                }

                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(
                        object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, result: ExportResult) {
                                stopProgressPolling()
                                if (isExportCancelled) {
                                    cleanupTempFile()
                                    return
                                }
                                publishToMediaStore(tempFile, outputFileName)
                            }

                            override fun onError(
                                composition: Composition,
                                result: ExportResult,
                                exception: ExportException,
                            ) {
                                stopProgressPolling()
                                cleanupTempFile()
                                activeTransformer = null
                                if (!isExportCancelled) {
                                    _exportState.value = ExportState.Error(
                                        formatExportError(exception)
                                    )
                                }
                            }
                        }
                    )
                    .build()

                activeTransformer = transformer
                _exportState.value = ExportState.Exporting(progressPercent = 0)

                if (editedItems.size == 1) {
                    transformer.start(editedItems.first(), tempFile.absolutePath)
                } else {
                    val sequence = EditedMediaItemSequence.withAudioAndVideoFrom(editedItems)
                    val composition = Composition.Builder(listOf(sequence)).build()
                    transformer.start(composition, tempFile.absolutePath)
                }

                startProgressPolling(transformer)
            } catch (e: Exception) {
                stopProgressPolling()
                cleanupTempFile()
                activeTransformer = null
                _exportState.value = ExportState.Error(
                    e.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Could not start video export."
                )
            }
        }
    }

    fun cancelExport() {
        cancelInternal(updateStateToCancelled = true)
    }

    fun resetState() {
        if (_exportState.value !is ExportState.Exporting &&
            _exportState.value !is ExportState.Preparing &&
            _exportState.value !is ExportState.Saving
        ) {
            _exportState.value = ExportState.Idle
        }
    }

    fun release() {
        cancelInternal(updateStateToCancelled = false)
        scope.cancel()
    }

    /**
     * Media3 BitmapOverlay rendering all visible FastVid text layers at exact presentation time.
     * Reuses a bounded ARGB_8888 bitmap buffer for stability on low-RAM Android devices.
     */
    private class FastVidTextBitmapOverlay(
        private val renderer: TextOverlayRenderer,
        private val overlays: List<TextOverlayItem>,
        private val timelineOffsetMs: Long,
        fallbackWidth: Int,
        fallbackHeight: Int,
    ) : BitmapOverlay() {

        private var targetWidth: Int = fallbackWidth.coerceAtLeast(360)
        private var targetHeight: Int = fallbackHeight.coerceAtLeast(360)
        private var bufferBitmap: Bitmap? = null
        private var bufferCanvas: Canvas? = null

        override fun configure(videoSize: Size) {
            super.configure(videoSize)
            if (videoSize.width > 0 && videoSize.height > 0) {
                // Cap overlay canvas max edge at 1920px to keep RAM safe on 4K sources while
                // keeping full normalized positioning (0..1) and sharp text quality.
                val maxEdge = max(videoSize.width, videoSize.height)
                val scale = if (maxEdge > 1920) 1920f / maxEdge.toFloat() else 1f
                targetWidth = (videoSize.width * scale).roundToInt().coerceAtLeast(64)
                targetHeight = (videoSize.height * scale).roundToInt().coerceAtLeast(64)
                bufferBitmap?.recycle()
                bufferBitmap = null
                bufferCanvas = null
            }
        }

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            var bmp = bufferBitmap
            var canvas = bufferCanvas
            if (bmp == null || bmp.isRecycled || bmp.width != targetWidth || bmp.height != targetHeight) {
                bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                canvas = Canvas(bmp)
                bufferBitmap = bmp
                bufferCanvas = canvas
            }

            canvas!!.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val timelineMs = timelineOffsetMs + (presentationTimeUs.coerceAtLeast(0L) / 1_000L)
            renderer.drawOverlays(
                canvas = canvas,
                width = targetWidth,
                height = targetHeight,
                overlays = overlays,
                timelinePositionMs = timelineMs,
                selectedId = null,
            )
            return bmp
        }

        override fun release() {
            super.release()
            bufferBitmap?.recycle()
            bufferBitmap = null
            bufferCanvas = null
        }
    }

    private fun cancelInternal(updateStateToCancelled: Boolean) {
        isExportCancelled = true
        stopProgressPolling()
        mainHandler.post {
            try {
                activeTransformer?.cancel()
            } catch (_: Exception) {
            }
            activeTransformer = null
            cleanupTempFile()
            if (updateStateToCancelled) {
                _exportState.value = ExportState.Cancelled
            }
        }
    }

    private fun startProgressPolling(transformer: Transformer) {
        stopProgressPolling()
        val holder = ProgressHolder()
        val runnable = object : Runnable {
            override fun run() {
                if (isExportCancelled || activeTransformer !== transformer) return
                try {
                    val state = transformer.getProgress(holder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val percent = holder.progress.coerceIn(0, 100)
                        _exportState.value = ExportState.Exporting(percent)
                    }
                    if (state != Transformer.PROGRESS_STATE_NOT_STARTED) {
                        mainHandler.postDelayed(this, 120L)
                    }
                } catch (_: Exception) {
                }
            }
        }
        progressRunnable = runnable
        mainHandler.postDelayed(runnable, 120L)
    }

    private fun stopProgressPolling() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
    }

    private fun publishToMediaStore(tempFile: File, displayName: String) {
        _exportState.value = ExportState.Saving
        scope.launch {
            val saveResult = withContext(Dispatchers.IO) {
                try {
                    if (!tempFile.exists() || tempFile.length() == 0L) {
                        return@withContext Result.failure<String>(
                            IllegalStateException("Exported file is empty or missing.")
                        )
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        saveWithMediaStorePending(tempFile, displayName)
                    } else {
                        saveLegacyMoviesFolder(tempFile, displayName)
                    }
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    cleanupTempFile()
                }
            }

            activeTransformer = null
            saveResult.fold(
                onSuccess = { outputUriString ->
                    _exportState.value = ExportState.Success(
                        fileName = displayName,
                        outputUri = outputUriString,
                    )
                },
                onFailure = { err ->
                    _exportState.value = ExportState.Error(
                        err.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: "Failed to save exported video to gallery."
                    )
                },
            )
        }
    }

    private fun saveWithMediaStorePending(tempFile: File, displayName: String): Result<String> {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(
                MediaStore.Video.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_MOVIES}/FastVid",
            )
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: return Result.failure(IllegalStateException("MediaStore declined creating output video."))

        return try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("Could not open output stream for MediaStore URI.")

            val doneValues = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
            Result.success(uri.toString())
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            Result.failure(e)
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacyMoviesFolder(tempFile: File, displayName: String): Result<String> {
        val moviesRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val fastVidDir = File(moviesRoot, "FastVid").apply { mkdirs() }
        val destination = File(fastVidDir, displayName)

        FileInputStream(tempFile).use { input ->
            FileOutputStream(destination).use { out ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        }

        MediaScannerConnection.scanFile(
            context,
            arrayOf(destination.absolutePath),
            arrayOf("video/mp4"),
            null,
        )
        return Result.success(Uri.fromFile(destination).toString())
    }

    private fun cleanupTempFile() {
        try {
            tempOutputFile?.let { file ->
                if (file.exists()) file.delete()
            }
        } catch (_: Exception) {
        }
        tempOutputFile = null
    }

    private fun formatExportError(exception: ExportException): String {
        val detail = exception.errorCodeName
        return when {
            exception.errorCode == ExportException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                exception.errorCode == ExportException.ERROR_CODE_IO_NO_PERMISSION ->
                "Source video could not be read. Please re-select the file."

            exception.errorCode == ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ||
                exception.errorCode == ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                "This device does not support the required video codec ($detail)."

            exception.errorCode == ExportException.ERROR_CODE_MUXING_FAILED ->
                "Failed to package MP4 output ($detail)."

            else -> exception.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Export failed ($detail)."
        }
    }
}
