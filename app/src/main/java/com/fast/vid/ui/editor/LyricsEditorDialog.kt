package com.fast.vid.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.ui.theme.TimecodeTextStyle
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextOverlayKind
import com.fast.vid.model.TimeFormatter

/**
 * Batch manual editor for correcting recognized subtitles, lyrics, and their exact timestamps.
 */
@Composable
fun LyricsEditorDialog(
    items: List<TextOverlayItem>,
    totalDurationMs: Long,
    onUpdateItem: (TextOverlayItem) -> Unit,
    onDeleteItem: (String) -> Unit,
    onSeekTo: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val captionItems = items
        .filter { it.kind == TextOverlayKind.SUBTITLE || it.kind == TextOverlayKind.LYRICS }
        .sortedBy { it.startMs }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.lyrics_editor_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (captionItems.isEmpty()) {
                    Text(
                        text = stringResource(R.string.lyrics_editor_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(captionItems, key = { it.id }) { line ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        TextButton(onClick = { onSeekTo(line.startMs) }) {
                                            Text(
                                                text = "${TimeFormatter.formatPrecise(line.startMs)} → ${TimeFormatter.formatPrecise(line.endMs)}",
                                                style = TimecodeTextStyle.copy(color = MaterialTheme.colorScheme.primary),
                                            )
                                        }
                                        IconButton(onClick = { onDeleteItem(line.id) }) {
                                            Icon(
                                                imageVector = Icons.Filled.DeleteOutline,
                                                contentDescription = stringResource(R.string.action_delete),
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = line.text,
                                        onValueChange = { onUpdateItem(line.copy(text = it)) },
                                        singleLine = false,
                                        maxLines = 2,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                onUpdateItem(line.copy(startMs = (line.startMs - 200L).coerceAtLeast(0L)))
                                            },
                                            modifier = Modifier.weight(1f),
                                        ) { Text("-0.2s", style = MaterialTheme.typography.labelSmall) }
                                        OutlinedButton(
                                            onClick = {
                                                onUpdateItem(
                                                    line.copy(
                                                        startMs = (line.startMs + 200L).coerceAtMost((line.endMs - 300L).coerceAtLeast(0L))
                                                    )
                                                )
                                            },
                                            modifier = Modifier.weight(1f),
                                        ) { Text("+0.2s", style = MaterialTheme.typography.labelSmall) }
                                        OutlinedButton(
                                            onClick = {
                                                onUpdateItem(
                                                    line.copy(
                                                        endMs = (line.endMs - 200L).coerceAtLeast(line.startMs + 300L)
                                                    )
                                                )
                                            },
                                            modifier = Modifier.weight(1f),
                                        ) { Text("End-", style = MaterialTheme.typography.labelSmall) }
                                        OutlinedButton(
                                            onClick = {
                                                onUpdateItem(
                                                    line.copy(
                                                        endMs = (line.endMs + 200L).coerceAtMost(totalDurationMs.coerceAtLeast(line.startMs + 300L))
                                                    )
                                                )
                                            },
                                            modifier = Modifier.weight(1f),
                                        ) { Text("End+", style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.action_done))
                }
            }
        }
    }
}
