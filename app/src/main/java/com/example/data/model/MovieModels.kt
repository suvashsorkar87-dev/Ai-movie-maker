package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class VideoMode(val label: String, val subtitle: String) {
    TEXT_TO_VIDEO("Text to Video", "Prompt to multi-scene film"),
    IMAGE_TO_VIDEO("Image to Video", "Animate reference frame"),
    STORY_TO_MOVIE("Story to Movie", "Full script & narration"),
}

enum class VideoStyle(val label: String, val shortTag: String, val promptDirective: String) {
    REALISTIC(
        "Realistic Human",
        "35mm Film",
        "Photorealistic 35mm cinema still, natural human skin texture, anamorphic lens bokeh, authentic film grain, dramatic volumetric lighting"
    ),
    CARTOON_3D(
        "3D Cartoon",
        "Stylized 3D",
        "Feature-film stylized 3D CGI animation, expressive characters, soft subsurface scattering, lush cinematic lighting, vibrant textures"
    ),
    ANIME(
        "Anime Film",
        "Makoto Style",
        "High-budget theatrical Japanese anime film frame, crisp cel-shaded characters, richly painted atmospheric skies, dramatic light rays"
    ),
    HORROR_ACTION(
        "Horror & Action",
        "Thriller",
        "High-contrast cinematic thriller frame, intense dramatic chiaroscuro shadows, kinetic camera energy, atmospheric fog, moody color grade"
    ),
}

enum class VideoQuality(val code: String, val width: Int, val height: Int, val gpuNote: String) {
    Q_720P("720p", 1280, 720, "Fastest • On-device & GPU"),
    Q_1080P("1080p", 1920, 1080, "Balanced HD • Recommended"),
    Q_4K("4K", 3840, 2160, "External GPU Worker recommended"),
}

enum class NarrationLanguage(val label: String, val code: String) {
    ENGLISH("English", "en"),
    BENGALI("বাংলা (Bengali)", "bn"),
    BILINGUAL("EN + বাংলা", "en+bn"),
}

enum class VideoProviderId(
    val displayName: String,
    val badge: String,
    val description: String,
    val quotaDisclosure: String,
) {
    GEMINI_STUDIO_LOCAL(
        "AI Studio Engine",
        "Built-in",
        "Gemini story & bible engine + Nano Banana keyframes + Android TTS + on-device H.264 MP4 compiler.",
        "Subject to Firebase AI Logic API quotas. Image generation requires Blaze plan; MP4 animatic export runs locally on device."
    ),
    FASTAPI_SELF_HOSTED(
        "FastAPI GPU Worker",
        "Self-Hosted",
        "Connect your own Python FastAPI + FFmpeg + open-weight models (Wan2.1 / CogVideoX / HunyuanVideo / LTX-Video).",
        "No vendor markup — throughput is strictly limited by your own GPU VRAM, queue concurrency, and disk storage."
    ),
    REPLICATE_GATEWAY(
        "Open Provider Gateway",
        "Replaceable",
        "Route clips through a FastAPI gateway adapter backed by Replicate, fal.ai, or Hugging Face Inference Endpoints.",
        "Pay-per-second cloud GPU billing and provider rate limits apply. Never unlimited free 4K generation."
    ),
}

enum class ProjectStatus(val label: String) {
    DRAFT("Draft"),
    SCRIPTING("Scripting"),
    KEYFRAMING("Keyframing"),
    QUEUED("Queued"),
    RENDERING("Rendering"),
    COMPLETED("Ready"),
    FAILED("Needs Retry"),
}

enum class SceneStatus(val label: String) {
    PENDING("Pending"),
    GENERATING("Generating"),
    READY("Ready"),
    ERROR("Error"),
}

enum class QueueStatus(val label: String) {
    QUEUED("Queued"),
    RUNNING("Running"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
}

inline fun <reified T : Enum<T>> safeEnum(raw: String?, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == raw } ?: fallback

fun safeQuality(raw: String?): VideoQuality =
    VideoQuality.entries.firstOrNull { it.code == raw || it.name == raw } ?: VideoQuality.Q_1080P

@Keep
@IgnoreExtraProperties
data class MovieProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val prompt: String = "",
    val mode: String = VideoMode.STORY_TO_MOVIE.name,
    val style: String = VideoStyle.REALISTIC.name,
    val durationMinutes: Long = 5L,
    val quality: String = VideoQuality.Q_1080P.code,
    val language: String = NarrationLanguage.BILINGUAL.name,
    val providerId: String = VideoProviderId.GEMINI_STUDIO_LOCAL.name,
    val status: String = ProjectStatus.DRAFT.name,
    val progressPercent: Long = 0L,
    val sceneCount: Long = 0L,
    val charactersSummary: String = "",
    val musicStyle: String = "",
    val locationBible: String = "",
    val colorPalette: String = "",
    val referenceImagePath: String = "",
    val exportedMp4Path: String = "",
    val remoteJobId: String = "",
    val remoteVideoUrl: String = "",
    val quotaNote: String = "",
    val srtEnglish: String = "",
    val srtBengali: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val videoMode: VideoMode get() = safeEnum(mode, VideoMode.STORY_TO_MOVIE)
    val videoStyle: VideoStyle get() = safeEnum(style, VideoStyle.REALISTIC)
    val videoQuality: VideoQuality get() = safeQuality(quality)
    val narrationLanguage: NarrationLanguage get() = safeEnum(language, NarrationLanguage.BILINGUAL)
    val provider: VideoProviderId get() = safeEnum(providerId, VideoProviderId.GEMINI_STUDIO_LOCAL)
    val projectStatus: ProjectStatus get() = safeEnum(status, ProjectStatus.DRAFT)
}

@Keep
@IgnoreExtraProperties
data class MovieScene(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val sceneIndex: Long = 0L,
    val chapterTitle: String = "",
    val durationSeconds: Long = 30L,
    val visualPrompt: String = "",
    val cameraMovement: String = "Slow dolly in",
    val transitionType: String = "Crossfade",
    val narrationEn: String = "",
    val narrationBn: String = "",
    val subtitleText: String = "",
    val characterIds: List<String> = emptyList(),
    val location: String = "",
    val mood: String = "",
    val keyframePath: String = "",
    val remoteClipUrl: String = "",
    val status: String = SceneStatus.PENDING.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val sceneStatus: SceneStatus get() = safeEnum(status, SceneStatus.PENDING)
}

@Keep
@IgnoreExtraProperties
data class QueueJob(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val projectTitle: String = "",
    val providerId: String = VideoProviderId.GEMINI_STUDIO_LOCAL.name,
    val stage: String = "Initialized",
    val status: String = QueueStatus.QUEUED.name,
    val progressPercent: Long = 0L,
    val quality: String = VideoQuality.Q_1080P.code,
    val durationMinutes: Long = 5L,
    val remoteJobId: String = "",
    val errorMessage: String = "",
    val quotaMessage: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val queueStatus: QueueStatus get() = safeEnum(status, QueueStatus.QUEUED)
    val provider: VideoProviderId get() = safeEnum(providerId, VideoProviderId.GEMINI_STUDIO_LOCAL)
}

@Keep
@IgnoreExtraProperties
data class StudioPreferences(
    @DocumentId val id: String = "",
    val userId: String = "",
    val defaultProvider: String = VideoProviderId.GEMINI_STUDIO_LOCAL.name,
    val backendBaseUrl: String = "",
    val defaultLanguage: String = NarrationLanguage.BILINGUAL.name,
    val defaultQuality: String = VideoQuality.Q_1080P.code,
    val defaultDuration: Long = 5L,
    val autoSubtitles: Boolean = true,
    val enableMusicBed: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val provider: VideoProviderId get() = safeEnum(defaultProvider, VideoProviderId.GEMINI_STUDIO_LOCAL)
    val language: NarrationLanguage get() = safeEnum(defaultLanguage, NarrationLanguage.BILINGUAL)
    val quality: VideoQuality get() = safeQuality(defaultQuality)
}

data class CharacterBibleEntry(
    val id: String,
    val name: String,
    val appearance: String,
    val outfit: String,
    val voiceTone: String,
)

data class GeneratedSceneDraft(
    val chapterTitle: String,
    val durationSeconds: Int,
    val visualPrompt: String,
    val cameraMovement: String,
    val transitionType: String,
    val narrationEn: String,
    val narrationBn: String,
    val subtitleText: String,
    val characterIds: List<String>,
    val location: String,
    val mood: String,
)

data class GeneratedMovieBlueprint(
    val title: String,
    val characters: List<CharacterBibleEntry>,
    val locationBible: String,
    val musicStyle: String,
    val colorPalette: String,
    val scenes: List<GeneratedSceneDraft>,
)
