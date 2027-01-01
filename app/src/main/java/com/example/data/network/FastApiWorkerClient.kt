package com.example.data.network

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class WorkerHealthResponse(
    @Json(name = "status") val status: String = "unknown",
    @Json(name = "gpu_available") val gpuAvailable: Boolean = false,
    @Json(name = "gpu_name") val gpuName: String = "CPU Only",
    @Json(name = "active_provider") val activeProvider: String = "unknown",
    @Json(name = "supported_providers") val supportedProviders: List<String> = emptyList(),
    @Json(name = "queue_depth") val queueDepth: Int = 0,
    @Json(name = "max_concurrent_jobs") val maxConcurrentJobs: Int = 1,
    @Json(name = "quota_note") val quotaNote: String = "",
)

@JsonClass(generateAdapter = true)
data class WorkerScenePayload(
    @Json(name = "scene_index") val sceneIndex: Int,
    @Json(name = "chapter_title") val chapterTitle: String,
    @Json(name = "duration_seconds") val durationSeconds: Int,
    @Json(name = "visual_prompt") val visualPrompt: String,
    @Json(name = "camera_movement") val cameraMovement: String,
    @Json(name = "transition_type") val transitionType: String,
    @Json(name = "narration_en") val narrationEn: String,
    @Json(name = "narration_bn") val narrationBn: String,
    @Json(name = "subtitle_text") val subtitleText: String,
)

@JsonClass(generateAdapter = true)
data class CreateRenderJobRequest(
    @Json(name = "project_id") val projectId: String,
    @Json(name = "title") val title: String,
    @Json(name = "style") val style: String,
    @Json(name = "quality") val quality: String,
    @Json(name = "duration_minutes") val durationMinutes: Int,
    @Json(name = "language") val language: String,
    @Json(name = "provider") val provider: String,
    @Json(name = "character_bible") val characterBible: String,
    @Json(name = "music_style") val musicStyle: String,
    @Json(name = "scenes") val scenes: List<WorkerScenePayload>,
)

@JsonClass(generateAdapter = true)
data class WorkerJobResponse(
    @Json(name = "job_id") val jobId: String,
    @Json(name = "status") val status: String,
    @Json(name = "stage") val stage: String = "",
    @Json(name = "progress_percent") val progressPercent: Int = 0,
    @Json(name = "output_video_url") val outputVideoUrl: String? = null,
    @Json(name = "error_message") val errorMessage: String? = null,
    @Json(name = "quota_message") val quotaMessage: String? = null,
)

interface FastApiWorkerApi {
    @GET("api/v1/health")
    suspend fun getHealth(): WorkerHealthResponse

    @POST("api/v1/jobs")
    suspend fun submitJob(@Body request: CreateRenderJobRequest): WorkerJobResponse

    @GET("api/v1/jobs/{jobId}")
    suspend fun getJobStatus(@Path("jobId") jobId: String): WorkerJobResponse

    @POST("api/v1/jobs/{jobId}/cancel")
    suspend fun cancelJob(@Path("jobId") jobId: String): WorkerJobResponse
}

object FastApiWorkerClientFactory {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    fun create(baseUrl: String, bearerToken: String): FastApiWorkerApi {
        val normalizedUrl = baseUrl.trim().trimEnd('/').let { raw ->
            val withScheme = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "http://$raw"
            "$withScheme/"
        }

        val authInterceptor = Interceptor { chain ->
            val reqBuilder = chain.request().newBuilder()
            if (bearerToken.isNotBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            chain.proceed(reqBuilder.build())
        }

        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(authInterceptor)
            .addInterceptor(logging)
            .build()

        return Retrofit.Builder()
            .baseUrl(normalizedUrl)
            .client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(FastApiWorkerApi::class.java)
    }
}
