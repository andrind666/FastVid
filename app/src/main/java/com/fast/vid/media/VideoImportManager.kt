package com.fast.vid.media

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns

/**
 * Handles Storage Access Framework video import permissions, URI accessibility checks,
 * and friendly display name resolution without requesting broad storage permissions.
 */
class VideoImportManager(private val context: Context) {

    private val contentResolver: ContentResolver
        get() = context.contentResolver

    /**
     * Attempts to persist read permission for a SAF-picked document URI so saved projects
     * can be reopened across app restarts.
     */
    fun persistReadPermission(uri: Uri) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Some pickers (e.g., transient providers) do not grant persistable flags.
            // The URI remains valid for the current session and is checked on reopen.
        } catch (_: IllegalArgumentException) {
            // Provider does not support persistable permissions.
        }
    }

    /**
     * Verifies whether the URI is currently readable without loading the video into memory.
     */
    fun isUriAccessible(uriString: String): Boolean {
        return try {
            val uri = Uri.parse(uriString)
            contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Reads the display name of the selected document via OpenableColumns.
     */
    fun resolveDisplayName(uri: Uri): String {
        val fallback = "Untitled Video"
        return try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val rawName = cursor.getString(idx)
                        if (!rawName.isNullOrBlank()) {
                            return rawName.substringBeforeLast('.').ifBlank { rawName }
                        }
                    }
                }
                fallback
            } ?: fallback
        } catch (_: Exception) {
            uri.lastPathSegment?.substringBeforeLast('.')?.ifBlank { fallback } ?: fallback
        }
    }

    /**
     * Resolves the MIME type reported by the content provider.
     */
    fun resolveMimeType(uri: Uri): String? {
        return try {
            contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
    }
}
