package com.example.data.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.CharacterBibleEntry
import com.example.data.model.GeneratedMovieBlueprint
import com.example.data.model.GeneratedSceneDraft
import com.example.data.model.MovieScene
import com.example.data.model.NarrationLanguage
import com.example.data.model.VideoMode
import com.example.data.model.VideoStyle
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Locale

private const val TAG = "GeminiMovieEngine"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class GeminiMovieEngine {

    private val movieBlueprintSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "Evocative cinematic movie title (2 to 6 words)"),
            "musicStyle" to Schema.string(description = "Background score style, tempo, and instrumentation"),
            "locationBible" to Schema.string(description = "Recurring locations described consistently with lighting and props"),
            "colorPalette" to Schema.string(description = "Color grading palette (e.g. obsidian teal, tungsten amber)"),
            "characters" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "id" to Schema.string(description = "Short snake_case character ID"),
                        "name" to Schema.string(description = "Character full name"),
                        "appearance" to Schema.string(description = "Fixed physical traits, age, hair, face, build"),
                        "outfit" to Schema.string(description = "Consistent clothing and key accessories across all scenes"),
                        "voiceTone" to Schema.string(description = "Narration / dialogue vocal quality"),
                    )
                ),
                description = "Main recurring characters for visual consistency across every scene"
            ),
            "scenes" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "chapterTitle" to Schema.string(description = "Short scene title"),
                        "durationSeconds" to Schema.integer(description = "Target duration of this scene in seconds"),
                        "visualPrompt" to Schema.string(description = "Detailed visual generation prompt embedding exact character appearance, clothing, lighting, and location details"),
                        "cameraMovement" to Schema.string(description = "Camera move such as Slow dolly in, Aerial tracking, Static close-up, Handheld pan"),
                        "transitionType" to Schema.string(description = "Transition into next scene: Crossfade, Whip pan, Fade to black, Match cut, J-cut"),
                        "narrationEn" to Schema.string(description = "Natural cinematic voiceover narration in English"),
                        "narrationBn" to Schema.string(description = "Natural cinematic voiceover narration in Bengali script (বাংলা)"),
                        "subtitleText" to Schema.string(description = "Concise subtitle line for display on screen"),
                        "characterIds" to Schema.array(
                            items = Schema.string(),
                            description = "IDs of characters appearing in this scene"
                        ),
                        "location" to Schema.string(description = "Consistent location name"),
                        "mood" to Schema.string(description = "Emotional tone / lighting mood"),
                    )
                ),
                description = "Sequential scenes covering the complete story arc summing to target movie duration"
            )
        )
    )

    private fun blueprintConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = movieBlueprintSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryScriptModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = blueprintConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackScriptModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = blueprintConfig(ThinkingLevel.MINIMAL)
        )
    }

    private val keyframeImageModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
                imageConfig = ImageConfig.builder()
                    .setAspectRatio(AspectRatio.LANDSCAPE_16x9)
                    .setImageSize(ImageSize.SIZE_1K)
                    .build()
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase(Locale.US)
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun generateMovieBlueprint(
        userPrompt: String,
        mode: VideoMode,
        style: VideoStyle,
        durationMinutes: Int,
        language: NarrationLanguage,
        referenceBitmap: Bitmap? = null,
        onStreamProgress: (Int) -> Unit = {},
    ): GeneratedMovieBlueprint {
        val targetSeconds = durationMinutes * 60
        val sceneCount = if (durationMinutes >= 10) 12 else 10
        val perSceneSeconds = targetSeconds / sceneCount

        val instruction = """
            You are an award-winning film director and screenwriter creating a structured long-form AI movie blueprint.
            Mode: ${mode.label} (${mode.subtitle})
            Visual Style: ${style.label} — ${style.promptDirective}
            Target Movie Length: $durationMinutes minutes ($targetSeconds seconds total).
            Generate EXACTLY $sceneCount sequential scenes that form a complete beginning-middle-climax-resolution arc.
            Each scene durationSeconds should be roughly $perSceneSeconds seconds (the sum should equal $targetSeconds seconds).
            Narration Language Focus: ${language.label}.
            CRITICAL REQUIREMENTS:
            1. Define 2 to 3 recurring characters in "characters" with exact fixed appearance, clothing, and accessories.
            2. Repeat those EXACT clothing/appearance details inside every scene's "visualPrompt" whenever that character appears, to guarantee visual consistency across scenes.
            3. Always write BOTH "narrationEn" (vivid English voiceover) AND "narrationBn" (natural, expressive Bengali script বাংলা) for every scene. Keep each narration concise (1-2 strong cinematic sentences) so the JSON stays crisp and complete.
            4. Assign varied camera movements and smooth automatic transition types between scenes.
            5. Include an evocative "subtitleText" matching the preferred language (${language.code}).
            User Concept:
            $userPrompt
        """.trimIndent()

        val promptContent = if (referenceBitmap != null) {
            content {
                image(referenceBitmap)
                text("Use the uploaded reference image as the primary visual anchor for character appearance, wardrobe, color palette, and setting.\n$instruction")
            }
        } else {
            content {
                text(instruction)
            }
        }

        val jsonText = runWithFallback(primaryScriptModel, fallbackScriptModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    val approxPct = (buffer.length / 75).coerceIn(5, 92)
                    onStreamProgress(approxPct)
                }
            }
            buffer.toString()
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("Gemini returned an empty screenplay response.")
        }

        return parseBlueprintJson(jsonText, targetSeconds, sceneCount)
    }

    private fun parseBlueprintJson(
        rawJson: String,
        targetSeconds: Int,
        expectedScenes: Int,
    ): GeneratedMovieBlueprint {
        val root = JSONObject(rawJson)
        val title = root.optString("title", "Untitled AI Film").ifBlank { "Untitled AI Film" }
        val musicStyle = root.optString("musicStyle", "Atmospheric cinematic synth and strings")
        val locationBible = root.optString("locationBible", "")
        val colorPalette = root.optString("colorPalette", "Deep obsidian shadows with amber highlights")

        val characters = mutableListOf<CharacterBibleEntry>()
        val charArr = root.optJSONArray("characters")
        if (charArr != null) {
            for (i in 0 until charArr.length()) {
                val obj = charArr.getJSONObject(i)
                characters.add(
                    CharacterBibleEntry(
                        id = obj.optString("id", "char_${i + 1}"),
                        name = obj.optString("name", "Lead ${i + 1}"),
                        appearance = obj.optString("appearance", ""),
                        outfit = obj.optString("outfit", ""),
                        voiceTone = obj.optString("voiceTone", "Warm cinematic"),
                    )
                )
            }
        }

        val scenes = mutableListOf<GeneratedSceneDraft>()
        val scenesArr = root.optJSONArray("scenes")
        if (scenesArr != null) {
            val fallbackDuration = (targetSeconds / scenesArr.length().coerceAtLeast(1)).coerceIn(10, 120)
            for (i in 0 until scenesArr.length()) {
                val obj = scenesArr.getJSONObject(i)
                val ids = mutableListOf<String>()
                val idsArr = obj.optJSONArray("characterIds")
                if (idsArr != null) {
                    for (j in 0 until idsArr.length()) {
                        ids.add(idsArr.getString(j))
                    }
                }
                scenes.add(
                    GeneratedSceneDraft(
                        chapterTitle = obj.optString("chapterTitle", "Scene ${i + 1}"),
                        durationSeconds = obj.optInt("durationSeconds", fallbackDuration).coerceIn(5, 180),
                        visualPrompt = obj.optString("visualPrompt", ""),
                        cameraMovement = obj.optString("cameraMovement", "Slow dolly in"),
                        transitionType = obj.optString("transitionType", "Crossfade"),
                        narrationEn = obj.optString("narrationEn", ""),
                        narrationBn = obj.optString("narrationBn", ""),
                        subtitleText = obj.optString("subtitleText", obj.optString("narrationEn", "")),
                        characterIds = ids.take(10),
                        location = obj.optString("location", ""),
                        mood = obj.optString("mood", "Cinematic"),
                    )
                )
            }
        }

        if (scenes.isEmpty()) {
            throw IllegalStateException("Screenplay JSON contained 0 scenes (expected $expectedScenes).")
        }

        return GeneratedMovieBlueprint(
            title = title,
            characters = characters,
            locationBible = locationBible,
            musicStyle = musicStyle,
            colorPalette = colorPalette,
            scenes = scenes,
        )
    }

    suspend fun generateSceneKeyframe(
        scene: MovieScene,
        style: VideoStyle,
        characterConsistencyBlock: String,
        colorPalette: String,
        referenceBitmap: Bitmap? = null,
    ): Bitmap {
        val fullPrompt = buildString {
            append(style.promptDirective)
            append(". ")
            append("Color grading: ")
            append(colorPalette.ifBlank { "cinematic moody lighting" })
            append(". ")
            if (characterConsistencyBlock.isNotBlank()) {
                append("Maintain exact character continuity: ")
                append(characterConsistencyBlock)
                append(". ")
            }
            if (scene.location.isNotBlank()) {
                append("Location: ")
                append(scene.location)
                append(". ")
            }
            append("Shot composition: ")
            append(scene.cameraMovement)
            append(". Mood: ")
            append(scene.mood)
            append(". Scene action: ")
            append(scene.visualPrompt)
            append(". No text, no subtitles, no watermarks, pure 16:9 cinema still frame.")
        }

        return withTimeout(IMAGE_TIMEOUT_MS) {
            val response = if (referenceBitmap != null) {
                keyframeImageModel.generateContent(
                    content {
                        image(referenceBitmap)
                        text("Keep the exact character face, outfit, and style consistent with this reference image. $fullPrompt")
                    }
                )
            } else {
                keyframeImageModel.generateContent(fullPrompt)
            }
            val imagePart = response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()
            imagePart?.image
                ?: throw IllegalStateException("Image model returned no frame. Ensure Firebase Blaze billing is active for gemini-nano-banana-2.1.")
        }
    }

    companion object {
        fun formatCharactersSummary(characters: List<CharacterBibleEntry>): String =
            characters.joinToString("\n\n") { c ->
                "• ${c.name} (${c.id})\n  Appearance: ${c.appearance}\n  Outfit: ${c.outfit}\n  Voice: ${c.voiceTone}"
            }

        fun buildSrt(scenes: List<MovieScene>, bengali: Boolean): String {
            var cursorMs = 0L
            val sb = StringBuilder()
            scenes.forEachIndexed { idx, scene ->
                val durationMs = scene.durationSeconds.coerceAtLeast(3L) * 1000L
                val startMs = cursorMs
                val endMs = cursorMs + durationMs - 250L
                val text = if (bengali) {
                    scene.narrationBn.ifBlank { scene.subtitleText }
                } else {
                    scene.narrationEn.ifBlank { scene.subtitleText }
                }.trim()
                if (text.isNotEmpty()) {
                    sb.append(idx + 1).append('\n')
                    sb.append(formatSrtTime(startMs)).append(" --> ").append(formatSrtTime(endMs)).append('\n')
                    sb.append(text).append("\n\n")
                }
                cursorMs += durationMs
            }
            return sb.toString().trim()
        }

        private fun formatSrtTime(ms: Long): String {
            val totalSeconds = ms / 1000L
            val millis = ms % 1000L
            val seconds = totalSeconds % 60L
            val minutes = (totalSeconds / 60L) % 60L
            val hours = totalSeconds / 3600L
            return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
        }
    }
}
