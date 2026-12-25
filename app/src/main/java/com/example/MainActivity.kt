package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.FastVidTheme
import com.fast.vid.FastVidApplication
import com.fast.vid.di.AppContainer
import com.fast.vid.ui.editor.EditorScreen
import com.fast.vid.ui.editor.EditorViewModel
import com.fast.vid.ui.home.HomeScreen
import com.fast.vid.ui.home.HomeViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val container = (application as FastVidApplication).container
        setContent {
            FastVidTheme {
                FastVidApp(container = container)
            }
        }
    }
}

@Composable
private fun FastVidApp(container: AppContainer) {
    // Preserved across rotation and process recreation so the active project stays open.
    var activeProjectId by rememberSaveable { mutableStateOf<Long?>(null) }

    val openId = activeProjectId
    if (openId == null) {
        val homeViewModel: HomeViewModel = viewModel(
            factory = HomeViewModel.Factory(
                repository = container.projectRepository,
                importManager = container.videoImportManager,
                metadataManager = container.videoMetadataManager,
            ),
        )
        HomeScreen(
            viewModel = homeViewModel,
            onOpenProject = { projectId -> activeProjectId = projectId },
        )
    } else {
        // Dedicated ViewModelStore per editor session guarantees EditorViewModel.onCleared()
        // runs immediately on navigating back, releasing ExoPlayer & Transformer memory cleanly.
        val editorStoreOwner = remember(openId) {
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }
        }
        DisposableEffect(editorStoreOwner) {
            onDispose {
                editorStoreOwner.viewModelStore.clear()
            }
        }

        val editorViewModel: EditorViewModel = viewModel(
            viewModelStoreOwner = editorStoreOwner,
            key = "editor_$openId",
            factory = EditorViewModel.Factory(
                projectId = openId,
                repository = container.projectRepository,
                importManager = container.videoImportManager,
                metadataManager = container.videoMetadataManager,
                fontManager = container.fontManager,
                textOverlayRenderer = container.textOverlayRenderer,
                playbackEngine = container.createPlaybackEngine(),
                exportEngine = container.createExportEngine(),
                speechEngine = container.createSpeechEngine(),
            ),
        )
        EditorScreen(
            viewModel = editorViewModel,
            onNavigateBack = { activeProjectId = null },
        )
    }
}
