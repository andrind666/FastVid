package com.fast.vid.media

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.fast.vid.data.CustomFontEntity
import com.fast.vid.data.ProjectRepository
import com.fast.vid.model.FontOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Single font resolver shared across the Font Selector UI, Compose Preview, and Media3 Export Canvas.
 * Supports bundled Google Fonts (res/font/), system fonts, and user-imported TTF/OTF files.
 */
class FontManager(
    private val context: Context,
    private val repository: ProjectRepository,
) {
    private val typefaceCache = mutableMapOf<String, Typeface>()
    private var customFontsMap: Map<String, CustomFontEntity> = emptyMap()

    val bundledFonts: List<FontOption> = listOf(
        FontOption("plus_jakarta_sans", "Plus Jakarta Sans"),
        FontOption("inter", "Inter"),
        FontOption("bebas_neue", "Bebas Neue"),
        FontOption("montserrat", "Montserrat"),
        FontOption("oswald", "Oswald"),
        FontOption("playfair_display", "Playfair Display"),
        FontOption("caveat", "Caveat"),
        FontOption("jetbrains_mono", "JetBrains Mono"),
        FontOption("system_sans", "System Sans"),
        FontOption("system_serif", "System Serif"),
        FontOption("system_mono", "System Mono"),
    )

    suspend fun refreshCustomFonts() = withContext(Dispatchers.IO) {
        val entities = repository.getCustomFonts()
        customFontsMap = entities.associateBy { it.fontKey }
    }

    fun updateCustomFontsCache(entities: List<CustomFontEntity>) {
        customFontsMap = entities.associateBy { it.fontKey }
    }

    fun buildFontList(
        customFonts: List<CustomFontEntity>,
        favoriteKeys: Set<String>,
    ): List<FontOption> {
        updateCustomFontsCache(customFonts)
        val customs = customFonts.map { entity ->
            FontOption(
                key = entity.fontKey,
                displayName = entity.displayName,
                isCustom = true,
                customFilePath = entity.filePath,
                isFavorite = entity.fontKey in favoriteKeys,
            )
        }
        val bundled = bundledFonts.map { option ->
            option.copy(isFavorite = option.key in favoriteKeys)
        }
        return (customs + bundled).sortedByDescending { it.isFavorite }
    }

    /**
     * Resolves an Android Typeface honoring bold, italic, and weight so Preview and Export match identically.
     */
    fun resolveTypeface(
        fontKey: String,
        isBold: Boolean = false,
        isItalic: Boolean = false,
        fontWeight: Int = 400,
    ): Typeface {
        val base = getBaseTypeface(fontKey)
        val effectiveWeight = if (isBold) maxOf(fontWeight, 700) else fontWeight
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, effectiveWeight.coerceIn(100, 900), isItalic)
        } else {
            val style = when {
                (isBold || effectiveWeight >= 650) && isItalic -> Typeface.BOLD_ITALIC
                isBold || effectiveWeight >= 650 -> Typeface.BOLD
                isItalic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            Typeface.create(base, style)
        }
    }

    fun getBaseTypeface(fontKey: String): Typeface {
        typefaceCache[fontKey]?.let { return it }

        val resolved = when (fontKey) {
            "plus_jakarta_sans" -> safeResFont(R.font.plus_jakarta_sans)
            "inter" -> safeResFont(R.font.inter)
            "bebas_neue" -> safeResFont(R.font.bebas_neue)
            "montserrat" -> safeResFont(R.font.montserrat)
            "oswald" -> safeResFont(R.font.oswald)
            "playfair_display" -> safeResFont(R.font.playfair_display)
            "caveat" -> safeResFont(R.font.caveat)
            "jetbrains_mono" -> safeResFont(R.font.jetbrains_mono)
            "system_serif" -> Typeface.SERIF
            "system_mono" -> Typeface.MONOSPACE
            "system_sans" -> Typeface.SANS_SERIF
            else -> loadCustomTypeface(fontKey) ?: Typeface.SANS_SERIF
        }
        typefaceCache[fontKey] = resolved
        return resolved
    }

    /**
     * Copies a user-picked .ttf or .otf file from SAF into internal filesDir/fonts/ and registers it in Room.
     */
    suspend fun importFontFromUri(uri: Uri): Result<CustomFontEntity> = withContext(Dispatchers.IO) {
        try {
            val rawName = queryDisplayName(uri) ?: "CustomFont.ttf"
            val ext = rawName.substringAfterLast('.', "").lowercase()
            if (ext != "ttf" && ext != "otf") {
                return@withContext Result.failure(
                    IllegalArgumentException("Only .ttf and .otf font files are supported.")
                )
            }

            val dir = File(context.filesDir, "fonts").apply { mkdirs() }
            val uniqueId = UUID.randomUUID().toString().take(8)
            val safeFile = File(dir, "font_${uniqueId}.$ext")

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(safeFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: return@withContext Result.failure(
                IllegalStateException("Could not open selected font file.")
            )

            // Validate the typeface parses cleanly before saving to DB.
            val parsed = try {
                Typeface.createFromFile(safeFile)
            } catch (e: Exception) {
                safeFile.delete()
                return@withContext Result.failure(
                    IllegalArgumentException("Font file is corrupted or unreadable.")
                )
            }

            val cleanName = rawName.substringBeforeLast('.').ifBlank { "Custom Font" }
            val fontKey = "custom:$uniqueId"
            val entity = CustomFontEntity(
                fontKey = fontKey,
                displayName = cleanName,
                filePath = safeFile.absolutePath,
                importedAtMs = System.currentTimeMillis(),
            )
            repository.addCustomFont(entity)
            typefaceCache[fontKey] = parsed
            customFontsMap = customFontsMap + (fontKey to entity)
            Result.success(entity)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun safeResFont(resId: Int): Typeface {
        return try {
            ResourcesCompat.getFont(context, resId) ?: Typeface.SANS_SERIF
        } catch (_: Exception) {
            Typeface.SANS_SERIF
        }
    }

    private fun loadCustomTypeface(fontKey: String): Typeface? {
        val path = customFontsMap[fontKey]?.filePath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        return try {
            Typeface.createFromFile(file)
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
