package com.fast.vid.media

import android.content.ContentValues
import android.content.Context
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.fast.vid.model.ExportState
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

/**
 * Exports trimmed and split clips to MP4 (H.264/AAC where supported) using AndroidX Media3 Transformer.
 * Writes to an internal temporary file first and publishes to MediaStore only on success so
 * cancelled or failed exports never leave corrupt files in the user's gallery.
 */
@OptIn(UnstableApi::class)
class ExportEngine(private val context: Context) {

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
    ) {
        if (segments.isEmpty()) {
            _exportState.value = ExportState.Error("No clips to export.")
            return
        }

        // Cancel any lingering export cleanly before starting a new one.
        cancelInternal(updateStateToCancelled = false)
        isExportCancelled = false
        _exportState.value = ExportState.Preparing

        val sortedSegments = segments.sortedBy { it.orderIndex }
        val exportTimestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outputFileName = "FastVid_Export_${exportTimestamp}.mp4"

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val tempFile = File(exportDir, outputFileName)
        if (tempFile.exists()) tempFile.delete()
        tempOutputFile = tempFile

        mainHandler.post {
            try {
                val sourceUri = Uri.parse(sourceUriString)
                val editedItems = sortedSegments.map { segment ->
                    val clipping = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(segment.startMs.coerceAtLeast(0L))
                        .setEndPositionMs(segment.endMs.coerceAtLeast(segment.startMs + 100L))
                        .build()

                    val mediaItem = MediaItem.Builder()
                        .setUri(sourceUri)
                        .setClippingConfiguration(clipping)
                        .build()

                    EditedMediaItem.Builder(mediaItem).build()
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
                    // Transformer may already have finished or cancelled.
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
