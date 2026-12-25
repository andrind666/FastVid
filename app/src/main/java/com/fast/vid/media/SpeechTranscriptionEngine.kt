package com.fast.vid.media

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.fast.vid.engine.SubtitleParser
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TranscriptionState
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.InputStreamReader
import kotlin.coroutines.resume

/**
 * Real speech recognition engine for Automatic Subtitles and Automatic Lyrics.
 * Prioritizes Android on-device offline SpeechRecognizer when available, never uses paid APIs,
 * and never invents fake subtitles when recognition fails.
 */
class SpeechTranscriptionEngine(private val context: Context) {

    private val audioExtractor = VideoAudioExtractor(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeJob: Job? = null
    private var activeRecognizer: SpeechRecognizer? = null
    private var isLiveListening = false
    private var liveSessionLines = mutableListOf<SubtitleParser.TimedLine>()
    private var livePhraseStartMs = 0L
    private var liveLanguageTag = "id-ID"
    private var liveMode = TextOverlayKind.SUBTITLE
    private var livePositionProvider: () -> Long = { 0L }
    private var liveOnComplete: (List<SubtitleParser.TimedLine>) -> Unit = {}

    private val _state = MutableStateFlow<TranscriptionState>(TranscriptionState.Idle)
    val state: StateFlow<TranscriptionState> = _state.asStateFlow()

    val isOnDeviceAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    val isRecognitionServiceAvailable: Boolean
        get() = isOnDeviceAvailable || SpeechRecognizer.isRecognitionAvailable(context)

    val supportsDirectVideoAudio: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * Transcribes the video's real audio track into timestamped subtitle or lyric lines.
     * On API 33+, feeds decoded 16kHz mono PCM directly via ParcelFileDescriptor pipe.
     */
    fun transcribeVideoAudio(
        uriString: String,
        segments: List<VideoSegment>,
        languageTag: String,
        mode: TextOverlayKind,
        onGenerated: (List<SubtitleParser.TimedLine>) -> Unit,
    ) {
        cancel()

        if (!isRecognitionServiceAvailable) {
            _state.value = TranscriptionState.Error(
                "No speech recognition service is installed on this device. Try importing an SRT/LRC file."
            )
            return
        }

        if (!supportsDirectVideoAudio) {
            _state.value = TranscriptionState.Error(
                "Direct video audio piping requires Android 13+. Use Live Sync Capture (Mic) or import an SRT/LRC file."
            )
            return
        }

        activeJob = scope.launch {
            _state.value = TranscriptionState.ExtractingAudio

            val hasAudio = if (segments.isEmpty()) {
                audioExtractor.hasAudioTrack(uriString)
            } else {
                segments.any { audioExtractor.hasAudioTrack(it.resolvedSourceUri(uriString)) }
            }
            if (!hasAudio) {
                _state.value = TranscriptionState.Error("No clips contain an audio track.")
                return@launch
            }

            val extractionResult = audioExtractor.extractPcmChunks(
                fallbackUriString = uriString,
                segments = segments,
            )
            val chunks = extractionResult.getOrElse { err ->
                _state.value = TranscriptionState.Error(
                    err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Failed to decode audio from video."
                )
                return@launch
            }

            if (chunks.isEmpty()) {
                audioExtractor.cleanupChunks(chunks)
                _state.value = TranscriptionState.Error(
                    "No audible speech detected in the video audio track."
                )
                return@launch
            }

            val allLines = mutableListOf<SubtitleParser.TimedLine>()
            var lastErrorCode: Int? = null

            try {
                chunks.forEachIndexed { idx, chunk ->
                    _state.value = TranscriptionState.Recognizing(
                        progressPercent = ((idx.toFloat() / chunks.size.toFloat()) * 100f).toInt().coerceIn(0, 99)
                    )
                    val chunkResult = recognizePcmChunk(chunk, languageTag)
                    chunkResult.fold(
                        onSuccess = { transcript ->
                            if (transcript.isNotBlank()) {
                                allLines.addAll(
                                    SubtitleParser.segmentRecognizedTranscript(
                                        transcript = transcript,
                                        chunkStartMs = chunk.timelineStartMs,
                                        chunkEndMs = chunk.timelineEndMs,
                                        mode = mode,
                                    )
                                )
                            }
                        },
                        onFailure = { err ->
                            lastErrorCode = (err as? RecognitionFailure)?.code
                        },
                    )
                }
            } finally {
                audioExtractor.cleanupChunks(chunks)
            }

            if (allLines.isEmpty()) {
                val errorText = when (lastErrorCode) {
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Network connection required for speech recognition on this device."
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        "Selected language pack is not installed on this device. Try downloading it in system settings or switch language."
                    else ->
                        "No speech or lyrics could be recognized. Try clearer audio, Live Sync Capture (Mic), or import an SRT/LRC file."
                }
                _state.value = TranscriptionState.Error(errorText)
            } else {
                _state.value = TranscriptionState.Success(count = allLines.size, mode = mode)
                onGenerated(allLines)
            }
        }
    }

    /**
     * Real-time fallback mode: listens via microphone while the video plays, tagging every
     * recognized phrase with the actual ExoPlayer timeline timestamp.
     */
    fun startLiveSyncCapture(
        languageTag: String,
        mode: TextOverlayKind,
        positionProvider: () -> Long,
        onComplete: (List<SubtitleParser.TimedLine>) -> Unit,
    ) {
        cancel()
        if (!isRecognitionServiceAvailable) {
            _state.value = TranscriptionState.Error(
                "No speech recognition service is available on this device."
            )
            return
        }
        isLiveListening = true
        liveSessionLines.clear()
        liveLanguageTag = languageTag
        liveMode = mode
        livePositionProvider = positionProvider
        liveOnComplete = onComplete
        _state.value = TranscriptionState.ListeningLive(partialText = "", capturedCount = 0)
        startNextLiveUtterance()
    }

    fun stopLiveSyncCapture() {
        if (!isLiveListening) return
        isLiveListening = false
        destroyRecognizer()
        val captured = liveSessionLines.toList()
        if (captured.isEmpty()) {
            _state.value = TranscriptionState.Error(
                "No speech or lyrics were captured during listening."
            )
        } else {
            _state.value = TranscriptionState.Success(count = captured.size, mode = liveMode)
            liveOnComplete(captured)
        }
    }

    /**
     * Imports a real .srt or .lrc file via SAF and parses it into timed lines offline.
     */
    suspend fun importSubtitleFile(
        uri: Uri,
        totalDurationMs: Long,
        mode: TextOverlayKind,
    ): Result<List<SubtitleParser.TimedLine>> = withContext(Dispatchers.IO) {
        try {
            val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected file."))

            val lines = SubtitleParser.parseAuto(content, totalDurationMs)
            if (lines.isEmpty()) {
                Result.failure(IllegalArgumentException("No valid SRT or LRC timestamps found in this file."))
            } else {
                _state.value = TranscriptionState.Success(count = lines.size, mode = mode)
                Result.success(lines)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun resetState() {
        if (_state.value !is TranscriptionState.ExtractingAudio &&
            _state.value !is TranscriptionState.Recognizing &&
            _state.value !is TranscriptionState.ListeningLive
        ) {
            _state.value = TranscriptionState.Idle
        }
    }

    fun cancel() {
        isLiveListening = false
        activeJob?.cancel()
        activeJob = null
        destroyRecognizer()
        _state.value = TranscriptionState.Idle
    }

    fun release() {
        cancel()
        scope.cancel()
    }

    private fun startNextLiveUtterance() {
        if (!isLiveListening) return
        mainHandler.post {
            if (!isLiveListening) return@post
            destroyRecognizer()
            val recognizer = createPreferredRecognizer()
            activeRecognizer = recognizer
            livePhraseStartMs = livePositionProvider()

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    livePhraseStartMs = livePositionProvider()
                }
                override fun onBeginningOfSpeech() {
                    livePhraseStartMs = livePositionProvider()
                }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (isLiveListening && partial.isNotBlank()) {
                        _state.value = TranscriptionState.ListeningLive(
                            partialText = partial,
                            capturedCount = liveSessionLines.size,
                        )
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    val endMs = livePositionProvider().coerceAtLeast(livePhraseStartMs + 800L)
                    if (text.isNotBlank()) {
                        liveSessionLines.addAll(
                            SubtitleParser.segmentRecognizedTranscript(
                                transcript = text,
                                chunkStartMs = livePhraseStartMs,
                                chunkEndMs = endMs,
                                mode = liveMode,
                            )
                        )
                        _state.value = TranscriptionState.ListeningLive(
                            partialText = text,
                            capturedCount = liveSessionLines.size,
                        )
                    }
                    if (isLiveListening) {
                        mainHandler.postDelayed({ startNextLiveUtterance() }, 180L)
                    }
                }

                override fun onError(error: Int) {
                    if (!isLiveListening) return
                    if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        mainHandler.postDelayed({ startNextLiveUtterance() }, 250L)
                    } else {
                        isLiveListening = false
                        destroyRecognizer()
                        val captured = liveSessionLines.toList()
                        if (captured.isNotEmpty()) {
                            _state.value = TranscriptionState.Success(count = captured.size, mode = liveMode)
                            liveOnComplete(captured)
                        } else {
                            _state.value = TranscriptionState.Error(mapRecognizerError(error))
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, liveLanguageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, isOnDeviceAvailable)
            }
            try {
                recognizer.startListening(intent)
            } catch (e: Exception) {
                isLiveListening = false
                destroyRecognizer()
                _state.value = TranscriptionState.Error(
                    e.localizedMessage ?: "Failed to start microphone recognition."
                )
            }
        }
    }

    private suspend fun recognizePcmChunk(
        chunk: VideoAudioExtractor.AudioChunk,
        languageTag: String,
    ): Result<String> = suspendCancellableCoroutine { continuation ->
        mainHandler.post {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                continuation.resume(Result.failure(UnsupportedOperationException("API 33+ required")))
                return@post
            }

            destroyRecognizer()
            val recognizer = createPreferredRecognizer()
            activeRecognizer = recognizer

            val pipe = try {
                ParcelFileDescriptor.createPipe()
            } catch (e: Exception) {
                continuation.resume(Result.failure(e))
                return@post
            }
            val readFd = pipe[0]
            val writeFd = pipe[1]

            // Stream PCM bytes into the write end of the pipe on IO thread.
            val writerJob = scope.launch(Dispatchers.IO) {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { out ->
                        FileInputStream(chunk.file).use { input ->
                            input.copyTo(out, bufferSize = 8 * 1024)
                        }
                    }
                } catch (_: Exception) {
                    try {
                        writeFd.close()
                    } catch (_: Exception) {
                    }
                }
            }

            var resumed = false
            fun finish(result: Result<String>) {
                if (!resumed) {
                    resumed = true
                    writerJob.cancel()
                    try {
                        readFd.close()
                    } catch (_: Exception) {
                    }
                    destroyRecognizer()
                    continuation.resume(result)
                }
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onResults(results: Bundle?) {
                    val best = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    finish(Result.success(best))
                }

                override fun onError(error: Int) {
                    if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        finish(Result.success(""))
                    } else {
                        finish(Result.failure(RecognitionFailure(error, mapRecognizerError(error))))
                    }
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, isOnDeviceAvailable)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(
                    RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                    VideoAudioExtractor.TARGET_SAMPLE_RATE,
                )
            }

            continuation.invokeOnCancellation {
                writerJob.cancel()
                mainHandler.post {
                    try {
                        readFd.close()
                    } catch (_: Exception) {
                    }
                    destroyRecognizer()
                }
            }

            try {
                recognizer.startListening(intent)
            } catch (e: Exception) {
                finish(Result.failure(e))
            }
        }
    }

    private fun createPreferredRecognizer(): SpeechRecognizer {
        return if (isOnDeviceAvailable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
    }

    private fun destroyRecognizer() {
        try {
            activeRecognizer?.cancel()
            activeRecognizer?.destroy()
        } catch (_: Exception) {
        }
        activeRecognizer = null
    }

    private fun mapRecognizerError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Network required for speech recognition on this device."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Microphone permission is required."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "Selected language is unavailable on this device."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
            "Speech recognition engine is busy. Please try again."
        else -> "Speech recognition failed (code $code)."
    }

    private class RecognitionFailure(val code: Int, message: String) : Exception(message)
}
