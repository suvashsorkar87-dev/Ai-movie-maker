package com.example.ui.studio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.GeminiMovieEngine
import com.example.data.local.LocalSecretsStore
import com.example.data.model.MovieProject
import com.example.data.model.MovieScene
import com.example.data.model.NarrationLanguage
import com.example.data.model.ProjectStatus
import com.example.data.model.QueueJob
import com.example.data.model.QueueStatus
import com.example.data.model.SceneStatus
import com.example.data.model.StudioPreferences
import com.example.data.model.VideoMode
import com.example.data.model.VideoProviderId
import com.example.data.model.VideoQuality
import com.example.data.model.VideoStyle
import com.example.data.network.CreateRenderJobRequest
import com.example.data.network.FastApiWorkerClientFactory
import com.example.data.network.WorkerHealthResponse
import com.example.data.network.WorkerScenePayload
import com.example.data.repository.MovieRepository
import com.example.media.ExportSpec
import com.example.media.ImageStorageHelper
import com.example.media.LocalMp4Exporter
import com.example.media.NarrationEngine
import com.example.media.TtsStatus
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

private const val TAG = "StudioViewModel"
private const val STOP_TIMEOUT_MS = 5_000L

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class ActivePipelineBanner(
    val title: String,
    val stage: String,
    val progressPercent: Int,
    val isError: Boolean = false,
    val errorDetail: String? = null,
)

data class BackendHealthState(
    val checking: Boolean = false,
    val health: WorkerHealthResponse? = null,
    val error: String? = null,
)

data class ComposerState(
    val prompt: String = "",
    val mode: VideoMode = VideoMode.STORY_TO_MOVIE,
    val style: VideoStyle = VideoStyle.REALISTIC,
    val durationMinutes: Int = 5,
    val quality: VideoQuality = VideoQuality.Q_1080P,
    val language: NarrationLanguage = NarrationLanguage.BILINGUAL,
    val provider: VideoProviderId = VideoProviderId.GEMINI_STUDIO_LOCAL,
    val referenceImagePath: String = "",
    val generating: Boolean = false,
)

class StudioViewModel(
    private val appContext: Context,
    private val repository: MovieRepository,
    private val aiEngine: GeminiMovieEngine,
    private val secretsStore: LocalSecretsStore,
    private val narrationEngine: NarrationEngine,
    val currentUserId: String,
) : ViewModel() {

    private val _composer = MutableStateFlow(ComposerState())
    val composer: StateFlow<ComposerState> = _composer.asStateFlow()

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

    private val _pipelineBanner = MutableStateFlow<ActivePipelineBanner?>(null)
    val pipelineBanner: StateFlow<ActivePipelineBanner?> = _pipelineBanner.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _backendHealth = MutableStateFlow(BackendHealthState())
    val backendHealth: StateFlow<BackendHealthState> = _backendHealth.asStateFlow()

    private val _generatingSceneIds = MutableStateFlow<Set<String>>(emptySet())
    val generatingSceneIds: StateFlow<Set<String>> = _generatingSceneIds.asStateFlow()

    private val _exportProgress = MutableStateFlow<Pair<Int, String>?>(null)
    val exportProgress: StateFlow<Pair<Int, String>?> = _exportProgress.asStateFlow()

    private val _localBackendUrl = MutableStateFlow("")
    val localBackendUrl: StateFlow<String> = _localBackendUrl.asStateFlow()

    private val _localBackendToken = MutableStateFlow("")
    val localBackendToken: StateFlow<String> = _localBackendToken.asStateFlow()

    val ttsStatus: StateFlow<TtsStatus> = narrationEngine.status

    val projectsState: StateFlow<UiState<List<MovieProject>>> =
        repository.observeProjects(currentUserId)
            .map<List<MovieProject>, UiState<List<MovieProject>>> { UiState.Success(it) }
            .catch { error -> emitUnwrappedError("projects", error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val queueState: StateFlow<UiState<List<QueueJob>>> =
        repository.observeQueue(currentUserId)
            .map<List<QueueJob>, UiState<List<QueueJob>>> { UiState.Success(it) }
            .catch { error -> emitUnwrappedError("queue", error) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val preferencesState: StateFlow<StudioPreferences?> =
        repository.observePreferences(currentUserId)
            .catch { error ->
                val fsErr = unwrapFirestoreException(error)
                if (fsErr == null && error is CancellationException) throw error
                Log.w(TAG, "Preferences observation error", fsErr ?: error)
                emit(null)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    @Suppress("OPT_IN_USAGE")
    val selectedProjectState: StateFlow<MovieProject?> =
        _selectedProjectId
            .flatMapLatest { id ->
                if (id.isNullOrBlank()) flowOf(null)
                else repository.observeProject(currentUserId, id)
            }
            .catch { error ->
                val fsErr = unwrapFirestoreException(error)
                if (fsErr == null && error is CancellationException) throw error
                Log.w(TAG, "Project detail observation error", fsErr ?: error)
                emit(null)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    @Suppress("OPT_IN_USAGE")
    val selectedScenesState: StateFlow<List<MovieScene>> =
        _selectedProjectId
            .flatMapLatest { id ->
                if (id.isNullOrBlank()) flowOf(emptyList())
                else repository.observeScenes(currentUserId, id)
            }
            .catch { error ->
                val fsErr = unwrapFirestoreException(error)
                if (fsErr == null && error is CancellationException) throw error
                Log.w(TAG, "Scenes observation error", fsErr ?: error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    private var activeGenerationJob: Job? = null

    init {
        viewModelScope.launch {
            secretsStore.backendUrlFlow.collect { url -> _localBackendUrl.value = url }
        }
        viewModelScope.launch {
            secretsStore.backendTokenFlow.collect { tok -> _localBackendToken.value = tok }
        }
    }

    private fun unwrapFirestoreException(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    private suspend fun <T> kotlinx.coroutines.flow.FlowCollector<UiState<T>>.emitUnwrappedError(
        label: String,
        error: Throwable,
    ) {
        val fsErr = unwrapFirestoreException(error)
        if (fsErr == null && error is CancellationException) throw error
        val root = fsErr ?: error
        Log.w(TAG, "Failed observing $label", root)
        emit(UiState.Error(root.message ?: "Unable to load $label right now."))
    }

    fun updatePrompt(value: String) {
        _composer.value = _composer.value.copy(prompt = value.take(4000))
    }

    fun updateMode(mode: VideoMode) {
        _composer.value = _composer.value.copy(mode = mode)
    }

    fun updateStyle(style: VideoStyle) {
        _composer.value = _composer.value.copy(style = style)
    }

    fun updateDuration(minutes: Int) {
        _composer.value = _composer.value.copy(durationMinutes = if (minutes >= 10) 10 else 5)
    }

    fun updateQuality(quality: VideoQuality) {
        _composer.value = _composer.value.copy(quality = quality)
    }

    fun updateLanguage(language: NarrationLanguage) {
        _composer.value = _composer.value.copy(language = language)
    }

    fun updateProvider(provider: VideoProviderId) {
        _composer.value = _composer.value.copy(provider = provider)
    }

    fun onReferenceImagePicked(uri: Uri) {
        viewModelScope.launch {
            val res = ImageStorageHelper.copyPickerUriToInternal(
                context = appContext,
                uri = uri,
                fileName = "ref_${System.currentTimeMillis()}.jpg",
            )
            res.onSuccess { path ->
                _composer.value = _composer.value.copy(
                    referenceImagePath = path,
                    mode = VideoMode.IMAGE_TO_VIDEO,
                )
                _toastMessage.value = "Reference image attached for character consistency."
            }.onFailure { err ->
                _toastMessage.value = err.message ?: "Could not load selected image."
            }
        }
    }

    fun clearReferenceImage() {
        _composer.value = _composer.value.copy(referenceImagePath = "")
    }

    fun selectProject(projectId: String?) {
        _selectedProjectId.value = projectId
        narrationEngine.stop()
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    fun dismissBanner() {
        _pipelineBanner.value = null
    }

    fun speakSceneNarration(scene: MovieScene, useBengali: Boolean) {
        val text = if (useBengali) scene.narrationBn.ifBlank { scene.subtitleText }
        else scene.narrationEn.ifBlank { scene.subtitleText }
        narrationEngine.speak(text, useBengali)
    }

    fun stopNarration() {
        narrationEngine.stop()
    }

    fun generateMovie() {
        val draft = _composer.value
        val prompt = draft.prompt.trim()
        if (prompt.length < 10) {
            _toastMessage.value = "Describe your movie concept (at least 10 characters)."
            return
        }
        if (draft.generating) return

        activeGenerationJob?.cancel()
        activeGenerationJob = viewModelScope.launch {
            _composer.value = _composer.value.copy(generating = true)
            _pipelineBanner.value = ActivePipelineBanner(
                title = "AI Movie Pipeline",
                stage = "Creating project record…",
                progressPercent = 5,
            )

            val tempTitle = prompt.split(" ").take(5).joinToString(" ").replaceFirstChar { it.uppercase() }
            val createdRes = repository.createProject(
                MovieProject(
                    title = tempTitle.take(60),
                    prompt = prompt,
                    mode = draft.mode.name,
                    style = draft.style.name,
                    durationMinutes = draft.durationMinutes.toLong(),
                    quality = draft.quality.code,
                    language = draft.language.name,
                    providerId = draft.provider.name,
                    status = ProjectStatus.SCRIPTING.name,
                    progressPercent = 5L,
                    sceneCount = 0L,
                    referenceImagePath = draft.referenceImagePath,
                    quotaNote = draft.provider.quotaDisclosure,
                )
            )

            val projectId = createdRes.getOrElse { err ->
                _composer.value = _composer.value.copy(generating = false)
                _pipelineBanner.value = ActivePipelineBanner(
                    title = "Creation Failed",
                    stage = err.message ?: "Unable to create Firestore project.",
                    progressPercent = 0,
                    isError = true,
                    errorDetail = err.message,
                )
                return@launch
            }

            val jobRes = repository.enqueueJob(
                QueueJob(
                    projectId = projectId,
                    projectTitle = tempTitle.take(60),
                    providerId = draft.provider.name,
                    stage = "Gemini screenplay & character bible",
                    status = QueueStatus.RUNNING.name,
                    progressPercent = 10L,
                    quality = draft.quality.code,
                    durationMinutes = draft.durationMinutes.toLong(),
                    quotaMessage = draft.provider.quotaDisclosure,
                )
            )
            val jobId = jobRes.getOrNull()

            try {
                val refBitmap = if (draft.referenceImagePath.isNotBlank()) {
                    ImageStorageHelper.loadBitmapFromPath(draft.referenceImagePath, maxDimension = 1024)
                } else null

                _pipelineBanner.value = ActivePipelineBanner(
                    title = tempTitle.take(40),
                    stage = "Dividing story into ${draft.durationMinutes}-min scenes & Bengali/English narration…",
                    progressPercent = 15,
                )

                val blueprint = aiEngine.generateMovieBlueprint(
                    userPrompt = prompt,
                    mode = draft.mode,
                    style = draft.style,
                    durationMinutes = draft.durationMinutes,
                    language = draft.language,
                    referenceBitmap = refBitmap,
                    onStreamProgress = { pct ->
                        _pipelineBanner.value = ActivePipelineBanner(
                            title = tempTitle.take(40),
                            stage = "Streaming scenes, character bible & subtitles…",
                            progressPercent = pct,
                        )
                    },
                )
                refBitmap?.recycle()

                val scenesToSave = blueprint.scenes.mapIndexed { idx, s ->
                    MovieScene(
                        projectId = projectId,
                        sceneIndex = idx.toLong(),
                        chapterTitle = s.chapterTitle,
                        durationSeconds = s.durationSeconds.toLong(),
                        visualPrompt = s.visualPrompt,
                        cameraMovement = s.cameraMovement,
                        transitionType = s.transitionType,
                        narrationEn = s.narrationEn,
                        narrationBn = s.narrationBn,
                        subtitleText = s.subtitleText,
                        characterIds = s.characterIds,
                        location = s.location,
                        mood = s.mood,
                        status = SceneStatus.PENDING.name,
                    )
                }

                repository.saveScenesBatch(projectId, scenesToSave).getOrThrow()

                val srtEn = GeminiMovieEngine.buildSrt(scenesToSave, bengali = false)
                val srtBn = GeminiMovieEngine.buildSrt(scenesToSave, bengali = true)
                val charsText = GeminiMovieEngine.formatCharactersSummary(blueprint.characters)

                // Check if user wants to dispatch straight to FastAPI GPU worker
                var remoteJobId = ""
                var finalProjectStatus = ProjectStatus.COMPLETED
                var finalQueueStatus = QueueStatus.COMPLETED
                var finalStage = "Storyboard & scripts ready — generate keyframes or export MP4"
                var finalPct = 100L

                val backendUrl = _localBackendUrl.value.trim()
                if (draft.provider != VideoProviderId.GEMINI_STUDIO_LOCAL && backendUrl.isNotBlank()) {
                    try {
                        _pipelineBanner.value = ActivePipelineBanner(
                            title = blueprint.title,
                            stage = "Dispatching to FastAPI GPU worker…",
                            progressPercent = 94,
                        )
                        val api = FastApiWorkerClientFactory.create(backendUrl, _localBackendToken.value)
                        val workerRes = api.submitJob(
                            CreateRenderJobRequest(
                                projectId = projectId,
                                title = blueprint.title,
                                style = draft.style.name,
                                quality = draft.quality.code,
                                durationMinutes = draft.durationMinutes,
                                language = draft.language.name,
                                provider = draft.provider.name.lowercase(),
                                characterBible = charsText,
                                musicStyle = blueprint.musicStyle,
                                scenes = scenesToSave.map { sc ->
                                    WorkerScenePayload(
                                        sceneIndex = sc.sceneIndex.toInt(),
                                        chapterTitle = sc.chapterTitle,
                                        durationSeconds = sc.durationSeconds.toInt(),
                                        visualPrompt = sc.visualPrompt,
                                        cameraMovement = sc.cameraMovement,
                                        transitionType = sc.transitionType,
                                        narrationEn = sc.narrationEn,
                                        narrationBn = sc.narrationBn,
                                        subtitleText = sc.subtitleText,
                                    )
                                },
                            )
                        )
                        remoteJobId = workerRes.jobId
                        finalProjectStatus = ProjectStatus.QUEUED
                        finalQueueStatus = QueueStatus.QUEUED
                        finalStage = "Queued on FastAPI GPU Worker (${workerRes.jobId})"
                        finalPct = 20L
                    } catch (workerErr: Exception) {
                        Log.w(TAG, "FastAPI dispatch failed, keeping storyboard ready", workerErr)
                        finalStage = "Script ready (Worker unreachable: ${workerErr.localizedMessage?.take(80)})"
                    }
                }

                repository.updateProjectFields(
                    projectId,
                    buildMap {
                        put("title", blueprint.title.take(160))
                        put("sceneCount", scenesToSave.size.toLong())
                        put("charactersSummary", charsText.take(8000))
                        put("musicStyle", blueprint.musicStyle.take(1000))
                        put("locationBible", blueprint.locationBible.take(6000))
                        put("colorPalette", blueprint.colorPalette.take(600))
                        put("srtEnglish", srtEn.take(50000))
                        put("srtBengali", srtBn.take(50000))
                        put("status", finalProjectStatus.name)
                        put("progressPercent", finalPct)
                        if (remoteJobId.isNotBlank()) put("remoteJobId", remoteJobId)
                    }
                )
                if (jobId != null) {
                    repository.updateQueueJob(
                        jobId,
                        buildMap {
                            put("projectTitle", blueprint.title.take(160))
                            put("stage", finalStage.take(160))
                            put("status", finalQueueStatus.name)
                            put("progressPercent", finalPct)
                            if (remoteJobId.isNotBlank()) put("remoteJobId", remoteJobId)
                        }
                    )
                }

                _composer.value = _composer.value.copy(generating = false, prompt = "")
                _pipelineBanner.value = ActivePipelineBanner(
                    title = blueprint.title,
                    stage = finalStage,
                    progressPercent = finalPct.toInt(),
                )
                _selectedProjectId.value = projectId
            } catch (e: CancellationException) {
                _composer.value = _composer.value.copy(generating = false)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Movie generation failed", e)
                val msg = e.localizedMessage ?: "AI generation failed."
                repository.updateProjectFields(
                    projectId,
                    mapOf("status" to ProjectStatus.FAILED.name, "progressPercent" to 0L)
                )
                if (jobId != null) {
                    repository.updateQueueJob(
                        jobId,
                        mapOf(
                            "status" to QueueStatus.FAILED.name,
                            "stage" to "Generation failed",
                            "errorMessage" to msg.take(1000),
                        )
                    )
                }
                _composer.value = _composer.value.copy(generating = false)
                _pipelineBanner.value = ActivePipelineBanner(
                    title = "AI Engine Error",
                    stage = msg,
                    progressPercent = 0,
                    isError = true,
                    errorDetail = msg,
                )
            }
        }
    }

    fun generateSceneKeyframe(project: MovieProject, scene: MovieScene) {
        if (scene.id in _generatingSceneIds.value) return
        viewModelScope.launch {
            _generatingSceneIds.value = _generatingSceneIds.value + scene.id
            repository.updateSceneFields(
                project.id,
                scene.id,
                mapOf("status" to SceneStatus.GENERATING.name)
            )
            try {
                val refBitmap = if (project.referenceImagePath.isNotBlank()) {
                    ImageStorageHelper.loadBitmapFromPath(project.referenceImagePath, 1024)
                } else null

                val generated = aiEngine.generateSceneKeyframe(
                    scene = scene,
                    style = project.videoStyle,
                    characterConsistencyBlock = project.charactersSummary.take(800),
                    colorPalette = project.colorPalette,
                    referenceBitmap = refBitmap,
                )
                refBitmap?.recycle()

                val savedPath = ImageStorageHelper.saveKeyframeBitmap(
                    context = appContext,
                    projectId = project.id,
                    sceneIndex = scene.sceneIndex.toInt(),
                    bitmap = generated,
                )
                generated.recycle()

                repository.updateSceneFields(
                    project.id,
                    scene.id,
                    mapOf(
                        "keyframePath" to savedPath,
                        "status" to SceneStatus.READY.name,
                    )
                )
                _toastMessage.value = "Keyframe generated for Scene ${scene.sceneIndex + 1}."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Keyframe generation failed for ${scene.id}", e)
                repository.updateSceneFields(
                    project.id,
                    scene.id,
                    mapOf("status" to SceneStatus.ERROR.name)
                )
                _toastMessage.value = "Keyframe failed: ${e.localizedMessage ?: "Check Firebase Blaze billing / App Check"}"
            } finally {
                _generatingSceneIds.value = _generatingSceneIds.value - scene.id
            }
        }
    }

    fun generateAllMissingKeyframes(project: MovieProject, scenes: List<MovieScene>) {
        val missing = scenes.filter { it.keyframePath.isBlank() }
        if (missing.isEmpty()) {
            _toastMessage.value = "All scenes already have keyframes."
            return
        }
        viewModelScope.launch {
            _pipelineBanner.value = ActivePipelineBanner(
                title = project.title,
                stage = "Generating ${missing.size} keyframes via Nano Banana 2.1…",
                progressPercent = 10,
            )
            var done = 0
            for (sc in missing) {
                try {
                    _generatingSceneIds.value = _generatingSceneIds.value + sc.id
                    repository.updateSceneFields(
                        project.id, sc.id, mapOf("status" to SceneStatus.GENERATING.name)
                    )
                    val refBitmap = if (project.referenceImagePath.isNotBlank()) {
                        ImageStorageHelper.loadBitmapFromPath(project.referenceImagePath, 1024)
                    } else null
                    val bmp = aiEngine.generateSceneKeyframe(
                        scene = sc,
                        style = project.videoStyle,
                        characterConsistencyBlock = project.charactersSummary.take(800),
                        colorPalette = project.colorPalette,
                        referenceBitmap = refBitmap,
                    )
                    refBitmap?.recycle()
                    val path = ImageStorageHelper.saveKeyframeBitmap(
                        appContext, project.id, sc.sceneIndex.toInt(), bmp
                    )
                    bmp.recycle()
                    repository.updateSceneFields(
                        project.id, sc.id, mapOf("keyframePath" to path, "status" to SceneStatus.READY.name)
                    )
                    done++
                    _pipelineBanner.value = ActivePipelineBanner(
                        title = project.title,
                        stage = "Generated keyframe $done/${missing.size}",
                        progressPercent = ((done.toFloat() / missing.size) * 100f).toInt(),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Batch keyframe stopped at scene ${sc.sceneIndex}", e)
                    repository.updateSceneFields(
                        project.id, sc.id, mapOf("status" to SceneStatus.ERROR.name)
                    )
                    _pipelineBanner.value = ActivePipelineBanner(
                        title = "Keyframe Batch Stopped",
                        stage = e.localizedMessage ?: "Image generation failed.",
                        progressPercent = ((done.toFloat() / missing.size) * 100f).toInt(),
                        isError = true,
                        errorDetail = e.localizedMessage,
                    )
                    return@launch
                } finally {
                    _generatingSceneIds.value = _generatingSceneIds.value - sc.id
                }
            }
            _pipelineBanner.value = ActivePipelineBanner(
                title = project.title,
                stage = "All $done keyframes generated!",
                progressPercent = 100,
            )
        }
    }

    fun exportProjectToMp4(
        project: MovieProject,
        scenes: List<MovieScene>,
        fullLength: Boolean,
        includeSubtitles: Boolean,
        includeMusicBed: Boolean,
    ) {
        if (_exportProgress.value != null) return
        val requestedQuality = project.videoQuality
        val width = if (requestedQuality == VideoQuality.Q_4K) 1920 else requestedQuality.width
        val height = if (requestedQuality == VideoQuality.Q_4K) 1080 else requestedQuality.height

        viewModelScope.launch {
            if (requestedQuality == VideoQuality.Q_4K) {
                _toastMessage.value = "On-device H.264 encoder caps at 1080p. Use FastAPI GPU Worker for native 4K."
            }
            val queueJobId = repository.enqueueJob(
                QueueJob(
                    projectId = project.id,
                    projectTitle = project.title,
                    providerId = VideoProviderId.GEMINI_STUDIO_LOCAL.name,
                    stage = if (fullLength) "Encoding full ${project.durationMinutes}-min MP4" else "Encoding quick preview reel MP4",
                    status = QueueStatus.RUNNING.name,
                    progressPercent = 2L,
                    quality = "${height}p",
                    durationMinutes = project.durationMinutes,
                    quotaMessage = "Compiled on-device with MediaCodec + MediaMuxer.",
                )
            ).getOrNull()

            _exportProgress.value = 1 to "Starting MP4 encoder…"
            val res = LocalMp4Exporter.compileMovieToMp4(
                context = appContext,
                project = project,
                scenes = scenes,
                spec = ExportSpec(
                    fullLength = fullLength,
                    width = width,
                    height = height,
                    includeSubtitles = includeSubtitles,
                    includeMusicBed = includeMusicBed,
                    language = project.narrationLanguage,
                ),
                onProgress = { pct, stage ->
                    _exportProgress.value = pct to stage
                },
            )
            _exportProgress.value = null
            res.onSuccess { mp4File ->
                repository.updateProjectFields(
                    project.id,
                    mapOf(
                        "exportedMp4Path" to mp4File.absolutePath,
                        "status" to ProjectStatus.COMPLETED.name,
                        "progressPercent" to 100L,
                    )
                )
                if (queueJobId != null) {
                    repository.updateQueueJob(
                        queueJobId,
                        mapOf(
                            "status" to QueueStatus.COMPLETED.name,
                            "stage" to "Exported MP4 (${mp4File.length() / 1024} KB)",
                            "progressPercent" to 100L,
                        )
                    )
                }
                _toastMessage.value = "MP4 ready: ${mp4File.name} (${mp4File.length() / 1024} KB)"
            }.onFailure { err ->
                if (queueJobId != null) {
                    repository.updateQueueJob(
                        queueJobId,
                        mapOf(
                            "status" to QueueStatus.FAILED.name,
                            "stage" to "Export failed",
                            "errorMessage" to (err.message ?: "Encoding error").take(1000),
                        )
                    )
                }
                _toastMessage.value = "MP4 export failed: ${err.localizedMessage}"
            }
        }
    }

    fun dispatchProjectToWorker(project: MovieProject, scenes: List<MovieScene>) {
        val url = _localBackendUrl.value.trim()
        if (url.isBlank()) {
            _toastMessage.value = "Set your FastAPI GPU Worker URL in Settings first."
            return
        }
        viewModelScope.launch {
            try {
                val api = FastApiWorkerClientFactory.create(url, _localBackendToken.value)
                val workerRes = api.submitJob(
                    CreateRenderJobRequest(
                        projectId = project.id,
                        title = project.title,
                        style = project.style,
                        quality = project.quality,
                        durationMinutes = project.durationMinutes.toInt(),
                        language = project.language,
                        provider = project.providerId.lowercase(),
                        characterBible = project.charactersSummary,
                        musicStyle = project.musicStyle,
                        scenes = scenes.map { sc ->
                            WorkerScenePayload(
                                sceneIndex = sc.sceneIndex.toInt(),
                                chapterTitle = sc.chapterTitle,
                                durationSeconds = sc.durationSeconds.toInt(),
                                visualPrompt = sc.visualPrompt,
                                cameraMovement = sc.cameraMovement,
                                transitionType = sc.transitionType,
                                narrationEn = sc.narrationEn,
                                narrationBn = sc.narrationBn,
                                subtitleText = sc.subtitleText,
                            )
                        },
                    )
                )
                repository.updateProjectFields(
                    project.id,
                    mapOf(
                        "remoteJobId" to workerRes.jobId,
                        "status" to ProjectStatus.QUEUED.name,
                    )
                )
                repository.enqueueJob(
                    QueueJob(
                        projectId = project.id,
                        projectTitle = project.title,
                        providerId = VideoProviderId.FASTAPI_SELF_HOSTED.name,
                        stage = "Dispatched (${workerRes.jobId})",
                        status = QueueStatus.QUEUED.name,
                        progressPercent = 10L,
                        quality = project.quality,
                        durationMinutes = project.durationMinutes,
                        remoteJobId = workerRes.jobId,
                        quotaMessage = workerRes.quotaMessage.orEmpty(),
                    )
                )
                _toastMessage.value = "Dispatched job ${workerRes.jobId} to GPU worker!"
            } catch (e: Exception) {
                Log.e(TAG, "Worker dispatch failed", e)
                _toastMessage.value = "GPU worker error: ${e.localizedMessage ?: "Unreachable"}"
            }
        }
    }

    fun refreshRemoteJob(job: QueueJob) {
        val url = _localBackendUrl.value.trim()
        if (url.isBlank() || job.remoteJobId.isBlank()) return
        viewModelScope.launch {
            try {
                val api = FastApiWorkerClientFactory.create(url, _localBackendToken.value)
                val statusRes = api.getJobStatus(job.remoteJobId)
                val mappedStatus = when (statusRes.status.uppercase()) {
                    "COMPLETED" -> QueueStatus.COMPLETED
                    "FAILED" -> QueueStatus.FAILED
                    "CANCELLED" -> QueueStatus.CANCELLED
                    "RUNNING" -> QueueStatus.RUNNING
                    else -> QueueStatus.QUEUED
                }
                repository.updateQueueJob(
                    job.id,
                    buildMap {
                        put("status", mappedStatus.name)
                        put("stage", statusRes.stage.ifBlank { mappedStatus.label }.take(160))
                        put("progressPercent", statusRes.progressPercent.coerceIn(0, 100).toLong())
                        statusRes.errorMessage?.takeIf { it.isNotBlank() }?.let { put("errorMessage", it.take(1000)) }
                    }
                )
                if (!statusRes.outputVideoUrl.isNullOrBlank()) {
                    val fullUrl = "${url.trimEnd('/')}${statusRes.outputVideoUrl}"
                    repository.updateProjectFields(
                        job.projectId,
                        mapOf(
                            "remoteVideoUrl" to fullUrl.take(2048),
                            "status" to ProjectStatus.COMPLETED.name,
                            "progressPercent" to 100L,
                        )
                    )
                }
            } catch (e: Exception) {
                _toastMessage.value = "Refresh failed: ${e.localizedMessage}"
            }
        }
    }

    fun cancelQueueJob(job: QueueJob) {
        viewModelScope.launch {
            if (job.remoteJobId.isNotBlank() && _localBackendUrl.value.isNotBlank()) {
                try {
                    val api = FastApiWorkerClientFactory.create(_localBackendUrl.value, _localBackendToken.value)
                    api.cancelJob(job.remoteJobId)
                } catch (_: Exception) {
                }
            }
            repository.updateQueueJob(
                job.id,
                mapOf("status" to QueueStatus.CANCELLED.name, "stage" to "Cancelled by user")
            )
        }
    }

    fun updateSceneNarration(
        projectId: String,
        sceneId: String,
        narrationEn: String,
        narrationBn: String,
    ) {
        viewModelScope.launch {
            repository.updateSceneFields(
                projectId,
                sceneId,
                mapOf(
                    "narrationEn" to narrationEn.take(4000),
                    "narrationBn" to narrationBn.take(4000),
                    "subtitleText" to narrationEn.ifBlank { narrationBn }.take(4000),
                )
            ).onSuccess {
                _toastMessage.value = "Scene narration saved."
            }.onFailure { err ->
                _toastMessage.value = err.message ?: "Failed to update scene."
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repository.deleteProject(projectId).onSuccess {
                if (_selectedProjectId.value == projectId) _selectedProjectId.value = null
                _toastMessage.value = "Movie project deleted."
            }.onFailure { err ->
                _toastMessage.value = err.message ?: "Failed to delete project."
            }
        }
    }

    fun shareFile(context: Context, path: String, mimeType: String) {
        val file = File(path)
        if (!file.exists()) {
            _toastMessage.value = "File not found on device."
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Exported File"))
    }

    fun exportAndShareSrt(context: Context, project: MovieProject, scenes: List<MovieScene>, bengali: Boolean) {
        viewModelScope.launch {
            val content = GeminiMovieEngine.buildSrt(scenes, bengali = bengali)
            if (content.isBlank()) {
                _toastMessage.value = "No subtitle lines available yet."
                return@launch
            }
            val file = LocalMp4Exporter.exportSrtFile(
                context, project, content, if (bengali) "bn" else "en"
            )
            shareFile(context, file.absolutePath, "text/plain")
        }
    }

    fun saveBackendSettings(url: String, token: String, defaultProvider: VideoProviderId) {
        viewModelScope.launch {
            secretsStore.saveBackendConfig(url, token)
            repository.savePreferences(
                StudioPreferences(
                    defaultProvider = defaultProvider.name,
                    backendBaseUrl = url.trim().trimEnd('/'),
                    defaultLanguage = _composer.value.language.name,
                    defaultQuality = _composer.value.quality.code,
                    defaultDuration = _composer.value.durationMinutes.toLong(),
                    autoSubtitles = true,
                    enableMusicBed = true,
                )
            )
            _composer.value = _composer.value.copy(provider = defaultProvider)
            _toastMessage.value = "Provider & backend configuration saved."
        }
    }

    fun testBackendConnection(url: String, token: String) {
        if (url.isBlank()) {
            _backendHealth.value = BackendHealthState(error = "Enter a FastAPI worker URL (e.g. http://10.0.2.2:8000).")
            return
        }
        viewModelScope.launch {
            _backendHealth.value = BackendHealthState(checking = true)
            try {
                val api = FastApiWorkerClientFactory.create(url, token)
                val res = api.getHealth()
                _backendHealth.value = BackendHealthState(health = res)
            } catch (e: Exception) {
                _backendHealth.value = BackendHealthState(
                    error = e.localizedMessage ?: "Failed to connect to FastAPI worker."
                )
            }
        }
    }

    fun testVoice(useBengali: Boolean) {
        val sample = if (useBengali) {
            "নমস্কার, এআই মুভি মেকারে স্বাগতম। আপনার গল্প এখন সিনেমায় রূপান্তরিত হচ্ছে।"
        } else {
            "Welcome to AI Movie Maker. Your story is ready for the big screen."
        }
        narrationEngine.speak(sample, useBengali)
    }

    override fun onCleared() {
        super.onCleared()
        narrationEngine.release()
    }
}
