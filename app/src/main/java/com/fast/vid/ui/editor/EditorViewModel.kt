package com.fast.vid.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.ExoPlayer
import com.fast.vid.data.ProjectRepository
import com.fast.vid.engine.SplitEngine
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.engine.TrimEngine
import com.fast.vid.media.ExportEngine
import com.fast.vid.media.VideoImportManager
import com.fast.vid.media.VideoMetadataManager
import com.fast.vid.media.VideoPlaybackEngine
import com.fast.vid.model.EditorTool
import com.fast.vid.model.ExportState
import com.fast.vid.model.VideoProject
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorUiState(
    val isLoading: Boolean = true,
    val project: VideoProject? = null,
    val activeTool: EditorTool = EditorTool.SELECT,
    val selectedSegmentIndex: Int = 0,
    val zoom: Float = TimelineEngine.DEFAULT_ZOOM,
    val isSourceMissing: Boolean = false,
    val showExportDialog: Boolean = false,
    val showRenameDialog: Boolean = false,
    val thumbnails: Map<Long, Bitmap> = emptyMap(),
    val statusMessage: String? = null,
    val playbackState: VideoPlaybackEngine.PlaybackState = VideoPlaybackEngine.PlaybackState(),
    val exportState: ExportState = ExportState.Idle,
) {
    val segments: List<VideoSegment>
        get() = project?.segments.orEmpty()

    val selectedSegment: VideoSegment?
        get() = segments.getOrNull(selectedSegmentIndex)

    val totalTimelineDurationMs: Long
        get() = TimelineEngine.totalTimelineDurationMs(segments)

    val canSplitAtPlayhead: Boolean
        get() = SplitEngine.canSplitAt(segments, playbackState.currentTimelinePositionMs)
}

class EditorViewModel(
    private val projectId: Long,
    private val repository: ProjectRepository,
    private val importManager: VideoImportManager,
    private val metadataManager: VideoMetadataManager,
    private val playbackEngine: VideoPlaybackEngine,
    private val exportEngine: ExportEngine,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    val exoPlayer: ExoPlayer?
        get() = if (_uiState.value.isSourceMissing || _uiState.value.project == null) {
            null
        } else {
            playbackEngine.getOrCreatePlayer()
        }

    init {
        observePlaybackAndExport()
        loadProject()
    }

    private fun observePlaybackAndExport() {
        viewModelScope.launch {
            playbackEngine.state.collect { pState ->
                _uiState.update { current ->
                    val nextSelected = if (current.playbackState.isPlaying) {
                        pState.activeSegmentIndex.coerceIn(0, (current.segments.size - 1).coerceAtLeast(0))
                    } else {
                        current.selectedSegmentIndex.coerceIn(0, (current.segments.size - 1).coerceAtLeast(0))
                    }
                    current.copy(
                        playbackState = pState,
                        selectedSegmentIndex = nextSelected,
                    )
                }
            }
        }
        viewModelScope.launch {
            exportEngine.exportState.collect { eState ->
                _uiState.update { it.copy(exportState = eState) }
            }
        }
    }

    private fun loadProject() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val loaded = repository.getProjectById(projectId)
            if (loaded == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = "Project not found.",
                    )
                }
                return@launch
            }

            val accessible = importManager.isUriAccessible(loaded.sourceUri)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    project = loaded,
                    isSourceMissing = !accessible,
                    selectedSegmentIndex = TimelineEngine.segmentIndexAtPlayhead(
                        loaded.segments,
                        loaded.playheadMs,
                    ),
                )
            }

            if (accessible) {
                playbackEngine.loadMedia(
                    uriString = loaded.sourceUri,
                    initialSegments = loaded.segments,
                    initialTimelinePositionMs = loaded.playheadMs,
                )
            }
        }
    }

    fun selectTool(tool: EditorTool) {
        if (tool == EditorTool.EXPORT) {
            openExportDialog()
            return
        }
        _uiState.update { it.copy(activeTool = tool) }
    }

    fun selectSegment(index: Int) {
        val current = _uiState.value
        val ranges = TimelineEngine.buildSegmentRanges(current.segments)
        val range = ranges.getOrNull(index) ?: return
        _uiState.update { it.copy(selectedSegmentIndex = index) }

        // If playhead is outside the newly tapped segment, move playhead to segment start for clear editing.
        val playhead = current.playbackState.currentTimelinePositionMs
        if (playhead < range.timelineStartMs || playhead >= range.timelineEndMs) {
            playbackEngine.seekToTimelinePosition(range.timelineStartMs, exact = true)
        }
    }

    fun togglePlayPause() {
        if (_uiState.value.isSourceMissing) return
        playbackEngine.togglePlayPause()
    }

    fun pausePlayback() {
        playbackEngine.pause()
        persistCurrentPlayhead()
    }

    fun seekByDelta(deltaMs: Long) {
        if (_uiState.value.isSourceMissing) return
        playbackEngine.seekByDelta(deltaMs)
    }

    fun beginScrubbing() {
        if (_uiState.value.isSourceMissing) return
        playbackEngine.beginScrubbing()
    }

    fun scrubToTimelinePosition(timelineMs: Long) {
        if (_uiState.value.isSourceMissing) return
        playbackEngine.seekToTimelinePosition(timelineMs, exact = false)
    }

    fun endScrubbing(finalTimelineMs: Long) {
        if (_uiState.value.isSourceMissing) return
        playbackEngine.endScrubbing(finalTimelineMs)
        val activeSeg = TimelineEngine.segmentIndexAtPlayhead(_uiState.value.segments, finalTimelineMs)
        _uiState.update { it.copy(selectedSegmentIndex = activeSeg) }
        persistCurrentPlayhead()
    }

    fun zoomIn() {
        _uiState.update { it.copy(zoom = TimelineEngine.zoomIn(it.zoom)) }
    }

    fun zoomOut() {
        _uiState.update { it.copy(zoom = TimelineEngine.zoomOut(it.zoom)) }
    }

    fun trimSegmentStart(segmentIndex: Int, deltaMs: Long) {
        val project = _uiState.value.project ?: return
        val result = TrimEngine.trimSegmentStart(
            segments = project.segments,
            segmentIndex = segmentIndex,
            deltaMs = deltaMs,
            sourceDurationMs = project.originalDurationMs,
        )
        if (result is TrimEngine.TrimResult.Success) {
            val updatedProject = project.copy(
                segments = result.segments,
                trimStartMs = result.trimStartMs,
                trimEndMs = result.trimEndMs,
            )
            val newStartMs = result.segments.getOrNull(segmentIndex)?.startMs ?: 0L
            _uiState.update { it.copy(project = updatedProject) }
            playbackEngine.updateSegments(result.segments)
            playbackEngine.previewSourcePosition(newStartMs, segmentIndex)
        }
    }

    fun trimSegmentEnd(segmentIndex: Int, deltaMs: Long) {
        val project = _uiState.value.project ?: return
        val result = TrimEngine.trimSegmentEnd(
            segments = project.segments,
            segmentIndex = segmentIndex,
            deltaMs = deltaMs,
            sourceDurationMs = project.originalDurationMs,
        )
        if (result is TrimEngine.TrimResult.Success) {
            val updatedProject = project.copy(
                segments = result.segments,
                trimStartMs = result.trimStartMs,
                trimEndMs = result.trimEndMs,
            )
            val newEndMs = result.segments.getOrNull(segmentIndex)?.endMs ?: 0L
            _uiState.update { it.copy(project = updatedProject) }
            playbackEngine.updateSegments(result.segments)
            playbackEngine.previewSourcePosition(newEndMs, segmentIndex)
        }
    }

    fun finishTrimDrag() {
        val project = _uiState.value.project ?: return
        val finalTimelineMs = _uiState.value.playbackState.currentTimelinePositionMs
        playbackEngine.endScrubbing(finalTimelineMs)
        persistProject(project.copy(playheadMs = finalTimelineMs))
    }

    fun resetTrim() {
        val project = _uiState.value.project ?: return
        val restored = TrimEngine.resetToFullRange(
            sourceDurationMs = project.originalDurationMs,
            existingSegmentId = project.segments.firstOrNull()?.id,
        )
        val updated = project.copy(
            segments = restored,
            trimStartMs = 0L,
            trimEndMs = project.originalDurationMs,
            playheadMs = 0L,
        )
        _uiState.update {
            it.copy(
                project = updated,
                selectedSegmentIndex = 0,
                statusMessage = "Trim reset to full video.",
            )
        }
        playbackEngine.updateSegments(restored, seekTimelinePositionMs = 0L)
        persistProject(updated)
    }

    fun splitAtPlayhead() {
        val state = _uiState.value
        val project = state.project ?: return
        playbackEngine.pause()

        val playheadMs = state.playbackState.currentTimelinePositionMs
        when (val result = SplitEngine.splitAtTimelinePosition(project.segments, playheadMs)) {
            is SplitEngine.SplitResult.Success -> {
                val updated = project.copy(
                    segments = result.segments,
                    playheadMs = playheadMs,
                )
                _uiState.update {
                    it.copy(
                        project = updated,
                        selectedSegmentIndex = result.createdRightSegmentIndex,
                        statusMessage = "Clip split into ${result.segments.size} segments.",
                    )
                }
                playbackEngine.updateSegments(result.segments, seekTimelinePositionMs = playheadMs)
                persistProject(updated)
            }

            is SplitEngine.SplitResult.Error -> {
                _uiState.update { it.copy(statusMessage = result.reason) }
            }
        }
    }

    fun deleteSelectedSegment() {
        val state = _uiState.value
        val project = state.project ?: return
        playbackEngine.pause()

        when (val result = SplitEngine.deleteSegment(project.segments, state.selectedSegmentIndex)) {
            is SplitEngine.DeleteResult.Success -> {
                val nextDuration = TimelineEngine.totalTimelineDurationMs(result.segments)
                val nextPlayhead = TimelineEngine.clampPlayhead(
                    state.playbackState.currentTimelinePositionMs,
                    nextDuration,
                )
                val updated = project.copy(
                    segments = result.segments,
                    trimStartMs = result.segments.minOf { it.startMs },
                    trimEndMs = result.segments.maxOf { it.endMs },
                    playheadMs = nextPlayhead,
                )
                _uiState.update {
                    it.copy(
                        project = updated,
                        selectedSegmentIndex = result.nextSelectedIndex,
                        statusMessage = "Clip removed.",
                    )
                }
                playbackEngine.updateSegments(result.segments, seekTimelinePositionMs = nextPlayhead)
                persistProject(updated)
            }

            is SplitEngine.DeleteResult.Error -> {
                _uiState.update { it.copy(statusMessage = result.reason) }
            }
        }
    }

    fun requestThumbnails(timestampsMs: List<Long>) {
        val state = _uiState.value
        val project = state.project ?: return
        if (state.isSourceMissing || timestampsMs.isEmpty()) return

        viewModelScope.launch {
            val loaded = metadataManager.loadTimelineThumbnails(
                uriString = project.sourceUri,
                timestampsMs = timestampsMs,
            )
            if (loaded.isNotEmpty()) {
                _uiState.update { current ->
                    current.copy(thumbnails = current.thumbnails + loaded)
                }
            }
        }
    }

    fun relinkSourceVideo(uri: Uri) {
        val project = _uiState.value.project ?: return
        viewModelScope.launch {
            importManager.persistReadPermission(uri)
            when (val result = metadataManager.readMetadataAndCover(uri)) {
                is VideoMetadataManager.MetadataResult.Success -> {
                    val meta = result.metadata
                    val validSegments = if (meta.durationMs >= project.trimEndMs && project.segments.isNotEmpty()) {
                        project.segments
                    } else {
                        TrimEngine.resetToFullRange(meta.durationMs)
                    }
                    val updated = project.copy(
                        sourceUri = meta.uriString,
                        thumbnailPath = result.thumbnailPath ?: project.thumbnailPath,
                        originalDurationMs = meta.durationMs,
                        width = meta.width,
                        height = meta.height,
                        rotationDegrees = meta.rotationDegrees,
                        frameRate = meta.frameRate,
                        mimeType = meta.mimeType,
                        segments = validSegments,
                        trimStartMs = validSegments.minOf { it.startMs },
                        trimEndMs = validSegments.maxOf { it.endMs },
                        playheadMs = 0L,
                    )
                    _uiState.update {
                        it.copy(
                            project = updated,
                            isSourceMissing = false,
                            thumbnails = emptyMap(),
                            selectedSegmentIndex = 0,
                        )
                    }
                    playbackEngine.loadMedia(meta.uriString, validSegments, 0L)
                    persistProject(updated)
                }

                is VideoMetadataManager.MetadataResult.Error -> {
                    _uiState.update { it.copy(statusMessage = result.message) }
                }
            }
        }
    }

    fun retryPlayback() {
        val project = _uiState.value.project ?: return
        playbackEngine.clearError()
        val accessible = importManager.isUriAccessible(project.sourceUri)
        if (!accessible) {
            _uiState.update { it.copy(isSourceMissing = true) }
            return
        }
        playbackEngine.loadMedia(
            uriString = project.sourceUri,
            initialSegments = project.segments,
            initialTimelinePositionMs = _uiState.value.playbackState.currentTimelinePositionMs,
        )
    }

    fun openRenameDialog() {
        _uiState.update { it.copy(showRenameDialog = true) }
    }

    fun dismissRenameDialog() {
        _uiState.update { it.copy(showRenameDialog = false) }
    }

    fun renameProject(newTitle: String) {
        val project = _uiState.value.project ?: return
        val clean = newTitle.trim().ifBlank { return }
        val updated = project.copy(title = clean)
        _uiState.update { it.copy(project = updated, showRenameDialog = false) }
        persistProject(updated)
    }

    fun openExportDialog() {
        val state = _uiState.value
        if (state.isSourceMissing || state.project == null) {
            _uiState.update { it.copy(statusMessage = "Re-select a valid video before exporting.") }
            return
        }
        playbackEngine.pause()
        exportEngine.resetState()
        _uiState.update { it.copy(showExportDialog = true) }
    }

    fun dismissExportDialog() {
        exportEngine.resetState()
        _uiState.update { it.copy(showExportDialog = false) }
    }

    fun startExport() {
        val project = _uiState.value.project ?: return
        playbackEngine.pause()
        exportEngine.startExport(
            sourceUriString = project.sourceUri,
            segments = project.segments,
        )
    }

    fun cancelExport() {
        exportEngine.cancelExport()
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun persistCurrentPlayhead() {
        val state = _uiState.value
        val project = state.project ?: return
        val updated = project.copy(playheadMs = state.playbackState.currentTimelinePositionMs)
        _uiState.update { it.copy(project = updated) }
        persistProject(updated)
    }

    private fun persistProject(project: VideoProject) {
        viewModelScope.launch {
            repository.saveProject(project)
        }
    }

    override fun onCleared() {
        super.onCleared()
        exportEngine.release()
        playbackEngine.release()
    }

    class Factory(
        private val projectId: Long,
        private val repository: ProjectRepository,
        private val importManager: VideoImportManager,
        private val metadataManager: VideoMetadataManager,
        private val playbackEngine: VideoPlaybackEngine,
        private val exportEngine: ExportEngine,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(
                projectId = projectId,
                repository = repository,
                importManager = importManager,
                metadataManager = metadataManager,
                playbackEngine = playbackEngine,
                exportEngine = exportEngine,
            ) as T
        }
    }
}
