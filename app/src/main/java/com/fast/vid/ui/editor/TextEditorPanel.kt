package com.fast.vid.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.TimecodeTextStyle
import com.fast.vid.media.FontManager
import com.fast.vid.model.FontOption
import com.fast.vid.model.TextAlignMode
import com.fast.vid.model.TextAnimationType
import com.fast.vid.model.TextOverlayItem
import com.fast.vid.model.TextStylePreset
import com.fast.vid.model.TimeFormatter
import com.fast.vid.model.applyPreset
import java.util.Locale
import kotlin.math.roundToInt

enum class TextEditorTab(val labelRes: Int) {
    EDIT(R.string.text_tab_edit),
    FONT(R.string.text_tab_font),
    STYLE(R.string.text_tab_style),
    ANIMATION(R.string.text_tab_animation),
    POSITION(R.string.text_tab_position),
    DURATION(R.string.text_tab_duration),
}

private val STUDIO_SWATCHES = listOf(
    0xFFFFFFFFL, 0xFF111318L, 0xFF00E5FFL, 0xFFFFEB3BL,
    0xFFFF5C6CL, 0xFF2EE6A6L, 0xFFB388FFL, 0xFFFF9100L,
    0xFFFDF6E3L, 0xFF00B8D4L,
)

/**
 * Compact dark studio inspector panel shown when a text/subtitle/lyric layer is selected.
 */
@Composable
fun TextEditorPanel(
    item: TextOverlayItem,
    fonts: List<FontOption>,
    fontManager: FontManager,
    totalDurationMs: Long,
    currentPlayheadMs: Long,
    initialTab: TextEditorTab = TextEditorTab.EDIT,
    onUpdate: (TextOverlayItem) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onMoveLayerForward: () -> Unit,
    onMoveLayerBackward: () -> Unit,
    onToggleFavoriteFont: (FontOption) -> Unit,
    onImportFontClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTab by remember(item.id, initialTab) { mutableStateOf(initialTab) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("text_editor_panel"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top action bar: Duplicate, Layer ordering, Delete, Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onDuplicate,
                        modifier = Modifier.testTag("text_duplicate_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = stringResource(R.string.action_duplicate),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onMoveLayerForward,
                        modifier = Modifier.testTag("text_layer_up_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ArrowUpward,
                            contentDescription = stringResource(R.string.text_layer_up),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onMoveLayerBackward,
                        modifier = Modifier.testTag("text_layer_down_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ArrowDownward,
                            contentDescription = stringResource(R.string.text_layer_down),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("text_delete_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("text_panel_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Tab Strip: Edit | Font | Style | Animation | Position | Duration
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TextEditorTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    FilterChip(
                        selected = selected,
                        onClick = { activeTab = tab },
                        label = {
                            Text(
                                text = stringResource(tab.labelRes),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.testTag("text_tab_${tab.name.lowercase()}"),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Active Tab Content (scrollable, bounded height so preview stays visible!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 210.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (activeTab) {
                    TextEditorTab.EDIT -> EditTabContent(item = item, onUpdate = onUpdate)
                    TextEditorTab.FONT -> FontTabContent(
                        item = item,
                        fonts = fonts,
                        fontManager = fontManager,
                        onUpdate = onUpdate,
                        onToggleFavoriteFont = onToggleFavoriteFont,
                        onImportFontClick = onImportFontClick,
                    )
                    TextEditorTab.STYLE -> StyleTabContent(item = item, onUpdate = onUpdate)
                    TextEditorTab.ANIMATION -> AnimationTabContent(item = item, onUpdate = onUpdate)
                    TextEditorTab.POSITION -> PositionTabContent(item = item, onUpdate = onUpdate)
                    TextEditorTab.DURATION -> DurationTabContent(
                        item = item,
                        totalDurationMs = totalDurationMs,
                        currentPlayheadMs = currentPlayheadMs,
                        onUpdate = onUpdate,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditTabContent(
    item: TextOverlayItem,
    onUpdate: (TextOverlayItem) -> Unit,
) {
    OutlinedTextField(
        value = item.text,
        onValueChange = { onUpdate(item.copy(text = it)) },
        label = { Text(stringResource(R.string.text_input_label)) },
        maxLines = 4,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("text_content_input"),
    )
    Text(
        text = stringResource(R.string.text_drag_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun FontTabContent(
    item: TextOverlayItem,
    fonts: List<FontOption>,
    fontManager: FontManager,
    onUpdate: (TextOverlayItem) -> Unit,
    onToggleFavoriteFont: (FontOption) -> Unit,
    onImportFontClick: () -> Unit,
) {
    // Bold / Italic / Underline + Alignment Row
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ToggleIconButton(
                icon = Icons.Filled.FormatBold,
                contentDesc = "Bold",
                active = item.isBold,
                onClick = { onUpdate(item.copy(isBold = !item.isBold)) },
            )
            ToggleIconButton(
                icon = Icons.Filled.FormatItalic,
                contentDesc = "Italic",
                active = item.isItalic,
                onClick = { onUpdate(item.copy(isItalic = !item.isItalic)) },
            )
            ToggleIconButton(
                icon = Icons.Filled.FormatUnderlined,
                contentDesc = "Underline",
                active = item.isUnderline,
                onClick = { onUpdate(item.copy(isUnderline = !item.isUnderline)) },
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ToggleIconButton(
                icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                contentDesc = "Align Left",
                active = item.alignment == TextAlignMode.LEFT,
                onClick = { onUpdate(item.copy(alignment = TextAlignMode.LEFT)) },
            )
            ToggleIconButton(
                icon = Icons.Filled.FormatAlignCenter,
                contentDesc = "Align Center",
                active = item.alignment == TextAlignMode.CENTER,
                onClick = { onUpdate(item.copy(alignment = TextAlignMode.CENTER)) },
            )
            ToggleIconButton(
                icon = Icons.AutoMirrored.Filled.FormatAlignRight,
                contentDesc = "Align Right",
                active = item.alignment == TextAlignMode.RIGHT,
                onClick = { onUpdate(item.copy(alignment = TextAlignMode.RIGHT)) },
            )
        }
    }

    // Font Size slider
    LabeledSlider(
        label = "Size",
        valueText = "${item.fontSizeSp.roundToInt()} sp",
        value = item.fontSizeSp,
        valueRange = 12f..64f,
        onValueChange = { onUpdate(item.copy(fontSizeSp = it)) },
    )

    // Font Weight quick chips
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Weight",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        listOf(400 to "Regular", 500 to "Med", 600 to "Semi", 700 to "Bold").forEach { (w, lbl) ->
            FilterChip(
                selected = item.fontWeight == w,
                onClick = { onUpdate(item.copy(fontWeight = w, isBold = w >= 700)) },
                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
            )
        }
    }

    // Import TTF/OTF row
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.text_all_fonts),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = onImportFontClick,
            modifier = Modifier.testTag("import_font_button"),
        ) {
            Icon(
                imageVector = Icons.Filled.UploadFile,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.text_import_font),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }

    // Live-preview font cards
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        fonts.forEach { option ->
            val selected = option.key == item.fontKey
            val previewFamily = remember(option.key, option.customFilePath) {
                FontFamily(fontManager.getBaseTypeface(option.key))
            }
            Surface(
                color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                else MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onUpdate(item.copy(fontKey = option.key)) }
                    .testTag("font_option_${option.key}"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = option.displayName,
                            fontFamily = previewFamily,
                            fontSize = 16.sp,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (option.isCustom) {
                            Text(
                                text = "Imported font",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = { onToggleFavoriteFont(option) }) {
                        Icon(
                            imageVector = if (option.isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = "Favorite font",
                            tint = if (option.isFavorite) Color(0xFFFFD54F)
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleTabContent(
    item: TextOverlayItem,
    onUpdate: (TextOverlayItem) -> Unit,
) {
    // 8 Style Presets
    Text(
        text = stringResource(R.string.text_presets_title),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TextStylePreset.entries.forEach { preset ->
            FilterChip(
                selected = false,
                onClick = { onUpdate(item.applyPreset(preset)) },
                label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("style_preset_${preset.name.lowercase()}"),
            )
        }
    }

    // Text Color Swatches
    ColorSwatchRow(
        label = "Text Color",
        selectedArgb = item.textColorArgb,
        onSelect = { onUpdate(item.copy(textColorArgb = it)) },
    )

    // Background Toggle & Settings
    ToggleRow(
        label = "Background",
        checked = item.backgroundEnabled,
        onCheckedChange = { onUpdate(item.copy(backgroundEnabled = it)) },
    )
    if (item.backgroundEnabled) {
        ColorSwatchRow(
            label = "BG Color",
            selectedArgb = item.backgroundColorArgb,
            onSelect = { onUpdate(item.copy(backgroundColorArgb = it)) },
        )
        LabeledSlider(
            label = "BG Opacity",
            valueText = "${(item.backgroundOpacity * 100).roundToInt()}%",
            value = item.backgroundOpacity,
            valueRange = 0.05f..1f,
            onValueChange = { onUpdate(item.copy(backgroundOpacity = it)) },
        )
        LabeledSlider(
            label = "Padding",
            valueText = "${item.paddingDp.roundToInt()} dp",
            value = item.paddingDp,
            valueRange = 2f..28f,
            onValueChange = { onUpdate(item.copy(paddingDp = it)) },
        )
        ToggleRow(
            label = "Rounded Corners",
            checked = item.backgroundRounded,
            onCheckedChange = { onUpdate(item.copy(backgroundRounded = it)) },
        )
    }

    // Stroke / Outline
    ToggleRow(
        label = "Stroke / Outline",
        checked = item.strokeEnabled,
        onCheckedChange = { onUpdate(item.copy(strokeEnabled = it)) },
    )
    if (item.strokeEnabled) {
        ColorSwatchRow(
            label = "Outline Color",
            selectedArgb = item.strokeColorArgb,
            onSelect = { onUpdate(item.copy(strokeColorArgb = it)) },
        )
        LabeledSlider(
            label = "Outline Width",
            valueText = String.format(Locale.US, "%.1f dp", item.strokeWidthDp),
            value = item.strokeWidthDp,
            valueRange = 0.5f..8f,
            onValueChange = { onUpdate(item.copy(strokeWidthDp = it)) },
        )
    }

    // Shadow
    ToggleRow(
        label = "Shadow",
        checked = item.shadowEnabled,
        onCheckedChange = { onUpdate(item.copy(shadowEnabled = it)) },
    )
    if (item.shadowEnabled) {
        LabeledSlider(
            label = "Shadow Blur",
            valueText = "${item.shadowRadiusDp.roundToInt()} dp",
            value = item.shadowRadiusDp,
            valueRange = 1f..16f,
            onValueChange = { onUpdate(item.copy(shadowRadiusDp = it)) },
        )
    }

    // Glow
    ToggleRow(
        label = "Glow",
        checked = item.glowEnabled,
        onCheckedChange = { onUpdate(item.copy(glowEnabled = it)) },
    )
    if (item.glowEnabled) {
        ColorSwatchRow(
            label = "Glow Color",
            selectedArgb = item.glowColorArgb,
            onSelect = { onUpdate(item.copy(glowColorArgb = it)) },
        )
        LabeledSlider(
            label = "Glow Radius",
            valueText = "${item.glowRadiusDp.roundToInt()} dp",
            value = item.glowRadiusDp,
            valueRange = 2f..20f,
            onValueChange = { onUpdate(item.copy(glowRadiusDp = it)) },
        )
    }

    // Letter & Line Spacing
    LabeledSlider(
        label = "Letter Spacing",
        valueText = String.format(Locale.US, "%.2f", item.letterSpacing),
        value = item.letterSpacing,
        valueRange = -0.05f..0.35f,
        onValueChange = { onUpdate(item.copy(letterSpacing = it)) },
    )
    LabeledSlider(
        label = "Line Spacing",
        valueText = String.format(Locale.US, "%.2fx", item.lineSpacingMultiplier),
        value = item.lineSpacingMultiplier,
        valueRange = 0.85f..2.0f,
        onValueChange = { onUpdate(item.copy(lineSpacingMultiplier = it)) },
    )
}

@Composable
private fun AnimationTabContent(
    item: TextOverlayItem,
    onUpdate: (TextOverlayItem) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TextAnimationType.entries.forEach { anim ->
            FilterChip(
                selected = item.animationType == anim,
                onClick = { onUpdate(item.copy(animationType = anim)) },
                label = { Text(anim.label, style = MaterialTheme.typography.labelSmall) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.testTag("anim_${anim.name.lowercase()}"),
            )
        }
    }

    if (item.animationType != TextAnimationType.NONE) {
        val maxAnim = minOf(item.durationMs.coerceAtLeast(300L), 2_000L).toFloat()
        LabeledSlider(
            label = "Animation Duration",
            valueText = "${item.animationDurationMs} ms",
            value = item.animationDurationMs.toFloat().coerceIn(100f, maxAnim),
            valueRange = 100f..maxAnim,
            onValueChange = { onUpdate(item.copy(animationDurationMs = it.toLong())) },
        )
    }
}

@Composable
private fun PositionTabContent(
    item: TextOverlayItem,
    onUpdate: (TextOverlayItem) -> Unit,
) {
    LabeledSlider(
        label = "Horizontal (X)",
        valueText = "${(item.positionX * 100).roundToInt()}%",
        value = item.positionX,
        valueRange = 0.05f..0.95f,
        onValueChange = { onUpdate(item.copy(positionX = it)) },
    )
    LabeledSlider(
        label = "Vertical (Y)",
        valueText = "${(item.positionY * 100).roundToInt()}%",
        value = item.positionY,
        valueRange = 0.05f..0.95f,
        onValueChange = { onUpdate(item.copy(positionY = it)) },
    )
    LabeledSlider(
        label = "Rotation",
        valueText = "${item.rotationDegrees.roundToInt()}°",
        value = item.rotationDegrees,
        valueRange = -180f..180f,
        onValueChange = { onUpdate(item.copy(rotationDegrees = it)) },
    )
    LabeledSlider(
        label = "Opacity",
        valueText = "${(item.opacity * 100).roundToInt()}%",
        value = item.opacity,
        valueRange = 0.1f..1f,
        onValueChange = { onUpdate(item.copy(opacity = it)) },
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { onUpdate(item.copy(positionX = 0.5f)) },
            modifier = Modifier.weight(1f),
        ) { Text(stringResource(R.string.text_center_x), style = MaterialTheme.typography.labelMedium) }
        OutlinedButton(
            onClick = { onUpdate(item.copy(positionY = 0.5f)) },
            modifier = Modifier.weight(1f),
        ) { Text(stringResource(R.string.text_center_y), style = MaterialTheme.typography.labelMedium) }
        OutlinedButton(
            onClick = { onUpdate(item.copy(positionX = 0.5f, positionY = 0.5f, rotationDegrees = 0f, opacity = 1f)) },
            modifier = Modifier.weight(1f),
        ) { Text(stringResource(R.string.text_reset_transform), style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun DurationTabContent(
    item: TextOverlayItem,
    totalDurationMs: Long,
    currentPlayheadMs: Long,
    onUpdate: (TextOverlayItem) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "Start: ${TimeFormatter.formatMillis(item.startMs)}",
            style = TimecodeTextStyle.copy(color = MaterialTheme.colorScheme.onSurface),
        )
        Text(
            text = "End: ${TimeFormatter.formatMillis(item.endMs)}",
            style = TimecodeTextStyle.copy(color = MaterialTheme.colorScheme.onSurface),
        )
        Text(
            text = TimeFormatter.formatPrecise(item.durationMs),
            style = TimecodeTextStyle.copy(
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedButton(
            onClick = {
                val nextStart = (item.startMs - 500L).coerceAtLeast(0L)
                onUpdate(item.copy(startMs = nextStart))
            },
            modifier = Modifier.weight(1f),
        ) { Text("Start -0.5s", style = MaterialTheme.typography.labelSmall) }
        OutlinedButton(
            onClick = {
                val nextStart = currentPlayheadMs.coerceIn(0L, (item.endMs - 300L).coerceAtLeast(0L))
                onUpdate(item.copy(startMs = nextStart))
            },
            modifier = Modifier.weight(1f),
        ) { Text("Start=Head", style = MaterialTheme.typography.labelSmall) }
        OutlinedButton(
            onClick = {
                val nextStart = (item.startMs + 500L).coerceAtMost((item.endMs - 300L).coerceAtLeast(0L))
                onUpdate(item.copy(startMs = nextStart))
            },
            modifier = Modifier.weight(1f),
        ) { Text("Start +0.5s", style = MaterialTheme.typography.labelSmall) }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedButton(
            onClick = {
                val nextEnd = (item.endMs - 500L).coerceAtLeast(item.startMs + 300L)
                onUpdate(item.copy(endMs = nextEnd))
            },
            modifier = Modifier.weight(1f),
        ) { Text("End -0.5s", style = MaterialTheme.typography.labelSmall) }
        OutlinedButton(
            onClick = {
                val nextEnd = currentPlayheadMs.coerceIn(item.startMs + 300L, totalDurationMs.coerceAtLeast(item.startMs + 300L))
                onUpdate(item.copy(endMs = nextEnd))
            },
            modifier = Modifier.weight(1f),
        ) { Text("End=Head", style = MaterialTheme.typography.labelSmall) }
        OutlinedButton(
            onClick = {
                val nextEnd = (item.endMs + 500L).coerceAtMost(totalDurationMs.coerceAtLeast(item.startMs + 300L))
                onUpdate(item.copy(endMs = nextEnd))
            },
            modifier = Modifier.weight(1f),
        ) { Text("End +0.5s", style = MaterialTheme.typography.labelSmall) }
    }
}

@Composable
private fun ToggleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDesc: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(
                    color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    shape = RoundedCornerShape(8.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDesc,
                tint = if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
            ),
            modifier = Modifier.height(28.dp),
        )
    }
}

@Composable
private fun ColorSwatchRow(
    label: String,
    selectedArgb: Long,
    onSelect: (Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            STUDIO_SWATCHES.forEach { argb ->
                val isSelected = argb == selectedArgb
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(argb.toInt()))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.25f),
                            shape = CircleShape,
                        )
                        .clickable { onSelect(argb) },
                )
            }
        }
    }
}
