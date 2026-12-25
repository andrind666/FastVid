package com.fast.vid.ui.editor

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.TimecodeTextStyle
import com.fast.vid.model.ClipInsertMode
import com.fast.vid.model.EditorTool
import com.fast.vid.model.ExportResolutionPreset
import com.fast.vid.model.ExportState
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TextStylePreset
import com.fast.vid.model.TimeFormatter
import com.fast.vid.model.TranscriptionState
import java.util.Locale

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onNavigateBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingLiveMicLang by remember { mutableStateOf("id-ID") }
    var pendingInsertMode by remember { mutableStateOf(ClipInsertMode.AT_END) }

    val isExportBusy = state.exportState is ExportState.Preparing ||
        state.exportState is ExportState.Exporting ||
        state.exportState is ExportState.Saving

    val isCaptionBusy = state.transcriptionState is TranscriptionState.ExtractingAudio ||
        state.transcriptionState is TranscriptionState.Recognizing ||
        state.transcriptionState is TranscriptionState.ListeningLive

    val addClipsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) viewModel.addClips(uris, pendingInsertMode)
    }

    val replaceClipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.replaceSelectedClip(uri)
    }

    val relinkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.relinkSourceVideo(uri)
    }

    val fontImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importCustomFont(uri)
    }

    val subtitleImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importSubtitleOrLyricsFile(uri)
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) viewModel.startExport()
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startLiveSyncCapture(pendingLiveMicLang)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                viewModel.pausePlayback()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = true) {
        when {
            isExportBusy || isCaptionBusy || state.isImportingClips -> { /* Explicit cancel required while media jobs run */ }
            state.showAddClipDialog -> viewModel.dismissAddClipDialog()
            state.showExportDialog -> viewModel.dismissExportDialog()
            state.autoCaptionMode != null -> viewModel.dismissAutoCaptionDialog()
            state.showTemplatesDialog -> viewModel.dismissTemplatesDialog()
            state.showLyricsEditorDialog -> viewModel.dismissLyricsEditorDialog()
            state.showRenameDialog -> viewModel.dismissRenameDialog()
            state.selectedTextId != null -> viewModel.selectTextOverlay(null)
            else -> {
                viewModel.pausePlayback()
                onNavigateBack()
            }
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        val project = state.project
        if (state.isLoading || project == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.error_video_missing),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onNavigateBack) {
                            Text(stringResource(R.string.action_back))
                        }
                    }
                }
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            EditorTopBar(
                title = project.title,
                width = project.displayWidth,
                height = project.displayHeight,
                frameRate = project.frameRate,
                durationMs = state.totalTimelineDurationMs,
                onBack = {
                    viewModel.pausePlayback()
                    onNavigateBack()
                },
                onRenameClick = viewModel::openRenameDialog,
            )

            val previewAspectRatio = remember(
                project.exportResolution,
                project.resolvedExportDimensions,
                state.playbackState.videoAspectRatio,
            ) {
                if (project.exportResolution == ExportResolutionPreset.MATCH_FIRST) {
                    state.playbackState.videoAspectRatio
                } else {
                    val (w, h) = project.resolvedExportDimensions
                    if (w > 0 && h > 0) w.toFloat() / h.toFloat() else state.playbackState.videoAspectRatio
                }
            }

            // Video Preview with real-time synchronized Text/Subtitle/Lyrics Canvas & drag gestures
            VideoPreview(
                player = viewModel.exoPlayer,
                videoAspectRatio = previewAspectRatio,
                isBuffering = state.playbackState.isBuffering || state.isImportingClips,
                isSourceMissing = state.isSourceMissing,
                playbackError = state.playbackState.errorMessage,
                textOverlays = state.textOverlays,
                selectedTextId = state.selectedTextId,
                timelinePositionMs = state.playbackState.currentTimelinePositionMs,
                textOverlayRenderer = viewModel.textOverlayRenderer,
                onTogglePlayPause = viewModel::togglePlayPause,
                onSelectTextOverlay = viewModel::selectTextOverlay,
                onDragTextOverlay = viewModel::dragTextOverlay,
                onDragTextOverlayEnd = viewModel::finishTextDrag,
                onRelinkVideo = { relinkLauncher.launch(arrayOf("video/*")) },
                onRetryPlayback = viewModel::retryPlayback,
                modifier = Modifier.weight(1f),
            )

            TransportControlBar(
                currentMs = state.playbackState.currentTimelinePositionMs,
                totalMs = state.totalTimelineDurationMs,
                isPlaying = state.playbackState.isPlaying,
                zoom = state.zoom,
                controlsEnabled = !state.isSourceMissing,
                onTogglePlayPause = viewModel::togglePlayPause,
                onSeekBack = { viewModel.seekByDelta(-1_000L) },
                onSeekForward = { viewModel.seekByDelta(1_000L) },
                onZoomOut = viewModel::zoomOut,
                onZoomIn = viewModel::zoomIn,
            )

            // Show rich TextEditorPanel whenever a text layer is actively selected
            val selectedText = state.selectedTextOverlay
            AnimatedVisibility(
                visible = selectedText != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                if (selectedText != null) {
                    TextEditorPanel(
                        item = selectedText,
                        fonts = state.availableFonts,
                        fontManager = viewModel.fontManager,
                        totalDurationMs = state.totalTimelineDurationMs,
                        currentPlayheadMs = state.playbackState.currentTimelinePositionMs,
                        initialTab = state.activeTextTab,
                        onUpdate = viewModel::updateTextOverlay,
                        onDuplicate = viewModel::duplicateSelectedText,
                        onDelete = { viewModel.deleteTextOverlay(selectedText.id) },
                        onMoveLayerForward = viewModel::moveSelectedTextLayerForward,
                        onMoveLayerBackward = viewModel::moveSelectedTextLayerBackward,
                        onToggleFavoriteFont = viewModel::toggleFavoriteFont,
                        onImportFontClick = { fontImportLauncher.launch(arrayOf("*/*")) },
                        onClose = { viewModel.selectTextOverlay(null) },
                    )
                }
            }

            if (selectedText == null) {
                ContextualToolStrip(
                    state = state,
                    onAddClip = viewModel::openAddClipDialog,
                    onMoveClipLeft = viewModel::moveSelectedClipLeft,
                    onMoveClipRight = viewModel::moveSelectedClipRight,
                    onDuplicateClip = viewModel::duplicateSelectedClip,
                    onReplaceClip = { replaceClipLauncher.launch(arrayOf("video/*")) },
                    onResetTrim = viewModel::resetTrim,
                    onSplit = viewModel::splitAtPlayhead,
                    onDeleteClip = viewModel::deleteSelectedSegment,
                    onAddText = { viewModel.addManualText() },
                    onOpenAutoSubtitle = { viewModel.openAutoCaptionDialog(TextOverlayKind.SUBTITLE) },
                    onOpenAutoLyrics = { viewModel.openAutoCaptionDialog(TextOverlayKind.LYRICS) },
                    onOpenTemplates = viewModel::openTemplatesDialog,
                    onOpenLyricsEditor = viewModel::openLyricsEditorDialog,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            TimelineView(
                fallbackSourceUri = project.sourceUri,
                segments = state.segments,
                selectedSegmentIndex = state.selectedSegmentIndex,
                textOverlays = state.textOverlays,
                selectedTextId = state.selectedTextId,
                activeTool = state.activeTool,
                playheadMs = state.playbackState.currentTimelinePositionMs,
                isPlaying = state.playbackState.isPlaying,
                zoom = state.zoom,
                thumbnails = state.thumbnails,
                onSelectSegment = viewModel::selectSegment,
                onSelectTextOverlay = { viewModel.selectTextOverlay(it) },
                onTextShiftDrag = viewModel::shiftTextTiming,
                onTextResizeStartDrag = viewModel::resizeTextStart,
                onTextResizeEndDrag = viewModel::resizeTextEnd,
                onTextTimingDragFinished = viewModel::finishTextTimingDrag,
                onBeginScrub = viewModel::beginScrubbing,
                onScrubToMs = viewModel::scrubToTimelinePosition,
                onEndScrub = viewModel::endScrubbing,
                onTrimStartDrag = viewModel::trimSegmentStart,
                onTrimEndDrag = viewModel::trimSegmentEnd,
                onTrimDragFinished = viewModel::finishTrimDrag,
                onRequestClipThumbnails = viewModel::requestClipThumbnails,
                onAddClipClick = viewModel::openAddClipDialog,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            EditorBottomToolbar(
                activeTool = state.activeTool,
                exportEnabled = !state.isSourceMissing,
                onSelectTool = viewModel::selectTool,
            )
        }
    }

    if (state.showAddClipDialog) {
        AddClipInsertDialog(
            selectedClipNumber = state.selectedSegmentIndex + 1,
            playheadMs = state.playbackState.currentTimelinePositionMs,
            onSelectMode = { mode ->
                pendingInsertMode = mode
                viewModel.dismissAddClipDialog()
                addClipsLauncher.launch(arrayOf("video/*"))
            },
            onDismiss = viewModel::dismissAddClipDialog,
        )
    }

    if (state.showExportDialog && state.project != null) {
        val project = state.project!!
        val (outW, outH) = project.resolvedExportDimensions
        ExportDialog(
            exportState = state.exportState,
            outputDurationMs = state.totalTimelineDurationMs,
            clipCount = state.segments.size,
            textLayerCount = state.textOverlays.count { it.text.isNotBlank() },
            width = outW,
            height = outH,
            exportResolution = project.exportResolution,
            onSelectResolution = viewModel::setExportResolution,
            onStartExport = {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) viewModel.startExport()
                    else legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    viewModel.startExport()
                }
            },
            onCancelExport = viewModel::cancelExport,
            onDismiss = viewModel::dismissExportDialog,
        )
    }

    state.autoCaptionMode?.let { mode ->
        AutoCaptionDialog(
            mode = mode,
            transcriptionState = state.transcriptionState,
            isOnDeviceAvailable = viewModel.isOnDeviceSpeechAvailable,
            supportsDirectVideoAudio = viewModel.supportsDirectVideoAudio,
            onStartVideoAudioTranscribe = viewModel::startVideoAudioTranscription,
            onStartLiveSyncCapture = { langTag ->
                pendingLiveMicLang = langTag
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) viewModel.startLiveSyncCapture(langTag)
                else audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onStopLiveSyncCapture = viewModel::stopLiveSyncCapture,
            onImportSubtitleFile = { subtitleImportLauncher.launch(arrayOf("*/*")) },
            onCancel = viewModel::cancelTranscription,
            onDismiss = viewModel::dismissAutoCaptionDialog,
        )
    }

    if (state.showTemplatesDialog) {
        TextTemplatesDialog(
            onSelectPreset = { preset -> viewModel.addManualText(preset) },
            onDismiss = viewModel::dismissTemplatesDialog,
        )
    }

    if (state.showLyricsEditorDialog) {
        LyricsEditorDialog(
            items = state.textOverlays,
            totalDurationMs = state.totalTimelineDurationMs,
            onUpdateItem = viewModel::updateTextOverlay,
            onDeleteItem = viewModel::deleteTextOverlay,
            onSeekTo = viewModel::seekToTimelineMs,
            onDismiss = viewModel::dismissLyricsEditorDialog,
        )
    }

    if (state.showRenameDialog && state.project != null) {
        RenameProjectDialog(
            currentTitle = state.project!!.title,
            onConfirm = viewModel::renameProject,
            onDismiss = viewModel::dismissRenameDialog,
        )
    }
}

@Composable
private fun EditorTopBar(
    title: String,
    width: Int,
    height: Int,
    frameRate: Float?,
    durationMs: Long,
    onBack: () -> Unit,
    onRenameClick: () -> Unit,
) {
    val fpsFormatted = TimeFormatter.formatFps(frameRate)
    val infoLine = if (fpsFormatted != null) {
        stringResource(R.string.editor_source_info_fps, width, height, fpsFormatted, TimeFormatter.formatMmSs(durationMs))
    } else {
        stringResource(R.string.editor_source_info, width, height, TimeFormatter.formatMmSs(durationMs))
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("editor_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRenameClick)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.editor_rename_project),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = infoLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))
        }
    }
}

@Composable
private fun TransportControlBar(
    currentMs: Long,
    totalMs: Long,
    isPlaying: Boolean,
    zoom: Float,
    controlsEnabled: Boolean,
    onTogglePlayPause: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = TimeFormatter.formatPrecise(currentMs),
                    style = TimecodeTextStyle.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    modifier = Modifier.testTag("editor_current_timecode"),
                )
                Text(
                    text = " / ${TimeFormatter.formatPrecise(totalMs)}",
                    style = TimecodeTextStyle.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = onSeekBack,
                    enabled = controlsEnabled,
                    modifier = Modifier.testTag("seek_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.FastRewind,
                        contentDescription = stringResource(R.string.editor_seek_back),
                        tint = if (controlsEnabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(22.dp),
                    )
                }

                IconButton(
                    onClick = onTogglePlayPause,
                    enabled = controlsEnabled,
                    modifier = Modifier.testTag("play_pause_button"),
                ) {
                    Surface(
                        color = if (controlsEnabled) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = CircleShape,
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (isPlaying) R.string.editor_pause else R.string.editor_play
                                ),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onSeekForward,
                    enabled = controlsEnabled,
                    modifier = Modifier.testTag("seek_forward_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.FastForward,
                        contentDescription = stringResource(R.string.editor_seek_forward),
                        tint = if (controlsEnabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.weight(1f),
            ) {
                IconButton(
                    onClick = onZoomOut,
                    modifier = Modifier.testTag("timeline_zoom_out"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ZoomOut,
                        contentDescription = stringResource(R.string.editor_zoom_out),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = String.format(Locale.US, "%.1fx", zoom),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = onZoomIn,
                    modifier = Modifier.testTag("timeline_zoom_in"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ZoomIn,
                        contentDescription = stringResource(R.string.editor_zoom_in),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextualToolStrip(
    state: EditorUiState,
    onAddClip: () -> Unit,
    onMoveClipLeft: () -> Unit,
    onMoveClipRight: () -> Unit,
    onDuplicateClip: () -> Unit,
    onReplaceClip: () -> Unit,
    onResetTrim: () -> Unit,
    onSplit: () -> Unit,
    onDeleteClip: () -> Unit,
    onAddText: () -> Unit,
    onOpenAutoSubtitle: () -> Unit,
    onOpenAutoLyrics: () -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenLyricsEditor: () -> Unit,
) {
    val selected = state.selectedSegment

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            when (state.activeTool) {
                EditorTool.SELECT -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = onAddClip,
                            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.clip_add_short), style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                labelColor = MaterialTheme.colorScheme.primary,
                                iconColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("add_clip_chip_button"),
                        )
                        if (state.segments.size > 1) {
                            FilterChip(
                                selected = false,
                                enabled = state.selectedSegmentIndex > 0,
                                onClick = onMoveClipLeft,
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                label = { Text(stringResource(R.string.clip_move_left), style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("move_clip_left_button"),
                            )
                            FilterChip(
                                selected = false,
                                enabled = state.selectedSegmentIndex < state.segments.lastIndex,
                                onClick = onMoveClipRight,
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                label = { Text(stringResource(R.string.clip_move_right), style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("move_clip_right_button"),
                            )
                        }
                        FilterChip(
                            selected = false,
                            onClick = onDuplicateClip,
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp)) },
                            label = { Text(stringResource(R.string.clip_duplicate), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("duplicate_clip_button"),
                        )
                        FilterChip(
                            selected = false,
                            onClick = onReplaceClip,
                            leadingIcon = { Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(15.dp)) },
                            label = { Text(stringResource(R.string.clip_replace), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("replace_clip_button"),
                        )
                        if (state.segments.size > 1) {
                            FilterChip(
                                selected = false,
                                onClick = onDeleteClip,
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(15.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        stringResource(R.string.editor_delete_clip),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                                modifier = Modifier.testTag("delete_clip_button"),
                            )
                        }
                    }
                }

                EditorTool.TRIM -> {
                    val trimText = if (selected != null) {
                        stringResource(
                            R.string.editor_trim_range,
                            TimeFormatter.formatMillis(selected.startMs),
                            TimeFormatter.formatMillis(selected.endMs),
                            TimeFormatter.formatPrecise(selected.durationMs),
                        )
                    } else ""
                    Text(
                        text = trimText,
                        style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.primary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trim_readout_text"),
                    )
                    TextButton(
                        onClick = onResetTrim,
                        modifier = Modifier.testTag("reset_trim_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.editor_trim_reset),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                EditorTool.SPLIT -> {
                    Text(
                        text = if (state.canSplitAtPlayhead) {
                            stringResource(
                                R.string.editor_split_action,
                                TimeFormatter.formatMillis(state.playbackState.currentTimelinePositionMs),
                            )
                        } else {
                            stringResource(R.string.editor_split_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.canSplitAtPlayhead) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = onSplit,
                        enabled = state.canSplitAtPlayhead,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("confirm_split_button"),
                    ) {
                        Icon(Icons.Filled.ContentCut, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(stringResource(R.string.editor_tool_split), style = MaterialTheme.typography.labelMedium)
                    }
                }

                EditorTool.TEXT -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = onAddText,
                            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.text_menu_add), style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                labelColor = MaterialTheme.colorScheme.primary,
                                iconColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("add_text_button"),
                        )
                        FilterChip(
                            selected = false,
                            onClick = onOpenAutoSubtitle,
                            leadingIcon = { Icon(Icons.Filled.ClosedCaption, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.text_menu_auto_subtitle), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("auto_subtitle_button"),
                        )
                        FilterChip(
                            selected = false,
                            onClick = onOpenAutoLyrics,
                            leadingIcon = { Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.text_menu_auto_lyrics), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("auto_lyrics_button"),
                        )
                        FilterChip(
                            selected = false,
                            onClick = onOpenTemplates,
                            leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(stringResource(R.string.text_menu_templates), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("text_templates_button"),
                        )
                        if (state.hasCaptions) {
                            FilterChip(
                                selected = false,
                                onClick = onOpenLyricsEditor,
                                leadingIcon = { Icon(Icons.Filled.EditNote, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(stringResource(R.string.text_edit_lines), style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("edit_lines_button"),
                            )
                        }
                    }
                }

                EditorTool.EXPORT -> {
                    Spacer(modifier = Modifier.width(1.dp))
                }
            }
        }
    }
}

@Composable
private fun EditorBottomToolbar(
    activeTool: EditorTool,
    exportEnabled: Boolean,
    onSelectTool: (EditorTool) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarItem(
                icon = Icons.Filled.TouchApp,
                label = stringResource(R.string.editor_tool_select),
                selected = activeTool == EditorTool.SELECT,
                enabled = true,
                testTag = "tool_select_button",
                onClick = { onSelectTool(EditorTool.SELECT) },
            )
            ToolbarItem(
                icon = Icons.Filled.Tune,
                label = stringResource(R.string.editor_tool_trim),
                selected = activeTool == EditorTool.TRIM,
                enabled = true,
                testTag = "tool_trim_button",
                onClick = { onSelectTool(EditorTool.TRIM) },
            )
            ToolbarItem(
                icon = Icons.Filled.ContentCut,
                label = stringResource(R.string.editor_tool_split),
                selected = activeTool == EditorTool.SPLIT,
                enabled = true,
                testTag = "tool_split_button",
                onClick = { onSelectTool(EditorTool.SPLIT) },
            )
            ToolbarItem(
                icon = Icons.Filled.TextFields,
                label = stringResource(R.string.editor_tool_text),
                selected = activeTool == EditorTool.TEXT,
                enabled = true,
                testTag = "tool_text_button",
                onClick = { onSelectTool(EditorTool.TEXT) },
            )
            ToolbarItem(
                icon = Icons.Filled.FileUpload,
                label = stringResource(R.string.editor_tool_export),
                selected = false,
                highlight = true,
                enabled = exportEnabled,
                testTag = "tool_export_button",
                onClick = { onSelectTool(EditorTool.EXPORT) },
            )
        }
    }
}

@Composable
private fun ToolbarItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    highlight: Boolean = false,
    onClick: () -> Unit,
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        highlight -> MaterialTheme.colorScheme.onPrimary
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val containerColor = when {
        !enabled && highlight -> MaterialTheme.colorScheme.surfaceContainerHigh
        highlight -> MaterialTheme.colorScheme.primary
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        else -> Color.Transparent
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        border = if (selected && !highlight) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        } else null,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag),
    ) {
        Column(
            modifier = Modifier
                .width(64.dp)
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TextTemplatesDialog(
    onSelectPreset: (TextStylePreset) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.text_menu_templates),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.height(260.dp),
                ) {
                    items(TextStylePreset.entries) { preset ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectPreset(preset) }
                                .testTag("template_${preset.name.lowercase()}"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(58.dp)
                                    .padding(8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }
}

@Composable
private fun RenameProjectDialog(
    currentTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(currentTitle) { mutableStateOf(currentTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.editor_rename_project),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text(stringResource(R.string.editor_rename_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(draft) }, enabled = draft.isNotBlank()) {
                Text(stringResource(R.string.editor_rename_save))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun AddClipInsertDialog(
    selectedClipNumber: Int,
    playheadMs: Long,
    onSelectMode: (ClipInsertMode) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.clip_add_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.clip_add_dialog_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { onSelectMode(ClipInsertMode.AT_END) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("insert_clip_end_button"),
                ) {
                    Text(stringResource(R.string.clip_insert_end))
                }
                OutlinedButton(
                    onClick = { onSelectMode(ClipInsertMode.AFTER_SELECTED) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("insert_clip_after_selected_button"),
                ) {
                    Text(stringResource(R.string.clip_insert_after_selected, selectedClipNumber))
                }
                OutlinedButton(
                    onClick = { onSelectMode(ClipInsertMode.AT_PLAYHEAD) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("insert_clip_playhead_button"),
                ) {
                    Text(stringResource(R.string.clip_insert_at_playhead, TimeFormatter.formatPrecise(playheadMs)))
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    }
}
