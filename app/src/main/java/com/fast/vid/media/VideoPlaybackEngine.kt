package com.fast.vid.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Wraps AndroidX Media3 ExoPlayer with accurate segment/trim playback, hardware decoding,
 * lifecycle safety, and zero memory leaks.
 */
class VideoPlaybackEngine(private val context: Context) {

    data class PlaybackState(
        val isReady: Boolean = false,
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        val currentTimelinePositionMs: Long = 0L,
        val currentSourcePositionMs: Long = 0L,
        val activeSegmentIndex: Int = 0,
        val videoAspectRatio: Float = 16f / 9f,
        val errorMessage: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var positionJob: Job? = null
    private var exoPlayer: ExoPlayer? = null

    private var loadedUri: String? = null
    private var segments: List<VideoSegment> = emptyList()
    private var activeSegmentIndex: Int = 0
    private var isScrubbing: Boolean = false

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> _state.update { it.copy(isBuffering = true) }
                Player.STATE_READY -> _state.update {
                    it.copy(isReady = true, isBuffering = false, errorMessage = null)
                }
                Player.STATE_ENDED -> handleReachedEnd()
                Player.STATE_IDLE -> _state.update { it.copy(isBuffering = false) }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startPositionTracker()
            } else {
                stopPositionTracker()
                syncCurrentPositionFromPlayer()
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
                if (ratio.isFinite() && ratio > 0f) {
                    _state.update { it.copy(videoAspectRatio = ratio) }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopPositionTracker()
            val message = error.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Codec or media source error (${error.errorCodeName})."
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    isReady = false,
                    errorMessage = message,
                )
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun getOrCreatePlayer(): ExoPlayer {
        val existing = exoPlayer
        if (existing != null) return existing

        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekParameters(SeekParameters.EXACT)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(playerListener)
                exoPlayer = this
            }
    }

    /**
     * Loads a source video URI and aligns ExoPlayer with the current segments & playhead position.
     */
    fun loadMedia(
        uriString: String,
        initialSegments: List<VideoSegment>,
        initialTimelinePositionMs: Long,
    ) {
        segments = initialSegments.sortedBy { it.orderIndex }
        val player = getOrCreatePlayer()

        if (loadedUri != uriString) {
            loadedUri = uriString
            _state.update { it.copy(errorMessage = null, isBuffering = true, isReady = false) }
            val mediaItem = MediaItem.fromUri(Uri.parse(uriString))
            player.setMediaItem(mediaItem)
            player.prepare()
            player.playWhenReady = false
        }

        seekToTimelinePosition(initialTimelinePositionMs, exact = true)
    }

    /**
     * Updates segment ranges non-destructively (after trim, split, or clip delete) and keeps
     * playback position synchronized.
     */
    fun updateSegments(
        newSegments: List<VideoSegment>,
        seekTimelinePositionMs: Long? = null,
    ) {
        segments = newSegments.sortedBy { it.orderIndex }
        val targetTimelineMs = seekTimelinePositionMs ?: _state.value.currentTimelinePositionMs
        val clamped = TimelineEngine.clampPlayhead(
            targetTimelineMs,
            TimelineEngine.totalTimelineDurationMs(segments),
        )
        val mapping = TimelineEngine.mapTimelineToSource(segments, clamped)
        if (mapping != null) {
            activeSegmentIndex = mapping.segmentIndex
            _state.update {
                it.copy(
                    currentTimelinePositionMs = mapping.timelinePositionMs,
                    currentSourcePositionMs = mapping.sourcePositionMs,
                    activeSegmentIndex = mapping.segmentIndex,
                )
            }
            if (seekTimelinePositionMs != null) {
                exoPlayer?.seekTo(mapping.sourcePositionMs)
            }
        }
    }

    fun play() {
        val player = exoPlayer ?: return
        if (segments.isEmpty()) return

        val totalDuration = TimelineEngine.totalTimelineDurationMs(segments)
        if (totalDuration <= 0L) return

        // If at the end of the trimmed timeline, restart from timeline 0.
        if (_state.value.currentTimelinePositionMs >= totalDuration - 80L) {
            seekToTimelinePosition(0L, exact = true)
        } else {
            val mapping = TimelineEngine.mapTimelineToSource(
                segments,
                _state.value.currentTimelinePositionMs,
            )
            if (mapping != null) {
                activeSegmentIndex = mapping.segmentIndex
                player.seekTo(mapping.sourcePositionMs)
            }
        }
        player.playWhenReady = true
    }

    fun pause() {
        exoPlayer?.playWhenReady = false
        stopPositionTracker()
        syncCurrentPositionFromPlayer()
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    @OptIn(UnstableApi::class)
    fun beginScrubbing() {
        isScrubbing = true
        pause()
        exoPlayer?.setSeekParameters(SeekParameters.CLOSEST_SYNC)
    }

    @OptIn(UnstableApi::class)
    fun endScrubbing(finalTimelinePositionMs: Long) {
        isScrubbing = false
        exoPlayer?.setSeekParameters(SeekParameters.EXACT)
        seekToTimelinePosition(finalTimelinePositionMs, exact = true)
    }

    /**
     * Seeks to an exact millisecond coordinate on the unified timeline and maps it to source video time.
     */
    @OptIn(UnstableApi::class)
    fun seekToTimelinePosition(timelinePositionMs: Long, exact: Boolean = true) {
        val mapping = TimelineEngine.mapTimelineToSource(segments, timelinePositionMs) ?: return
        activeSegmentIndex = mapping.segmentIndex
        val player = exoPlayer
        if (player != null) {
            if (!isScrubbing) {
                player.setSeekParameters(if (exact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
            }
            player.seekTo(mapping.sourcePositionMs)
        }
        _state.update {
            it.copy(
                currentTimelinePositionMs = mapping.timelinePositionMs,
                currentSourcePositionMs = mapping.sourcePositionMs,
                activeSegmentIndex = mapping.segmentIndex,
            )
        }
    }

    /**
     * Seeks directly to a source video timestamp (used while dragging left/right trim handles).
     */
    @OptIn(UnstableApi::class)
    fun previewSourcePosition(sourcePositionMs: Long, segmentIndex: Int) {
        val segment = segments.getOrNull(segmentIndex) ?: return
        val clampedSource = sourcePositionMs.coerceIn(segment.startMs, segment.endMs)
        activeSegmentIndex = segmentIndex
        val timelineMs = TimelineEngine.mapSourceToTimeline(segments, segmentIndex, clampedSource)
        exoPlayer?.let {
            it.playWhenReady = false
            it.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            it.seekTo(clampedSource)
        }
        _state.update {
            it.copy(
                isPlaying = false,
                currentSourcePositionMs = clampedSource,
                currentTimelinePositionMs = timelineMs,
                activeSegmentIndex = segmentIndex,
            )
        }
    }

    fun seekByDelta(deltaMs: Long) {
        val total = TimelineEngine.totalTimelineDurationMs(segments)
        val next = TimelineEngine.clampPlayhead(_state.value.currentTimelinePositionMs + deltaMs, total)
        seekToTimelinePosition(next, exact = true)
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun release() {
        stopPositionTracker()
        exoPlayer?.removeListener(playerListener)
        exoPlayer?.release()
        exoPlayer = null
        loadedUri = null
        scope.cancel()
    }

    private fun startPositionTracker() {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (isActive) {
                syncCurrentPositionFromPlayer()
                delay(33L)
            }
        }
    }

    private fun stopPositionTracker() {
        positionJob?.cancel()
        positionJob = null
    }

    private fun syncCurrentPositionFromPlayer() {
        val player = exoPlayer ?: return
        if (segments.isEmpty() || isScrubbing) return

        val safeIndex = activeSegmentIndex.coerceIn(segments.indices)
        val activeSegment = segments[safeIndex]
        val sourcePos = player.currentPosition.coerceAtLeast(0L)

        // Enforce segment end boundaries seamlessly during playback.
        if (player.isPlaying && sourcePos >= activeSegment.endMs - 20L) {
            if (safeIndex < segments.lastIndex) {
                val nextIndex = safeIndex + 1
                val nextSegment = segments[nextIndex]
                activeSegmentIndex = nextIndex
                player.seekTo(nextSegment.startMs)
                val nextTimeline = TimelineEngine.mapSourceToTimeline(
                    segments,
                    nextIndex,
                    nextSegment.startMs,
                )
                _state.update {
                    it.copy(
                        activeSegmentIndex = nextIndex,
                        currentSourcePositionMs = nextSegment.startMs,
                        currentTimelinePositionMs = nextTimeline,
                    )
                }
                return
            } else {
                handleReachedEnd()
                return
            }
        }

        val clampedSource = sourcePos.coerceIn(activeSegment.startMs, activeSegment.endMs)
        val timelineMs = TimelineEngine.mapSourceToTimeline(segments, safeIndex, clampedSource)
        _state.update {
            it.copy(
                currentSourcePositionMs = clampedSource,
                currentTimelinePositionMs = timelineMs,
                activeSegmentIndex = safeIndex,
            )
        }
    }

    private fun handleReachedEnd() {
        val player = exoPlayer ?: return
        player.playWhenReady = false
        stopPositionTracker()
        val total = TimelineEngine.totalTimelineDurationMs(segments)
        val lastIndex = segments.lastIndex.coerceAtLeast(0)
        val lastEnd = segments.lastOrNull()?.endMs ?: 0L
        activeSegmentIndex = lastIndex
        _state.update {
            it.copy(
                isPlaying = false,
                currentTimelinePositionMs = total,
                currentSourcePositionMs = lastEnd,
                activeSegmentIndex = lastIndex,
            )
        }
    }
}
