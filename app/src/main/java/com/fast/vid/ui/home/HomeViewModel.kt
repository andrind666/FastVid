package com.fast.vid.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fast.vid.data.ProjectRepository
import com.fast.vid.media.VideoImportManager
import com.fast.vid.media.VideoMetadataManager
import com.fast.vid.model.VideoProject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(
    private val repository: ProjectRepository,
    private val importManager: VideoImportManager,
    private val metadataManager: VideoMetadataManager,
) : ViewModel() {

    val projects: StateFlow<List<VideoProject>> = repository.observeProjects()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun importVideoAndCreateProject(uri: Uri, onCreated: (Long) -> Unit) {
        importVideosAndCreateProject(listOf(uri), onCreated)
    }

    fun importVideosAndCreateProject(uris: List<Uri>, onCreated: (Long) -> Unit) {
        if (_isImporting.value || uris.isEmpty()) return
        viewModelScope.launch {
            _isImporting.value = true
            _errorMessage.value = null

            val validClips = mutableListOf<Pair<com.fast.vid.model.VideoMetadata, String?>>()
            var lastError: String? = null
            var skippedCount = 0

            for (uri in uris) {
                importManager.persistReadPermission(uri)
                when (val result = metadataManager.readMetadataAndCover(uri)) {
                    is VideoMetadataManager.MetadataResult.Success -> {
                        validClips.add(result.metadata to result.thumbnailPath)
                    }
                    is VideoMetadataManager.MetadataResult.Error -> {
                        skippedCount++
                        lastError = result.message
                    }
                }
            }

            if (validClips.isEmpty()) {
                _isImporting.value = false
                _errorMessage.value = lastError ?: "Unable to read selected video files."
                return@launch
            }

            val created = repository.createProjectWithClips(validClips)
            _isImporting.value = false
            if (skippedCount > 0) {
                _errorMessage.value = "Skipped $skippedCount unsupported video file(s)."
            }
            onCreated(created.id)
        }
    }

    fun deleteProject(project: VideoProject) {
        viewModelScope.launch {
            repository.deleteProject(project)
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    class Factory(
        private val repository: ProjectRepository,
        private val importManager: VideoImportManager,
        private val metadataManager: VideoMetadataManager,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(repository, importManager, metadataManager) as T
        }
    }
}
