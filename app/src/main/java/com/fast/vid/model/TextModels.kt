package com.fast.vid.model

import java.util.UUID

enum class TextOverlayKind {
    MANUAL,
    SUBTITLE,
    LYRICS,
}

enum class TextAlignMode {
    LEFT,
    CENTER,
    RIGHT,
}

enum class TextAnimationType(val label: String) {
    NONE("None"),
    FADE_IN("Fade In"),
    FADE_OUT("Fade Out"),
    SLIDE_UP("Slide Up"),
    SLIDE_DOWN("Slide Down"),
    ZOOM_IN("Zoom In"),
    ZOOM_OUT("Zoom Out"),
}

enum class TextStylePreset(val label: String) {
    CLASSIC_SUBTITLE("Classic Subtitle"),
    BOLD_SUBTITLE("Bold Subtitle"),
    MODERN("Modern"),
    MINIMAL("Minimal"),
    CINEMATIC("Cinematic"),
    KARAOKE("Karaoke"),
    LYRICS("Lyrics"),
    SOCIAL_MEDIA("Social Media"),
}

/**
 * Complete persistent representation of a text, subtitle, or lyric overlay layer.
 * Positions (positionX, positionY) are normalized 0..1 relative to the video frame so
 * preview and Media3 Transformer export match identically at any resolution.
 */
data class TextOverlayItem(
    val id: String = UUID.randomUUID().toString(),
    val kind: TextOverlayKind = TextOverlayKind.MANUAL,
    val text: String = "Your text",
    val startMs: Long = 0L,
    val endMs: Long = 3_000L,
    val layerOrder: Int = 0,
    val positionX: Float = 0.5f,
    val positionY: Float = 0.5f,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 1f,
    val fontKey: String = "plus_jakarta_sans",
    val fontSizeSp: Float = 26f,
    val fontWeight: Int = 600,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val isUnderline: Boolean = false,
    val alignment: TextAlignMode = TextAlignMode.CENTER,
    val letterSpacing: Float = 0f,
    val lineSpacingMultiplier: Float = 1.15f,
    val textColorArgb: Long = 0xFFFFFFFFL,
    val backgroundEnabled: Boolean = false,
    val backgroundColorArgb: Long = 0xFF000000L,
    val backgroundOpacity: Float = 0.65f,
    val backgroundRounded: Boolean = true,
    val paddingDp: Float = 10f,
    val strokeEnabled: Boolean = false,
    val strokeColorArgb: Long = 0xFF000000L,
    val strokeWidthDp: Float = 2.5f,
    val shadowEnabled: Boolean = true,
    val shadowColorArgb: Long = 0xCC000000L,
    val shadowRadiusDp: Float = 4f,
    val glowEnabled: Boolean = false,
    val glowColorArgb: Long = 0xFF00E5FFL,
    val glowRadiusDp: Float = 8f,
    val animationType: TextAnimationType = TextAnimationType.NONE,
    val animationDurationMs: Long = 450L,
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Font entry shown inside the Font Selector (bundled Google Font, system fallback, or imported TTF/OTF).
 */
data class FontOption(
    val key: String,
    val displayName: String,
    val isCustom: Boolean = false,
    val customFilePath: String? = null,
    val isFavorite: Boolean = false,
)

/**
 * Language option for on-device / system SpeechRecognizer.
 */
data class RecognitionLanguage(
    val tag: String,
    val displayName: String,
) {
    companion object {
        val SUPPORTED = listOf(
            RecognitionLanguage("id-ID", "Indonesia"),
            RecognitionLanguage("en-US", "English"),
            RecognitionLanguage("ms-MY", "Melayu"),
            RecognitionLanguage("jv-ID", "Jawa"),
            RecognitionLanguage("ja-JP", "日本語"),
            RecognitionLanguage("ko-KR", "한국어"),
            RecognitionLanguage("es-ES", "Español"),
            RecognitionLanguage("ar-SA", "العربية"),
        )
    }
}

/**
 * Real-time workflow state for Auto Subtitle / Auto Lyrics recognition.
 */
sealed interface TranscriptionState {
    data object Idle : TranscriptionState
    data object ExtractingAudio : TranscriptionState
    data class Recognizing(val progressPercent: Int) : TranscriptionState
    data class ListeningLive(val partialText: String, val capturedCount: Int) : TranscriptionState
    data class Success(val count: Int, val mode: TextOverlayKind) : TranscriptionState
    data class Error(val message: String) : TranscriptionState
}

/**
 * Applies any of the 8 built-in FastVid text style presets while preserving content, id, and timing.
 */
fun TextOverlayItem.applyPreset(preset: TextStylePreset): TextOverlayItem = when (preset) {
    TextStylePreset.CLASSIC_SUBTITLE -> copy(
        fontKey = "inter",
        fontSizeSp = 19f,
        fontWeight = 500,
        isBold = false,
        isItalic = false,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.01f,
        lineSpacingMultiplier = 1.2f,
        textColorArgb = 0xFFFFFFFFL,
        backgroundEnabled = true,
        backgroundColorArgb = 0xFF000000L,
        backgroundOpacity = 0.68f,
        backgroundRounded = true,
        paddingDp = 8f,
        strokeEnabled = false,
        shadowEnabled = false,
        glowEnabled = false,
        positionY = 0.84f,
    )

    TextStylePreset.BOLD_SUBTITLE -> copy(
        fontKey = "bebas_neue",
        fontSizeSp = 28f,
        fontWeight = 700,
        isBold = true,
        isItalic = false,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.03f,
        lineSpacingMultiplier = 1.05f,
        textColorArgb = 0xFFFFEB3BL,
        backgroundEnabled = false,
        strokeEnabled = true,
        strokeColorArgb = 0xFF000000L,
        strokeWidthDp = 3.5f,
        shadowEnabled = true,
        shadowColorArgb = 0xE6000000L,
        shadowRadiusDp = 5f,
        glowEnabled = false,
        positionY = 0.82f,
    )

    TextStylePreset.MODERN -> copy(
        fontKey = "montserrat",
        fontSizeSp = 24f,
        fontWeight = 700,
        isBold = true,
        isItalic = false,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.02f,
        lineSpacingMultiplier = 1.1f,
        textColorArgb = 0xFFFFFFFFL,
        backgroundEnabled = true,
        backgroundColorArgb = 0xFF00B8D4L,
        backgroundOpacity = 0.90f,
        backgroundRounded = true,
        paddingDp = 12f,
        strokeEnabled = false,
        shadowEnabled = true,
        shadowColorArgb = 0x80000000L,
        shadowRadiusDp = 6f,
        glowEnabled = false,
    )

    TextStylePreset.MINIMAL -> copy(
        fontKey = "inter",
        fontSizeSp = 18f,
        fontWeight = 400,
        isBold = false,
        isItalic = false,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.08f,
        lineSpacingMultiplier = 1.25f,
        textColorArgb = 0xFFF4F6FAL,
        backgroundEnabled = false,
        strokeEnabled = false,
        shadowEnabled = true,
        shadowColorArgb = 0x99000000L,
        shadowRadiusDp = 3f,
        glowEnabled = false,
    )

    TextStylePreset.CINEMATIC -> copy(
        fontKey = "playfair_display",
        fontSizeSp = 25f,
        fontWeight = 600,
        isBold = false,
        isItalic = true,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.06f,
        lineSpacingMultiplier = 1.2f,
        textColorArgb = 0xFFFDF6E3L,
        backgroundEnabled = false,
        strokeEnabled = false,
        shadowEnabled = true,
        shadowColorArgb = 0xCC000000L,
        shadowRadiusDp = 8f,
        glowEnabled = false,
        animationType = TextAnimationType.FADE_IN,
        animationDurationMs = 700L,
    )

    TextStylePreset.KARAOKE -> copy(
        fontKey = "oswald",
        fontSizeSp = 27f,
        fontWeight = 700,
        isBold = true,
        isItalic = false,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.03f,
        lineSpacingMultiplier = 1.1f,
        textColorArgb = 0xFF00E5FFL,
        backgroundEnabled = true,
        backgroundColorArgb = 0xFF0F1117L,
        backgroundOpacity = 0.55f,
        backgroundRounded = true,
        paddingDp = 10f,
        strokeEnabled = true,
        strokeColorArgb = 0xFF002026L,
        strokeWidthDp = 2.5f,
        shadowEnabled = false,
        glowEnabled = true,
        glowColorArgb = 0xFF00E5FFL,
        glowRadiusDp = 10f,
        animationType = TextAnimationType.ZOOM_IN,
        animationDurationMs = 300L,
        positionY = 0.80f,
    )

    TextStylePreset.LYRICS -> copy(
        fontKey = "caveat",
        fontSizeSp = 30f,
        fontWeight = 600,
        isBold = false,
        isItalic = false,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.01f,
        lineSpacingMultiplier = 1.15f,
        textColorArgb = 0xFFFFFFFFL,
        backgroundEnabled = false,
        strokeEnabled = false,
        shadowEnabled = true,
        shadowColorArgb = 0xB3000000L,
        shadowRadiusDp = 6f,
        glowEnabled = true,
        glowColorArgb = 0xFFB388FFL,
        glowRadiusDp = 8f,
        animationType = TextAnimationType.SLIDE_UP,
        animationDurationMs = 420L,
        positionY = 0.78f,
    )

    TextStylePreset.SOCIAL_MEDIA -> copy(
        fontKey = "bebas_neue",
        fontSizeSp = 32f,
        fontWeight = 700,
        isBold = true,
        isItalic = false,
        isUnderline = false,
        alignment = TextAlignMode.CENTER,
        letterSpacing = 0.04f,
        lineSpacingMultiplier = 1.05f,
        textColorArgb = 0xFF111318L,
        backgroundEnabled = true,
        backgroundColorArgb = 0xFFFFFFFFL,
        backgroundOpacity = 0.96f,
        backgroundRounded = true,
        paddingDp = 12f,
        strokeEnabled = false,
        shadowEnabled = true,
        shadowColorArgb = 0x66000000L,
        shadowRadiusDp = 8f,
        glowEnabled = false,
        animationType = TextAnimationType.ZOOM_IN,
        animationDurationMs = 350L,
    )
}
