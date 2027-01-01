package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.core.OperationType
import com.example.core.handleFirestoreError
import com.example.data.model.MovieProject
import com.example.data.model.MovieScene
import com.example.data.model.QueueJob
import com.example.data.model.StudioPreferences
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class MovieRepository(private val db: FirebaseFirestore) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google to access your movie studio.")

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    fun observeProjects(userId: String): Flow<List<MovieProject>> = flow {
        val path = "users/$userId/projects"
        emitAll(
            userDoc(userId).collection("projects")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MovieProject::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeProject(userId: String, projectId: String): Flow<MovieProject?> = flow {
        val path = "users/$userId/projects/$projectId"
        emitAll(
            userDoc(userId).collection("projects").document(projectId)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        MovieProject::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeScenes(userId: String, projectId: String): Flow<List<MovieScene>> = flow {
        val path = "users/$userId/projects/$projectId/scenes"
        emitAll(
            userDoc(userId).collection("projects").document(projectId).collection("scenes")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        MovieScene::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.sceneIndex }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeQueue(userId: String): Flow<List<QueueJob>> = flow {
        val path = "users/$userId/queue"
        emitAll(
            userDoc(userId).collection("queue")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        QueueJob::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(firestoreError ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observePreferences(userId: String): Flow<StudioPreferences?> = flow {
        val path = "users/$userId/settings/preferences"
        emitAll(
            userDoc(userId).collection("settings").document("preferences")
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        StudioPreferences::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(firestoreError ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createProject(project: MovieProject): Result<String> {
        val safeId = "proj_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$safeId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("projects").document(safeId)
            docPath = ref.path
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "title" to project.title.trim().ifBlank { "Untitled Movie" }.take(160),
                "prompt" to project.prompt.trim().take(4000),
                "mode" to project.mode,
                "style" to project.style,
                "durationMinutes" to project.durationMinutes,
                "quality" to project.quality,
                "language" to project.language,
                "providerId" to project.providerId,
                "status" to project.status,
                "progressPercent" to project.progressPercent.coerceIn(0L, 100L),
                "sceneCount" to project.sceneCount.coerceIn(0L, 120L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ).apply {
                if (project.charactersSummary.isNotBlank()) put("charactersSummary", project.charactersSummary.take(8000))
                if (project.musicStyle.isNotBlank()) put("musicStyle", project.musicStyle.take(1000))
                if (project.locationBible.isNotBlank()) put("locationBible", project.locationBible.take(6000))
                if (project.colorPalette.isNotBlank()) put("colorPalette", project.colorPalette.take(600))
                if (project.referenceImagePath.isNotBlank()) put("referenceImagePath", project.referenceImagePath.take(1024))
                if (project.quotaNote.isNotBlank()) put("quotaNote", project.quotaNote.take(1000))
            }.filterValues { it != null }
            ref.set(payload).await()
            Result.success(safeId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProjectFields(projectId: String, updates: Map<String, Any>): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$projectId"
        return try {
            val uid = requireUserId()
            require(projectId.isNotBlank()) { "Project ID is required" }
            val ref = userDoc(uid).collection("projects").document(projectId)
            docPath = ref.path
            val sanitized = updates.toMutableMap().apply {
                remove("id")
                remove("userId")
                remove("createdAt")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(sanitized).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteProject(projectId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$projectId"
        return try {
            val uid = requireUserId()
            val projRef = userDoc(uid).collection("projects").document(projectId)
            docPath = projRef.path
            val scenesSnap = projRef.collection("scenes").get().await()
            val batch = db.batch()
            scenesSnap.documents.forEach { batch.delete(it.reference) }
            batch.delete(projRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveScenesBatch(projectId: String, scenes: List<MovieScene>): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$projectId/scenes"
        return try {
            val uid = requireUserId()
            val projRef = userDoc(uid).collection("projects").document(projectId)
            docPath = "${projRef.path}/scenes"
            val batch = db.batch()
            scenes.forEachIndexed { idx, scene ->
                val sceneId = "scene_${String.format(java.util.Locale.US, "%03d", idx + 1)}"
                val ref = projRef.collection("scenes").document(sceneId)
                val payload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "projectId" to projectId,
                    "sceneIndex" to idx.toLong(),
                    "chapterTitle" to scene.chapterTitle.trim().ifBlank { "Scene ${idx + 1}" }.take(160),
                    "durationSeconds" to scene.durationSeconds.coerceIn(3L, 180L),
                    "visualPrompt" to scene.visualPrompt.trim().take(4000),
                    "cameraMovement" to scene.cameraMovement.trim().ifBlank { "Slow push in" }.take(200),
                    "transitionType" to scene.transitionType.trim().ifBlank { "Crossfade" }.take(100),
                    "narrationEn" to scene.narrationEn.trim().take(4000),
                    "narrationBn" to scene.narrationBn.trim().take(4000),
                    "subtitleText" to scene.subtitleText.trim().take(4000),
                    "characterIds" to scene.characterIds.take(10),
                    "location" to scene.location.trim().take(500),
                    "mood" to scene.mood.trim().take(200),
                    "status" to scene.status,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ).apply {
                    if (scene.keyframePath.isNotBlank()) put("keyframePath", scene.keyframePath.take(1024))
                    if (scene.remoteClipUrl.isNotBlank()) put("remoteClipUrl", scene.remoteClipUrl.take(2048))
                }.filterValues { it != null }
                batch.set(ref, payload)
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateSceneFields(
        projectId: String,
        sceneId: String,
        updates: Map<String, Any>,
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/projects/$projectId/scenes/$sceneId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("projects").document(projectId)
                .collection("scenes").document(sceneId)
            docPath = ref.path
            val sanitized = updates.toMutableMap().apply {
                remove("id")
                remove("userId")
                remove("projectId")
                remove("createdAt")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(sanitized).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun enqueueJob(job: QueueJob): Result<String> {
        val jobId = "job_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/queue/$jobId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("queue").document(jobId)
            docPath = ref.path
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "projectId" to job.projectId,
                "projectTitle" to job.projectTitle.trim().ifBlank { "Untitled Movie" }.take(160),
                "providerId" to job.providerId,
                "stage" to job.stage.trim().ifBlank { "Queued" }.take(160),
                "status" to job.status,
                "progressPercent" to job.progressPercent.coerceIn(0L, 100L),
                "quality" to job.quality,
                "durationMinutes" to job.durationMinutes,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ).apply {
                if (job.remoteJobId.isNotBlank()) put("remoteJobId", job.remoteJobId.take(256))
                if (job.errorMessage.isNotBlank()) put("errorMessage", job.errorMessage.take(1000))
                if (job.quotaMessage.isNotBlank()) put("quotaMessage", job.quotaMessage.take(1000))
            }.filterValues { it != null }
            ref.set(payload).await()
            Result.success(jobId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateQueueJob(jobId: String, updates: Map<String, Any>): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/queue/$jobId"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("queue").document(jobId)
            docPath = ref.path
            val sanitized = updates.toMutableMap().apply {
                remove("id")
                remove("userId")
                remove("projectId")
                remove("createdAt")
                put("updatedAt", FieldValue.serverTimestamp())
            }
            ref.update(sanitized).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun savePreferences(prefs: StudioPreferences): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/settings/preferences"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("settings").document("preferences")
            docPath = ref.path
            val existing = ref.get().await()
            if (existing.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "defaultProvider" to prefs.defaultProvider,
                    "backendBaseUrl" to prefs.backendBaseUrl.trim().take(512),
                    "defaultLanguage" to prefs.defaultLanguage,
                    "defaultQuality" to prefs.defaultQuality,
                    "defaultDuration" to prefs.defaultDuration,
                    "autoSubtitles" to prefs.autoSubtitles,
                    "enableMusicBed" to prefs.enableMusicBed,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                ref.update(updates).await()
            } else {
                val payload = mutableMapOf<String, Any>(
                    "userId" to uid,
                    "defaultProvider" to prefs.defaultProvider,
                    "backendBaseUrl" to prefs.backendBaseUrl.trim().take(512),
                    "defaultLanguage" to prefs.defaultLanguage,
                    "defaultQuality" to prefs.defaultQuality,
                    "defaultDuration" to prefs.defaultDuration,
                    "autoSubtitles" to prefs.autoSubtitles,
                    "enableMusicBed" to prefs.enableMusicBed,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                ref.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }
}
