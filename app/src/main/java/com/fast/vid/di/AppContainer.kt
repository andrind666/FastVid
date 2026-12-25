package com.fast.vid.di

import android.content.Context
import com.fast.vid.data.FastVidDatabase
import com.fast.vid.data.ProjectRepository
import com.fast.vid.media.ExportEngine
import com.fast.vid.media.FontManager
import com.fast.vid.media.SpeechTranscriptionEngine
import com.fast.vid.media.TextOverlayRenderer
import com.fast.vid.media.VideoImportManager
import com.fast.vid.media.VideoMetadataManager
import com.fast.vid.media.VideoPlaybackEngine

/**
 * Lightweight manual dependency container keeping UI, business logic, and media processing cleanly separated.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val database: FastVidDatabase by lazy {
        FastVidDatabase.getInstance(appContext)
    }

    val videoImportManager: VideoImportManager by lazy {
        VideoImportManager(appContext)
    }

    val videoMetadataManager: VideoMetadataManager by lazy {
        VideoMetadataManager(appContext, videoImportManager)
    }

    val projectRepository: ProjectRepository by lazy {
        ProjectRepository(database.projectDao(), videoMetadataManager)
    }

    val fontManager: FontManager by lazy {
        FontManager(appContext, projectRepository)
    }

    val textOverlayRenderer: TextOverlayRenderer by lazy {
        TextOverlayRenderer(fontManager)
    }

    fun createPlaybackEngine(): VideoPlaybackEngine = VideoPlaybackEngine(appContext)

    fun createExportEngine(): ExportEngine = ExportEngine(appContext, textOverlayRenderer)

    fun createSpeechEngine(): SpeechTranscriptionEngine = SpeechTranscriptionEngine(appContext)
}
