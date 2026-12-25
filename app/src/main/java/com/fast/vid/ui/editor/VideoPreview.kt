package com.fast.vid.ui.editor

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import com.fast.vid.engine.TextOverlayEngine
import com.fast.vid.media.TextOverlayRenderer
import com.fast.vid.model.TextOverlayItem
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Displays the active Media3 ExoPlayer surface together with real-time synchronized text,
 * subtitle, and lyric overlays rendered via the exact same TextOverlayRenderer used in Export.
 * Supports tap-to-select and smooth drag gestures to reposition text layers directly on preview.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPreview(
    player: ExoPlayer?,
    videoAspectRatio: Float,
    isBuffering: Boolean,
    isSourceMissing: Boolean,
    playbackError: String?,
    textOverlays: List<TextOverlayItem>,
    selectedTextId: String?,
    timelinePositionMs: Long,
    textOverlayRenderer: TextOverlayRenderer,
    onTogglePlayPause: () -> Unit,
    onSelectTextOverlay: (String?) -> Unit,
    onDragTextOverlay: (id: String, deltaNormX: Float, deltaNormY: Float) -> Unit,
    onDragTextOverlayEnd: () -> Unit,
    onRelinkVideo: () -> Unit,
    onRetryPlayback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeRatio = videoAspectRatio.coerceIn(0.45f, 2.5f)
    val latestOverlays by rememberUpdatedState(textOverlays)
    val latestSelectedId by rememberUpdatedState(selectedTextId)
    val latestPositionMs by rememberUpdatedState(timelinePositionMs)
    val latestOnSelect by rememberUpdatedState(onSelectTextOverlay)
    val latestOnDrag by rememberUpdatedState(onDragTextOverlay)
    val latestOnDragEnd by rememberUpdatedState(onDragTextOverlayEnd)
    val latestOnTogglePlay by rememberUpdatedState(onTogglePlayPause)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isSourceMissing -> {
                UnavailableSourceCard(
                    title = stringResource(R.string.editor_missing_banner_title),
                    body = stringResource(R.string.editor_missing_banner_body),
                    actionLabel = stringResource(R.string.action_relink_video),
                    icon = Icons.Filled.FolderOpen,
                    onAction = onRelinkVideo,
                )
            }

            playbackError != null -> {
                UnavailableSourceCard(
                    title = stringResource(R.string.error_video_unreadable),
                    body = playbackError,
                    actionLabel = stringResource(R.string.action_retry),
                    icon = Icons.Filled.WarningAmber,
                    onAction = onRetryPlayback,
                )
            }

            player != null -> {
                Box(
                    modifier = Modifier
                        .aspectRatio(safeRatio, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black)
                        .testTag("video_preview_surface"),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                setShutterBackgroundColor(android.graphics.Color.BLACK)
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                this.player = player
                            }
                        },
                        update = { playerView ->
                            if (playerView.player !== player) {
                                playerView.player = player
                            }
                        },
                        onRelease = { playerView ->
                            playerView.player = null
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Real-time synchronized text/subtitle/lyric Canvas overlay with touch drag
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val nx = offset.x / w
                                    val ny = offset.y / h
                                    val visible = TextOverlayEngine.visibleOverlaysAt(
                                        latestOverlays,
                                        latestPositionMs,
                                    ).reversed()
                                    val hit = visible.firstOrNull { item ->
                                        hypot(nx - item.positionX, ny - item.positionY) <= 0.22f
                                    }
                                    if (hit != null) {
                                        latestOnSelect(hit.id)
                                    } else if (latestSelectedId != null) {
                                        latestOnSelect(null)
                                    } else {
                                        latestOnTogglePlay()
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                var draggingId: String? = null
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val nx = startOffset.x / w
                                        val ny = startOffset.y / h
                                        val visible = TextOverlayEngine.visibleOverlaysAt(
                                            latestOverlays,
                                            latestPositionMs,
                                        ).reversed()
                                        val target = visible.firstOrNull { it.id == latestSelectedId }
                                            ?.takeIf { hypot(nx - it.positionX, ny - it.positionY) <= 0.30f }
                                            ?: visible.firstOrNull { hypot(nx - it.positionX, ny - it.positionY) <= 0.24f }
                                        draggingId = target?.id
                                        if (target != null && target.id != latestSelectedId) {
                                            latestOnSelect(target.id)
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        val id = draggingId ?: return@detectDragGestures
                                        change.consume()
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        latestOnDrag(id, dragAmount.x / w, dragAmount.y / h)
                                    },
                                    onDragEnd = {
                                        if (draggingId != null) {
                                            draggingId = null
                                            latestOnDragEnd()
                                        }
                                    },
                                    onDragCancel = {
                                        if (draggingId != null) {
                                            draggingId = null
                                            latestOnDragEnd()
                                        }
                                    },
                                )
                            },
                    ) {
                        textOverlayRenderer.drawOverlays(
                            canvas = drawContext.canvas.nativeCanvas,
                            width = size.width.roundToInt(),
                            height = size.height.roundToInt(),
                            overlays = textOverlays,
                            timelinePositionMs = timelinePositionMs,
                            selectedId = selectedTextId,
                        )
                    }

                    if (isBuffering) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
            }

            else -> {
                Box(
                    modifier = Modifier
                        .aspectRatio(safeRatio, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.BrokenImage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UnavailableSourceCard(
    title: String,
    body: String,
    actionLabel: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onAction: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
        modifier = Modifier.padding(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .testTag("relink_video_button"),
            ) {
                Text(actionLabel)
            }
        }
    }
}
