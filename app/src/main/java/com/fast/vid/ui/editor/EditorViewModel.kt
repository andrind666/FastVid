package com.fast.vid.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.ExoPlayer
import com.fast.vid.data.ProjectRepository
import com.fast.vid.engine.ClipManagementEngine
import com.fast.vid.engine.SplitEngine
import com.fast.vid.engine.SubtitleParser
import com.fast.vid.engine.TextOverlayEngine
import com.fast.vid.engine.TimelineEngine
import com.fast.vid.engine.TrimEngine
import com.fast.vid.media.ExportEngine
import com.fast.vid.media.FontManager
import com.fast.vid.media.SpeechTranscriptionEngine
import com.fast.vid.media.TextOverlayRenderer
import com.fast.vid.media.VideoImportManager
import com.fast.vid.media.VideoMetadataManager
import com.fast.vid.media.VideoPlaybackEngine
import com.fast.vid.model.ClipInsertMode
import com.fast.vid.model.EditorTool
import com.fast.vid.model.ExportResolutionPreset
import com.fast.vid.model.ExportState
import com.fast.vid.model.FontOption
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TextStylePreset
import com.fast.vid.model.TranscriptionState
import com.fast.vid.model.VideoMetadata
import com.fast.vid.model.VideoProject
import com.fast.vid.model.VideoSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorUiState(
    val isLoading: Boolean = true,
    val isImportingClips: Boolean = false,
    val importingClipCount: Int = 0,
    val project: VideoProject? = null,
    val activeTool: EditorTool = EditorTool.SELECT,
    val selectedSegmentIndex: Int = 0,
    val selectedTextId: String? = null,
    val activeTextTab: TextEditorTab = TextEditorTab.EDIT,
    val zoom: Float = TimelineEngine.DEFAULT_ZOOM,
    val isSourceMissing: Boolean = false,
    val showExportDialog: Boolean = false,
    val showRenameDialog: Boolean = false,
    val showTemplatesDialog: Boolean = false,
    val showLyricsEditorDialog: Boolean = false,
    val showAddClipDialog: Boolean = false,
    val autoCaptionMode: TextOverlayKind? = null,
    val availableFonts: List<FontOption> = emptyList(),
    val thumbnails: Map<String, Bitmap> = emptyMap(),
    val statusMessage: String? = null,
    val playbackState: VideoPlaybackEngine.PlaybackState = VideoPlaybackEngine.PlaybackState(),
    val exportState: ExportState = ExportState.Idle,
    val transcriptionState: TranscriptionState = TranscriptionState.Idle,
) {
    val segments: List<VideoSegment>
        get() = project?.segments.orEmpty()

    val textOverlays: List<TextOverlayItem>
        get() = project?.textOverlays.orEmpty()

    val selectedSegment: VideoSegment?
        get() = segments.getOrNull(selectedSegmentIndex)

    val selectedTextOverlay: TextOverlayItem?
        get() = textOverlays.firstOrNull { it.id == selectedTextId }

    val totalTimelineDurationMs: Long
        get() = TimelineEngine.totalTimelineDurationMs(segments)

    val canSplitAtPlayhead: Boolean
        get() = SplitEngine.canSplitAt(segments, playbackState.currentTimelinePositionMs)

    val hasCaptions: Boolean
        get() = textOverlays.any { it.kind == TextOverlayKind.SUBTITLE || it.kind == TextOverlayKind.LYRICS }
}

class EditorViewModel(
    private val projectId: Long,
    private val repository: ProjectRepository,
    private val importManager: VideoImportManager,
    private val metadataManager: VideoMetadataManager,
    val fontManager: FontManager,
    val textOverlayRenderer: TextOverlayRenderer,
    private val playbackEngine: VideoPlaybackEngine,
    private val exportEngine: ExportEngine,
    private val speechEngine: SpeechTranscriptionEngine,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    val exoPlayer: ExoPlayer?
        get() = if (_uiState.value.isSourceMissing || _uiState.value.project == null) {
            null
        } else {
            playbackEngine.getOrCreatePlayer()
        }

    val isOnDeviceSpeechAvailable: Boolean
        get() = speechEngine.isOnDeviceAvailable

    val supportsDirectVideoAudio: Boolean
        get() = speechEngine.supportsDirectVideoAudio

    init {
        observeEnginesAndFonts()
        loadProject()
    }

    private fun observeEnginesAndFonts() {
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
        viewModelScope.launch {
            speechEngine.state.collect { tState ->
                _uiState.update { it.copy(transcriptionState = tState) }
            }
        }
        viewModelScope.launch {
            combine(
                repository.observeCustomFonts(),
                repository.observeFavoriteFontKeys(),
            ) { customFonts, favorites ->
                fontManager.buildFontList(customFonts, favorites)
            }.collect { fontList ->
                _uiState.update { it.copy(availableFonts = fontList) }
            }
        }
    }

    private fun loadProject() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            fontManager.refreshCustomFonts()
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

            val accessible = if (loaded.segments.isEmpty()) {
                importManager.isUriAccessible(loaded.sourceUri)
            } else {
                loaded.segments.all { importManager.isUriAccessible(it.resolvedSourceUri(loaded.sourceUri)) } ||
                    importManager.isUriAccessible(loaded.segments.first().resolvedSourceUri(loaded.sourceUri))
            }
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
                    fallbackUri = loaded.sourceUri,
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
        _uiState.update {
            it.copy(
                activeTool = tool,
                selectedTextId = if (tool == EditorTool.TEXT) it.selectedTextId else null,
            )
        }
    }

    fun selectSegment(index: Int) {
        val current = _uiState.value
        val ranges = TimelineEngine.buildSegmentRanges(current.segments)
        val range = ranges.getOrNull(index) ?: return
        _uiState.update { it.copy(selectedSegmentIndex = index, selectedTextId = null) }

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

    fun seekToTimelineMs(ms: Long) {
        if (_uiState.value.isSourceMissing) return
        playbackEngine.seekToTimelinePosition(ms, exact = true)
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

    // --- Multi-Clip Add, Duplicate, Reorder, Replace ---
    fun openAddClipDialog() {
        playbackEngine.pause()
        _uiState.update { it.copy(showAddClipDialog = true) }
    }

    fun dismissAddClipDialog() {
        _uiState.update { it.copy(showAddClipDialog = false) }
    }

    fun addClips(uris: List<Uri>, mode: ClipInsertMode) {
        val state = _uiState.value
        val project = state.project ?: return
        if (uris.isEmpty() || state.isImportingClips) return

        playbackEngine.pause()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImportingClips = true,
                    importingClipCount = uris.size,
                    showAddClipDialog = false,
                )
            }

            val loadedClips = mutableListOf<Pair<VideoMetadata, String?>>()
            var skipped = 0
            var lastError: String? = null

            for (uri in uris) {
                importManager.persistReadPermission(uri)
                when (val result = metadataManager.readMetadataAndCover(uri)) {
                    is VideoMetadataManager.MetadataResult.Success -> {
                        loadedClips.add(result.metadata to result.thumbnailPath)
                    }
                    is VideoMetadataManager.MetadataResult.Error -> {
                        skipped++
                        lastError = result.message
                    }
                }
            }

            if (loadedClips.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isImportingClips = false,
                        importingClipCount = 0,
                        statusMessage = lastError ?: "Unable to read selected video files.",
                    )
                }
                return@launch
            }

            val insertResult = ClipManagementEngine.insertClips(
                existing = project.segments,
                newClips = loadedClips,
                mode = mode,
                selectedIndex = state.selectedSegmentIndex,
                playheadMs = state.playbackState.currentTimelinePositionMs,
            )

            val updated = project.copy(
                segments = insertResult.segments,
                trimStartMs = insertResult.segments.firstOrNull()?.startMs ?: 0L,
                trimEndMs = TimelineEngine.totalTimelineDurationMs(insertResult.segments),
                playheadMs = insertResult.focusTimelinePositionMs,
            )

            val message = if (skipped > 0) {
                "Added ${loadedClips.size} clip(s), skipped $skipped unsupported."
            } else {
                "Added ${loadedClips.size} clip(s) to timeline."
            }

            _uiState.update {
                it.copy(
                    isImportingClips = false,
                    importingClipCount = 0,
                    project = updated,
                    isSourceMissing = false,
                    selectedSegmentIndex = insertResult.firstInsertedIndex,
                    selectedTextId = null,
                    statusMessage = message,
                )
            }
            playbackEngine.updateSegments(
                newSegments = insertResult.segments,
                seekTimelinePositionMs = insertResult.focusTimelinePositionMs,
            )
            persistProject(updated)
        }
    }

    fun duplicateSelectedClip() {
        val state = _uiState.value
        val project = state.project ?: return
        if (project.segments.isEmpty()) return
        playbackEngine.pause()

        val (updatedSegments, newIndex) = ClipManagementEngine.duplicateClip(
            segments = project.segments,
            clipIndex = state.selectedSegmentIndex,
        )
        val ranges = TimelineEngine.buildSegmentRanges(updatedSegments)
        val focusMs = ranges.getOrNull(newIndex)?.timelineStartMs ?: state.playbackState.currentTimelinePositionMs
        val updated = project.copy(
            segments = updatedSegments,
            trimEndMs = TimelineEngine.totalTimelineDurationMs(updatedSegments),
            playheadMs = focusMs,
        )
        _uiState.update {
            it.copy(
                project = updated,
                selectedSegmentIndex = newIndex,
                selectedTextId = null,
                statusMessage = "Clip duplicated.",
            )
        }
        playbackEngine.updateSegments(updatedSegments, seekTimelinePositionMs = focusMs)
        persistProject(updated)
    }

    fun moveSelectedClipLeft() {
        val state = _uiState.value
        val project = state.project ?: return
        if (state.selectedSegmentIndex <= 0) return
        playbackEngine.pause()

        val (updatedSegments, newIndex) = ClipManagementEngine.moveClipLeft(
            segments = project.segments,
            clipIndex = state.selectedSegmentIndex,
        )
        applyReorderedSegments(project, updatedSegments, newIndex)
    }

    fun moveSelectedClipRight() {
        val state = _uiState.value
        val project = state.project ?: return
        if (state.selectedSegmentIndex >= project.segments.lastIndex) return
        playbackEngine.pause()

        val (updatedSegments, newIndex) = ClipManagementEngine.moveClipRight(
            segments = project.segments,
            clipIndex = state.selectedSegmentIndex,
        )
        applyReorderedSegments(project, updatedSegments, newIndex)
    }

    private fun applyReorderedSegments(
        project: VideoProject,
        updatedSegments: List<VideoSegment>,
        newIndex: Int,
    ) {
        val ranges = TimelineEngine.buildSegmentRanges(updatedSegments)
        val focusMs = ranges.getOrNull(newIndex)?.timelineStartMs ?: 0L
        val updated = project.copy(
            segments = updatedSegments,
            playheadMs = focusMs,
        )
        _uiState.update {
            it.copy(
                project = updated,
                selectedSegmentIndex = newIndex,
                statusMessage = "Clip reordered.",
            )
        }
        playbackEngine.updateSegments(updatedSegments, seekTimelinePositionMs = focusMs)
        persistProject(updated)
    }

    fun replaceSelectedClip(uri: Uri) {
        val state = _uiState.value
        val project = state.project ?: return
        val targetIndex = state.selectedSegmentIndex.coerceIn(0, (project.segments.size - 1).coerceAtLeast(0))
        playbackEngine.pause()

        viewModelScope.launch {
            _uiState.update { it.copy(isImportingClips = true, importingClipCount = 1) }
            importManager.persistReadPermission(uri)
            when (val result = metadataManager.readMetadataAndCover(uri)) {
                is VideoMetadataManager.MetadataResult.Success -> {
                    val replacedSegments = ClipManagementEngine.replaceClip(
                        segments = project.segments,
                        clipIndex = targetIndex,
                        newMetadata = result.metadata,
                        thumbnailPath = result.thumbnailPath,
                    )
                    val first = replacedSegments.firstOrNull()
                    val ranges = TimelineEngine.buildSegmentRanges(replacedSegments)
                    val focusMs = ranges.getOrNull(targetIndex)?.timelineStartMs ?: 0L
                    val updated = project.copy(
                        sourceUri = if (targetIndex == 0) result.metadata.uriString else project.sourceUri,
                        thumbnailPath = if (targetIndex == 0) (result.thumbnailPath ?: project.thumbnailPath) else project.thumbnailPath,
                        segments = replacedSegments,
                        trimStartMs = first?.startMs ?: 0L,
                        trimEndMs = TimelineEngine.totalTimelineDurationMs(replacedSegments),
                        playheadMs = focusMs,
                    )
                    _uiState.update {
                        it.copy(
                            isImportingClips = false,
                            importingClipCount = 0,
                            project = updated,
                            isSourceMissing = false,
                            selectedSegmentIndex = targetIndex,
                            statusMessage = "Clip replaced.",
                        )
                    }
                    playbackEngine.updateSegments(replacedSegments, seekTimelinePositionMs = focusMs)
                    persistProject(updated)
                }

                is VideoMetadataManager.MetadataResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isImportingClips = false,
                            importingClipCount = 0,
                            statusMessage = result.message,
                        )
                    }
                }
            }
        }
    }

    // --- Video Trim & Split ---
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
            playbackEngine.previewSourcePosition(
                updatedSegments = result.segments,
                sourcePositionMs = newStartMs,
                segmentIndex = segmentIndex,
            )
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
            playbackEngine.previewSourcePosition(
                updatedSegments = result.segments,
                sourcePositionMs = newEndMs,
                segmentIndex = segmentIndex,
            )
        }
    }

    fun finishTrimDrag() {
        val project = _uiState.value.project ?: return
        val finalTimelineMs = _uiState.value.playbackState.currentTimelinePositionMs
        playbackEngine.endScrubbing(finalTimelineMs)
        persistProject(project.copy(playheadMs = finalTimelineMs))
    }

    fun resetTrim() {
        val state = _uiState.value
        val project = state.project ?: return
        val targetIndex = state.selectedSegmentIndex.coerceIn(0, (project.segments.size - 1).coerceAtLeast(0))
        val restored = TrimEngine.resetClipTrim(
            segments = project.segments,
            segmentIndex = targetIndex,
            fallbackDurationMs = project.originalDurationMs,
        )
        val ranges = TimelineEngine.buildSegmentRanges(restored)
        val focusMs = ranges.getOrNull(targetIndex)?.timelineStartMs ?: 0L
        val updated = project.copy(
            segments = restored,
            trimStartMs = restored.firstOrNull()?.startMs ?: 0L,
            trimEndMs = TimelineEngine.totalTimelineDurationMs(restored),
            playheadMs = focusMs,
        )
        _uiState.update {
            it.copy(
                project = updated,
                selectedSegmentIndex = targetIndex,
                statusMessage = "Clip trim reset to full duration.",
            )
        }
        playbackEngine.updateSegments(restored, seekTimelinePositionMs = focusMs)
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

    // --- Manual Text, Fonts, Styles, Animations ---
    fun addManualText(preset: TextStylePreset? = null) {
        val state = _uiState.value
        val project = state.project ?: return
        playbackEngine.pause()
        val total = state.totalTimelineDurationMs.coerceAtLeast(500L)
        val newItem = TextOverlayEngine.createDefaultText(
            existing = project.textOverlays,
            playheadMs = state.playbackState.currentTimelinePositionMs,
            totalDurationMs = total,
            text = preset?.label ?: "Your text",
            preset = preset,
            kind = TextOverlayKind.MANUAL,
        )
        val updated = project.copy(textOverlays = project.textOverlays + newItem)
        _uiState.update {
            it.copy(
                project = updated,
                activeTool = EditorTool.TEXT,
                selectedTextId = newItem.id,
                activeTextTab = if (preset == null) TextEditorTab.EDIT else TextEditorTab.STYLE,
                showTemplatesDialog = false,
            )
        }
        persistProject(updated)
    }

    fun selectTextOverlay(id: String?) {
        _uiState.update { current ->
            if (id == null) {
                current.copy(selectedTextId = null)
            } else {
                current.copy(
                    selectedTextId = id,
                    activeTool = EditorTool.TEXT,
                )
            }
        }
    }

    fun updateTextOverlay(item: TextOverlayItem) {
        val project = _uiState.value.project ?: return
        val updatedList = TextOverlayEngine.updateItem(project.textOverlays, item)
        val updatedProject = project.copy(textOverlays = updatedList)
        _uiState.update { it.copy(project = updatedProject) }
        persistProject(updatedProject)
    }

    fun dragTextOverlay(id: String, deltaNormX: Float, deltaNormY: Float) {
        val project = _uiState.value.project ?: return
        val item = project.textOverlays.firstOrNull { it.id == id } ?: return
        val moved = item.copy(
            positionX = (item.positionX + deltaNormX).coerceIn(0.04f, 0.96f),
            positionY = (item.positionY + deltaNormY).coerceIn(0.04f, 0.96f),
        )
        _uiState.update {
            it.copy(
                project = project.copy(textOverlays = TextOverlayEngine.updateItem(project.textOverlays, moved)),
                selectedTextId = id,
            )
        }
    }

    fun finishTextDrag() {
        _uiState.value.project?.let { persistProject(it) }
    }

    fun duplicateSelectedText() {
        val state = _uiState.value
        val project = state.project ?: return
        val selectedId = state.selectedTextId ?: return
        val (newList, created) = TextOverlayEngine.duplicate(
            overlays = project.textOverlays,
            sourceId = selectedId,
            totalDurationMs = state.totalTimelineDurationMs,
        )
        if (created != null) {
            val updated = project.copy(textOverlays = newList)
            _uiState.update {
                it.copy(
                    project = updated,
                    selectedTextId = created.id,
                    statusMessage = "Text duplicated.",
                )
            }
            persistProject(updated)
        }
    }

    fun deleteTextOverlay(id: String) {
        val project = _uiState.value.project ?: return
        val updated = project.copy(textOverlays = TextOverlayEngine.deleteItem(project.textOverlays, id))
        _uiState.update {
            it.copy(
                project = updated,
                selectedTextId = if (it.selectedTextId == id) null else it.selectedTextId,
            )
        }
        persistProject(updated)
    }

    fun moveSelectedTextLayerForward() {
        val state = _uiState.value
        val project = state.project ?: return
        val id = state.selectedTextId ?: return
        val updated = project.copy(textOverlays = TextOverlayEngine.moveLayerForward(project.textOverlays, id))
        _uiState.update { it.copy(project = updated) }
        persistProject(updated)
    }

    fun moveSelectedTextLayerBackward() {
        val state = _uiState.value
        val project = state.project ?: return
        val id = state.selectedTextId ?: return
        val updated = project.copy(textOverlays = TextOverlayEngine.moveLayerBackward(project.textOverlays, id))
        _uiState.update { it.copy(project = updated) }
        persistProject(updated)
    }

    fun shiftTextTiming(id: String, deltaMs: Long) {
        val state = _uiState.value
        val project = state.project ?: return
        val item = project.textOverlays.firstOrNull { it.id == id } ?: return
        val shifted = TextOverlayEngine.shiftTiming(item, deltaMs, state.totalTimelineDurationMs)
        _uiState.update {
            it.copy(project = project.copy(textOverlays = TextOverlayEngine.updateItem(project.textOverlays, shifted)))
        }
    }

    fun resizeTextStart(id: String, deltaMs: Long) {
        val state = _uiState.value
        val project = state.project ?: return
        val item = project.textOverlays.firstOrNull { it.id == id } ?: return
        val resized = TextOverlayEngine.resizeStart(item, deltaMs, state.totalTimelineDurationMs)
        _uiState.update {
            it.copy(project = project.copy(textOverlays = TextOverlayEngine.updateItem(project.textOverlays, resized)))
        }
    }

    fun resizeTextEnd(id: String, deltaMs: Long) {
        val state = _uiState.value
        val project = state.project ?: return
        val item = project.textOverlays.firstOrNull { it.id == id } ?: return
        val resized = TextOverlayEngine.resizeEnd(item, deltaMs, state.totalTimelineDurationMs)
        _uiState.update {
            it.copy(project = project.copy(textOverlays = TextOverlayEngine.updateItem(project.textOverlays, resized)))
        }
    }

    fun finishTextTimingDrag() {
        _uiState.value.project?.let { persistProject(it) }
    }

    fun toggleFavoriteFont(font: FontOption) {
        viewModelScope.launch {
            repository.toggleFavoriteFont(font.key, font.isFavorite)
        }
    }

    fun importCustomFont(uri: Uri) {
        viewModelScope.launch {
            val result = fontManager.importFontFromUri(uri)
            result.fold(
                onSuccess = { entity ->
                    val selected = _uiState.value.selectedTextOverlay
                    if (selected != null) {
                        updateTextOverlay(selected.copy(fontKey = entity.fontKey))
                    }
                    _uiState.update { it.copy(statusMessage = "Font imported: ${entity.displayName}") }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            statusMessage = err.localizedMessage
                                ?: "Unable to import font. Select a valid .ttf or .otf file."
                        )
                    }
                },
            )
        }
    }

    fun openTemplatesDialog() {
        _uiState.update { it.copy(showTemplatesDialog = true) }
    }

    fun dismissTemplatesDialog() {
        _uiState.update { it.copy(showTemplatesDialog = false) }
    }

    fun openLyricsEditorDialog() {
        _uiState.update { it.copy(showLyricsEditorDialog = true) }
    }

    fun dismissLyricsEditorDialog() {
        _uiState.update { it.copy(showLyricsEditorDialog = false) }
    }

    // --- Auto Subtitle & Auto Lyrics ---
    fun openAutoCaptionDialog(mode: TextOverlayKind) {
        playbackEngine.pause()
        speechEngine.resetState()
        _uiState.update { it.copy(autoCaptionMode = mode) }
    }

    fun dismissAutoCaptionDialog() {
        speechEngine.cancel()
        _uiState.update { it.copy(autoCaptionMode = null) }
    }

    fun startVideoAudioTranscription(languageTag: String) {
        val state = _uiState.value
        val project = state.project ?: return
        val mode = state.autoCaptionMode ?: TextOverlayKind.SUBTITLE
        playbackEngine.pause()

        speechEngine.transcribeVideoAudio(
            uriString = project.sourceUri,
            segments = project.segments,
            languageTag = languageTag,
            mode = mode,
            onGenerated = { lines -> appendGeneratedLines(lines, mode) },
        )
    }

    fun startLiveSyncCapture(languageTag: String) {
        val state = _uiState.value
        val mode = state.autoCaptionMode ?: TextOverlayKind.SUBTITLE
        playbackEngine.seekToTimelinePosition(0L, exact = true)
        playbackEngine.play()

        speechEngine.startLiveSyncCapture(
            languageTag = languageTag,
            mode = mode,
            positionProvider = { _uiState.value.playbackState.currentTimelinePositionMs },
            onComplete = { lines ->
                playbackEngine.pause()
                appendGeneratedLines(lines, mode)
            },
        )
    }

    fun stopLiveSyncCapture() {
        playbackEngine.pause()
        speechEngine.stopLiveSyncCapture()
    }

    fun cancelTranscription() {
        playbackEngine.pause()
        speechEngine.cancel()
    }

    fun importSubtitleOrLyricsFile(uri: Uri) {
        val state = _uiState.value
        val mode = state.autoCaptionMode ?: TextOverlayKind.SUBTITLE
        val totalDuration = state.totalTimelineDurationMs.coerceAtLeast(1_000L)
        viewModelScope.launch {
            val result = speechEngine.importSubtitleFile(uri, totalDuration, mode)
            result.fold(
                onSuccess = { lines -> appendGeneratedLines(lines, mode) },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            statusMessage = err.localizedMessage ?: "Failed to parse subtitle file."
                        )
                    }
                },
            )
        }
    }

    private fun appendGeneratedLines(lines: List<SubtitleParser.TimedLine>, mode: TextOverlayKind) {
        val state = _uiState.value
        val project = state.project ?: return
        val nextLayer = (project.textOverlays.maxOfOrNull { it.layerOrder } ?: -1) + 1
        val created = SubtitleParser.toOverlayItems(
            lines = lines,
            mode = mode,
            startingLayerOrder = nextLayer,
            totalDurationMs = state.totalTimelineDurationMs,
        )
        if (created.isEmpty()) return
        val updated = project.copy(textOverlays = project.textOverlays + created)
        _uiState.update {
            it.copy(
                project = updated,
                autoCaptionMode = null,
                selectedTextId = null,
                showLyricsEditorDialog = true,
                statusMessage = "Added ${created.size} line(s) to timeline.",
            )
        }
        persistProject(updated)
    }

    // --- Thumbnails, Relink, Rename, Export ---
    fun requestClipThumbnails(uriString: String, timestampsMs: List<Long>) {
        val state = _uiState.value
        if (state.isSourceMissing || uriString.isBlank() || timestampsMs.isEmpty()) return

        viewModelScope.launch {
            val loaded = metadataManager.loadClipThumbnails(
                uriString = uriString,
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
                    playbackEngine.loadMedia(
                        fallbackUri = meta.uriString,
                        initialSegments = validSegments,
                        initialTimelinePositionMs = 0L,
                    )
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
        val firstUri = project.segments.firstOrNull()?.resolvedSourceUri(project.sourceUri) ?: project.sourceUri
        val accessible = importManager.isUriAccessible(firstUri)
        if (!accessible) {
            _uiState.update { it.copy(isSourceMissing = true) }
            return
        }
        playbackEngine.loadMedia(
            fallbackUri = project.sourceUri,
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

    fun setExportResolution(preset: ExportResolutionPreset) {
        val project = _uiState.value.project ?: return
        if (project.exportResolution == preset) return
        val updated = project.copy(exportResolution = preset)
        _uiState.update { it.copy(project = updated) }
        persistProject(updated)
    }

    fun startExport() {
        val project = _uiState.value.project ?: return
        playbackEngine.pause()
        val (outW, outH) = project.resolvedExportDimensions
        exportEngine.startExport(
            sourceUriString = project.sourceUri,
            segments = project.segments,
            textOverlays = project.textOverlays,
            outputWidth = outW,
            outputHeight = outH,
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
        speechEngine.release()
        exportEngine.release()
        playbackEngine.release()
    }

    class Factory(
        private val projectId: Long,
        private val repository: ProjectRepository,
        private val importManager: VideoImportManager,
        private val metadataManager: VideoMetadataManager,
        private val fontManager: FontManager,
        private val textOverlayRenderer: TextOverlayRenderer,
        private val playbackEngine: VideoPlaybackEngine,
        private val exportEngine: ExportEngine,
        private val speechEngine: SpeechTranscriptionEngine,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(
                projectId = projectId,
                repository = repository,
                importManager = importManager,
                metadataManager = metadataManager,
                fontManager = fontManager,
                textOverlayRenderer = textOverlayRenderer,
                playbackEngine = playbackEngine,
                exportEngine = exportEngine,
                speechEngine = speechEngine,
            ) as T
        }
    }
}
