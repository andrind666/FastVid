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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.TimecodeTextStyle
import com.fast.vid.model.EditorTool
import com.fast.vid.model.ExportState
import com.fast.vid.model.TimeFormatter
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

    val isExportBusy = state.exportState is ExportState.Preparing ||
        state.exportState is ExportState.Exporting ||
        state.exportState is ExportState.Saving

    val relinkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.relinkSourceVideo(uri)
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startExport()
        }
    }

    // Properly pause player and save playhead when app moves to background.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                viewModel.pausePlayback()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    BackHandler(enabled = true) {
        when {
            isExportBusy -> { /* Block accidental dismissal while exporting; user cancels explicitly */ }
            state.showExportDialog -> viewModel.dismissExportDialog()
            state.showRenameDialog -> viewModel.dismissRenameDialog()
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
            // Compact Top Header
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
                onRenameClick = { viewModel.openRenameDialog() },
            )

            // Video Preview Area (clean, zero floating buttons overlaying the video)
            VideoPreview(
                player = viewModel.exoPlayer,
                videoAspectRatio = state.playbackState.videoAspectRatio,
                isBuffering = state.playbackState.isBuffering,
                isSourceMissing = state.isSourceMissing,
                playbackError = state.playbackState.errorMessage,
                onTogglePlayPause = viewModel::togglePlayPause,
                onRelinkVideo = { relinkLauncher.launch(arrayOf("video/*")) },
                onRetryPlayback = viewModel::retryPlayback,
                modifier = Modifier.weight(1f),
            )

            // Transport & Zoom Strip right underneath the video preview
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

            // Contextual action bar (Trim / Split / Select metadata & actions)
            ContextualToolStrip(
                state = state,
                onResetTrim = viewModel::resetTrim,
                onSplit = viewModel::splitAtPlayhead,
                onDeleteClip = viewModel::deleteSelectedSegment,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Horizontal Interactive Timeline Engine View
            TimelineView(
                segments = state.segments,
                selectedSegmentIndex = state.selectedSegmentIndex,
                activeTool = state.activeTool,
                playheadMs = state.playbackState.currentTimelinePositionMs,
                isPlaying = state.playbackState.isPlaying,
                zoom = state.zoom,
                thumbnails = state.thumbnails,
                onSelectSegment = viewModel::selectSegment,
                onBeginScrub = viewModel::beginScrubbing,
                onScrubToMs = viewModel::scrubToTimelinePosition,
                onEndScrub = viewModel::endScrubbing,
                onTrimStartDrag = viewModel::trimSegmentStart,
                onTrimEndDrag = viewModel::trimSegmentEnd,
                onTrimDragFinished = viewModel::finishTrimDrag,
                onRequestThumbnails = viewModel::requestThumbnails,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Bottom Toolbar: Select, Trim, Split, Export
            EditorBottomToolbar(
                activeTool = state.activeTool,
                exportEnabled = !state.isSourceMissing,
                onSelectTool = viewModel::selectTool,
            )
        }
    }

    if (state.showExportDialog && state.project != null) {
        val project = state.project!!
        ExportDialog(
            exportState = state.exportState,
            outputDurationMs = state.totalTimelineDurationMs,
            clipCount = state.segments.size,
            width = project.displayWidth,
            height = project.displayHeight,
            onStartExport = {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        viewModel.startExport()
                    } else {
                        legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }
                } else {
                    viewModel.startExport()
                }
            },
            onCancelExport = viewModel::cancelExport,
            onDismiss = viewModel::dismissExportDialog,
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
        stringResource(
            R.string.editor_source_info_fps,
            width,
            height,
            fpsFormatted,
            TimeFormatter.formatMmSs(durationMs),
        )
    } else {
        stringResource(
            R.string.editor_source_info,
            width,
            height,
            TimeFormatter.formatMmSs(durationMs),
        )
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
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Current / Total timecode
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

            // Center Play/Pause + 1s step buttons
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
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (isPlaying) R.string.editor_pause else R.string.editor_play
                                ),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(24.dp),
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

            // Zoom controls on right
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
                        modifier = Modifier.size(20.dp),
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
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextualToolStrip(
    state: EditorUiState,
    onResetTrim: () -> Unit,
    onSplit: () -> Unit,
    onDeleteClip: () -> Unit,
) {
    val selected = state.selectedSegment

    AnimatedVisibility(
        visible = true,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
    ) {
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
                        Text(
                            text = stringResource(
                                R.string.editor_select_hint,
                                state.segments.size,
                                TimeFormatter.formatPrecise(state.totalTimelineDurationMs),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.segments.size > 1) {
                            TextButton(
                                onClick = onDeleteClip,
                                modifier = Modifier.testTag("delete_clip_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.editor_delete_clip),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelMedium,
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
                        } else {
                            ""
                        }
                        Text(
                            text = trimText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.primary,
                            ),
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
                            color = if (state.canSplitAtPlayhead) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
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
                            Icon(
                                imageVector = Icons.Filled.ContentCut,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.editor_tool_split),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    EditorTool.EXPORT -> {
                        Spacer(modifier = Modifier.width(1.dp))
                    }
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
                .padding(horizontal = 8.dp, vertical = 6.dp),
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
        } else {
            null
        },
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag),
    ) {
        Column(
            modifier = Modifier
                .width(74.dp)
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
            Button(
                onClick = { onConfirm(draft) },
                enabled = draft.isNotBlank(),
            ) {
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
