package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Queue
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.configureAppCheck
import com.example.data.ai.GeminiMovieEngine
import com.example.data.local.LocalSecretsStore
import com.example.data.model.VideoProviderId
import com.example.data.repository.MovieRepository
import com.example.media.NarrationEngine
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOutUser
import com.example.ui.studio.CreateScreen
import com.example.ui.studio.ProjectDetailScreen
import com.example.ui.studio.ProjectsScreen
import com.example.ui.studio.QueueScreen
import com.example.ui.studio.SettingsScreen
import com.example.ui.studio.StudioViewModel
import com.example.ui.theme.AiMovieMakerTheme
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

enum class StudioTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    CREATE("Create", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome),
    PROJECTS("Projects", Icons.Filled.Movie, Icons.Outlined.Movie),
    QUEUE("Queue", Icons.Filled.Queue, Icons.Outlined.Queue),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
}

private fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent BEFORE Compose UI / ViewModels
        configureAppCheck(this, intent)

        runCatching { enableEdgeToEdge() }
        setContent {
            AiMovieMakerTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppRoot()
                }
            }
        }
    }
}

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    val auth = remember(context) {
        try {
            val initialized = FirebaseApp.getApps(context).isNotEmpty() ||
                FirebaseApp.initializeApp(context) != null
            if (initialized) Firebase.auth else null
        } catch (_: Exception) {
            null
        }
    }

    if (auth == null) {
        AuthScreen(onAuthSuccess = {}, firebaseConfigured = false)
        return
    }

    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {}, firebaseConfigured = true)
    } else {
        key(user.uid) {
            AuthenticatedStudioShell(
                currentUserId = user.uid,
                userEmail = user.email.orEmpty(),
                userName = user.displayName.orEmpty(),
            )
        }
    }
}

@Composable
private fun AuthenticatedStudioShell(
    currentUserId: String,
    userEmail: String,
    userName: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }

    val viewModel: StudioViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                StudioViewModel(
                    appContext = app,
                    repository = MovieRepository(db),
                    aiEngine = GeminiMovieEngine(),
                    secretsStore = LocalSecretsStore(app),
                    narrationEngine = NarrationEngine(app),
                    currentUserId = currentUserId,
                )
            }
        }
    )

    val composer by viewModel.composer.collectAsStateWithLifecycle()
    val banner by viewModel.pipelineBanner.collectAsStateWithLifecycle()
    val projectsState by viewModel.projectsState.collectAsStateWithLifecycle()
    val queueState by viewModel.queueState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferencesState.collectAsStateWithLifecycle()
    val selectedProject by viewModel.selectedProjectState.collectAsStateWithLifecycle()
    val selectedScenes by viewModel.selectedScenesState.collectAsStateWithLifecycle()
    val selectedProjectId by viewModel.selectedProjectId.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val backendHealth by viewModel.backendHealth.collectAsStateWithLifecycle()
    val localBackendUrl by viewModel.localBackendUrl.collectAsStateWithLifecycle()
    val localBackendToken by viewModel.localBackendToken.collectAsStateWithLifecycle()
    val generatingSceneIds by viewModel.generatingSceneIds.collectAsStateWithLifecycle()
    val exportProgress by viewModel.exportProgress.collectAsStateWithLifecycle()
    val ttsStatus by viewModel.ttsStatus.collectAsStateWithLifecycle()

    var activeTab by rememberSaveable { mutableStateOf(StudioTab.CREATE) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeToast()
        }
    }

    val showingDetail = !selectedProjectId.isNullOrBlank() && selectedProject != null

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail && !showingDetail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail && !showingDetail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets(0)),
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    if (showingDetail && selectedProject != null) {
                        ProjectDetailScreen(
                            project = selectedProject!!,
                            scenes = selectedScenes,
                            generatingSceneIds = generatingSceneIds,
                            exportProgress = exportProgress,
                            backendConfigured = localBackendUrl.isNotBlank(),
                            onBack = { viewModel.selectProject(null) },
                            onGenerateKeyframe = { sc -> viewModel.generateSceneKeyframe(selectedProject!!, sc) },
                            onGenerateAllKeyframes = { viewModel.generateAllMissingKeyframes(selectedProject!!, selectedScenes) },
                            onExportMp4 = { full, subs, music ->
                                viewModel.exportProjectToMp4(selectedProject!!, selectedScenes, full, subs, music)
                            },
                            onShareFile = { path, mime -> viewModel.shareFile(context, path, mime) },
                            onExportSrt = { bn -> viewModel.exportAndShareSrt(context, selectedProject!!, selectedScenes, bn) },
                            onDispatchWorker = { viewModel.dispatchProjectToWorker(selectedProject!!, selectedScenes) },
                            onSpeakScene = { sc, bn -> viewModel.speakSceneNarration(sc, bn) },
                            onStopNarration = { viewModel.stopNarration() },
                            onSaveSceneNarration = { sceneId, en, bn ->
                                viewModel.updateSceneNarration(selectedProject!!.id, sceneId, en, bn)
                            },
                        )
                    } else {
                        when (activeTab) {
                            StudioTab.CREATE -> CreateScreen(
                                composer = composer,
                                banner = banner,
                                onPromptChange = viewModel::updatePrompt,
                                onModeChange = viewModel::updateMode,
                                onStyleChange = viewModel::updateStyle,
                                onDurationChange = viewModel::updateDuration,
                                onQualityChange = viewModel::updateQuality,
                                onLanguageChange = viewModel::updateLanguage,
                                onProviderChange = viewModel::updateProvider,
                                onImagePicked = viewModel::onReferenceImagePicked,
                                onClearImage = viewModel::clearReferenceImage,
                                onGenerateClick = viewModel::generateMovie,
                                onDismissBanner = viewModel::dismissBanner,
                                onOpenSettings = { activeTab = StudioTab.SETTINGS },
                            )
                            StudioTab.PROJECTS -> ProjectsScreen(
                                state = projectsState,
                                onOpenProject = { id -> viewModel.selectProject(id) },
                                onDeleteProject = viewModel::deleteProject,
                                onNewMovieClick = { activeTab = StudioTab.CREATE },
                            )
                            StudioTab.QUEUE -> QueueScreen(
                                state = queueState,
                                backendUrl = localBackendUrl,
                                healthState = backendHealth,
                                onRefreshJob = viewModel::refreshRemoteJob,
                                onCancelJob = viewModel::cancelQueueJob,
                            )
                            StudioTab.SETTINGS -> SettingsScreen(
                                userEmail = userEmail,
                                userName = userName,
                                initialProvider = preferences?.provider ?: VideoProviderId.GEMINI_STUDIO_LOCAL,
                                initialBackendUrl = localBackendUrl.ifBlank { preferences?.backendBaseUrl.orEmpty() },
                                initialBackendToken = localBackendToken,
                                healthState = backendHealth,
                                ttsStatus = ttsStatus,
                                onSaveConfig = viewModel::saveBackendSettings,
                                onTestConnection = viewModel::testBackendConnection,
                                onTestVoice = viewModel::testVoice,
                                onSignOut = {
                                    credentialManager?.let { signOutUser(it, scope) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
