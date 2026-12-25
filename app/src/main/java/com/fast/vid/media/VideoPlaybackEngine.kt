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
 * Multi-clip Media3 ExoPlayer engine backed by a native clipped playlist (`setMediaItems`).
 * Plays Clip A -> Clip B -> Clip C seamlessly with accurate project-wide millisecond timeline sync,
 * handles mixed resolutions, frame rates, and portrait/landscape orientations automatically.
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

    private var fallbackSourceUri: String = ""
    private var segments: List<VideoSegment> = emptyList()
    private var segmentRanges: List<TimelineEngine.SegmentRange> = emptyList()
    private var playlistSignature: String = ""
    private var isScrubbing: Boolean = false
    private var isTrimPreviewMode: Boolean = false
    private var trimPreviewUriString: String = ""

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

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncCurrentPositionFromPlayer()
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
     * Loads the full multi-clip playlist into ExoPlayer and seeks to [initialTimelinePositionMs].
     */
    fun loadMedia(
        fallbackUri: String,
        initialSegments: List<VideoSegment>,
        initialTimelinePositionMs: Long,
    ) {
        fallbackSourceUri = fallbackUri
        isTrimPreviewMode = false
        rebuildPlaylistIfNeeded(
            newSegments = initialSegments,
            targetTimelineMs = initialTimelinePositionMs,
            forceRebuild = true,
        )
    }

    /**
     * Synchronizes ExoPlayer's playlist with updated segments (after add, reorder, duplicate,
     * replace, delete, split, or trim). Only rebuilds when playlist structure actually changed.
     */
    fun updateSegments(
        newSegments: List<VideoSegment>,
        seekTimelinePositionMs: Long? = null,
    ) {
        val targetMs = seekTimelinePositionMs ?: _state.value.currentTimelinePositionMs
        isTrimPreviewMode = false
        rebuildPlaylistIfNeeded(
            newSegments = newSegments,
            targetTimelineMs = targetMs,
            forceRebuild = false,
        )
    }

    fun play() {
        val player = exoPlayer ?: return
        if (segments.isEmpty()) return
        if (isTrimPreviewMode) {
            isTrimPreviewMode = false
            rebuildPlaylistIfNeeded(segments, _state.value.currentTimelinePositionMs, forceRebuild = true)
        }

        val totalDuration = TimelineEngine.totalTimelineDurationMs(segments)
        if (totalDuration <= 0L) return

        if (_state.value.currentTimelinePositionMs >= totalDuration - 80L) {
            seekToTimelinePosition(0L, exact = true)
        }
        player.playWhenReady = true
    }

    fun pause() {
        exoPlayer?.playWhenReady = false
        stopPositionTracker()
        syncCurrentPositionFromPlayer()
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) pause() else play()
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
        if (isTrimPreviewMode) {
            isTrimPreviewMode = false
            rebuildPlaylistIfNeeded(segments, finalTimelinePositionMs, forceRebuild = true)
            return
        }
        exoPlayer?.setSeekParameters(SeekParameters.EXACT)
        seekToTimelinePosition(finalTimelinePositionMs, exact = true)
    }

    /**
     * Seeks accurately across the entire multi-clip project duration.
     */
    @OptIn(UnstableApi::class)
    fun seekToTimelinePosition(timelinePositionMs: Long, exact: Boolean = true) {
        val mapping = TimelineEngine.mapTimelineToSource(segments, timelinePositionMs) ?: return
        val player = exoPlayer
        if (player != null && !isTrimPreviewMode) {
            if (!isScrubbing) {
                player.setSeekParameters(if (exact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
            }
            val safeItemIdx = mapping.segmentIndex.coerceIn(0, (player.mediaItemCount - 1).coerceAtLeast(0))
            val offsetInClip = (mapping.sourcePositionMs - mapping.segment.startMs)
                .coerceIn(0L, mapping.segment.durationMs)
            player.seekTo(safeItemIdx, offsetInClip)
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
     * Previews an exact frame inside a clip while dragging its left/right trim handle.
     */
    @OptIn(UnstableApi::class)
    fun previewSourcePosition(
        updatedSegments: List<VideoSegment>,
        sourcePositionMs: Long,
        segmentIndex: Int,
    ) {
        segments = updatedSegments.sortedBy { it.orderIndex }
        segmentRanges = TimelineEngine.buildSegmentRanges(segments)
        val segment = segments.getOrNull(segmentIndex) ?: return
        val clampedSource = sourcePositionMs.coerceIn(0L, segment.resolvedSourceDurationMs(sourcePositionMs))
        val uriString = segment.resolvedSourceUri(fallbackSourceUri)

        val player = exoPlayer
        if (player != null) {
            player.playWhenReady = false
            if (!isTrimPreviewMode || trimPreviewUriString != uriString) {
                isTrimPreviewMode = true
                trimPreviewUriString = uriString
                // Load unclipped item for responsive frame-scrubbing past previous trim bounds.
                player.setMediaItem(MediaItem.fromUri(Uri.parse(uriString)))
                player.prepare()
            }
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            player.seekTo(clampedSource)
        }

        val timelineMs = TimelineEngine.mapSourceToTimeline(segments, segmentIndex, clampedSource)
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
        playlistSignature = ""
        scope.cancel()
    }

    private fun rebuildPlaylistIfNeeded(
        newSegments: List<VideoSegment>,
        targetTimelineMs: Long,
        forceRebuild: Boolean,
    ) {
        val sorted = newSegments.sortedBy { it.orderIndex }
        segments = sorted
        segmentRanges = TimelineEngine.buildSegmentRanges(sorted)

        val signature = sorted.joinToString("|") { seg ->
            "${seg.resolvedSourceUri(fallbackSourceUri)}:${seg.startMs}:${seg.endMs}"
        }
        val player = getOrCreatePlayer()
        val totalDuration = TimelineEngine.totalTimelineDurationMs(sorted)
        val clampedTarget = TimelineEngine.clampPlayhead(targetTimelineMs, totalDuration)
        val mapping = TimelineEngine.mapTimelineToSource(sorted, clampedTarget)

        if (forceRebuild || signature != playlistSignature) {
            playlistSignature = signature
            if (sorted.isNotEmpty()) {
                val mediaItems = sorted.map { seg ->
                    val clipping = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(seg.startMs.coerceAtLeast(0L))
                        .setEndPositionMs(seg.endMs.coerceAtLeast(seg.startMs + 100L))
                        .build()
                    MediaItem.Builder()
                        .setMediaId(seg.id)
                        .setUri(Uri.parse(seg.resolvedSourceUri(fallbackSourceUri)))
                        .setClippingConfiguration(clipping)
                        .build()
                }
                val startIdx = mapping?.segmentIndex?.coerceIn(0, mediaItems.lastIndex) ?: 0
                val startOffset = mapping?.let { (it.sourcePositionMs - it.segment.startMs).coerceAtLeast(0L) } ?: 0L
                val wasPlaying = player.isPlaying
                _state.update { it.copy(errorMessage = null, isBuffering = true) }
                player.setMediaItems(mediaItems, startIdx, startOffset)
                player.prepare()
                player.playWhenReady = wasPlaying
            } else {
                player.clearMediaItems()
            }
        } else if (mapping != null) {
            val safeIdx = mapping.segmentIndex.coerceIn(0, (player.mediaItemCount - 1).coerceAtLeast(0))
            val offsetInClip = (mapping.sourcePositionMs - mapping.segment.startMs).coerceAtLeast(0L)
            player.seekTo(safeIdx, offsetInClip)
        }

        if (mapping != null) {
            _state.update {
                it.copy(
                    currentTimelinePositionMs = mapping.timelinePositionMs,
                    currentSourcePositionMs = mapping.sourcePositionMs,
                    activeSegmentIndex = mapping.segmentIndex,
                )
            }
        }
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
        if (segmentRanges.isEmpty() || isScrubbing || isTrimPreviewMode) return

        val itemIdx = player.currentMediaItemIndex.coerceIn(0, segmentRanges.lastIndex)
        val range = segmentRanges[itemIdx]
        // ExoPlayer reports currentPosition relative to the clipped MediaItem starting at 0.
        val posInClipMs = player.currentPosition.coerceIn(0L, range.durationMs)
        val timelineMs = range.timelineStartMs + posInClipMs
        val sourceMs = range.segment.startMs + posInClipMs

        _state.update {
            it.copy(
                activeSegmentIndex = itemIdx,
                currentSourcePositionMs = sourceMs,
                currentTimelinePositionMs = timelineMs,
            )
        }
    }

    private fun handleReachedEnd() {
        val player = exoPlayer ?: return
        player.playWhenReady = false
        stopPositionTracker()
        val total = TimelineEngine.totalTimelineDurationMs(segments)
        val lastIdx = segments.lastIndex.coerceAtLeast(0)
        val lastEnd = segments.lastOrNull()?.endMs ?: 0L
        _state.update {
            it.copy(
                isPlaying = false,
                currentTimelinePositionMs = total,
                currentSourcePositionMs = lastEnd,
                activeSegmentIndex = lastIdx,
            )
        }
    }
}
