package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.data.model.MovieProject
import com.example.data.model.MovieScene
import com.example.data.model.NarrationLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.sin

data class ExportSpec(
    val fullLength: Boolean,
    val width: Int,
    val height: Int,
    val includeSubtitles: Boolean,
    val includeMusicBed: Boolean,
    val language: NarrationLanguage,
)

object LocalMp4Exporter {
    private const val VIDEO_MIME = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val AUDIO_MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val FPS = 15
    private const val SAMPLE_RATE = 44100
    private const val CHANNEL_COUNT = 1

    suspend fun exportSrtFile(
        context: Context,
        project: MovieProject,
        srtContent: String,
        suffix: String,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        val safeTitle = project.title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "movie" }
        val outFile = File(dir, "${safeTitle}_$suffix.srt")
        FileOutputStream(outFile).use { it.write(srtContent.toByteArray(Charsets.UTF_8)) }
        outFile
    }

    suspend fun compileMovieToMp4(
        context: Context,
        project: MovieProject,
        scenes: List<MovieScene>,
        spec: ExportSpec,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): Result<File> = withContext(Dispatchers.Default) {
        if (scenes.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Add at least one scene before exporting MP4."))
        }

        val width = (spec.width.coerceIn(640, 1920) / 16) * 16
        val height = (spec.height.coerceIn(360, 1080) / 16) * 16
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        val safeTitle = project.title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "movie" }
        val tag = if (spec.fullLength) "${project.durationMinutes}m" else "reel"
        val outFile = File(dir, "${safeTitle}_${tag}_${height}p.mp4")
        if (outFile.exists()) outFile.delete()

        // Scale total duration for Quick Reel preview (~5s per scene) vs Full 5–10 min movie
        val sceneDurationsSec = scenes.map { scene ->
            if (spec.fullLength) {
                scene.durationSeconds.toInt().coerceIn(5, 120)
            } else {
                5
            }
        }
        val totalSeconds = sceneDurationsSec.sum().coerceAtLeast(5)
        val totalFrames = totalSeconds * FPS

        var videoCodec: MediaCodec? = null
        var audioCodec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            onProgress(2, "Initializing H.264 encoder (${width}x${height})…")

            // Decode scene bitmaps ahead of render loop
            val loadedBitmaps = scenes.map { scene ->
                if (scene.keyframePath.isNotBlank() && File(scene.keyframePath).exists()) {
                    BitmapFactory.decodeFile(scene.keyframePath)
                } else {
                    null
                }
            }

            val videoFormat = MediaFormat.createVideoFormat(VIDEO_MIME, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, if (width >= 1920) 4_500_000 else 2_400_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }

            val vCodec = MediaCodec.createEncoderByType(VIDEO_MIME).apply {
                configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            videoCodec = vCodec
            val inputSurface = vCodec.createInputSurface()
            vCodec.start()

            val audioFormat = if (spec.includeMusicBed) {
                MediaFormat.createAudioFormat(AUDIO_MIME, SAMPLE_RATE, CHANNEL_COUNT).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
                }
            } else null

            val aCodec: MediaCodec? = if (audioFormat != null) {
                MediaCodec.createEncoderByType(AUDIO_MIME).apply {
                    configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            } else null
            audioCodec = aCodec

            val m = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            var videoTrackIndex = -1
            var audioTrackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()

            fun tryStartMuxer() {
                if (!muxerStarted && videoTrackIndex >= 0 && (aCodec == null || audioTrackIndex >= 0)) {
                    m.start()
                    muxerStarted = true
                }
            }

            val pendingVideoSamples = mutableListOf<Triple<ByteArray, MediaCodec.BufferInfo, Unit>>()
            fun drainVideo(endOfStream: Boolean) {
                if (endOfStream) vCodec.signalEndOfInputStream()
                while (true) {
                    val outIdx = vCodec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            videoTrackIndex = m.addTrack(vCodec.outputFormat)
                            tryStartMuxer()
                        }
                        outIdx >= 0 -> {
                            val encoded = vCodec.getOutputBuffer(outIdx)
                            if (encoded != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                if (muxerStarted) {
                                    m.writeSampleData(videoTrackIndex, encoded, bufferInfo)
                                } else {
                                    val copy = ByteArray(bufferInfo.size)
                                    encoded.get(copy)
                                    val infoCopy = MediaCodec.BufferInfo().apply {
                                        set(0, copy.size, bufferInfo.presentationTimeUs, bufferInfo.flags)
                                    }
                                    pendingVideoSamples.add(Triple(copy, infoCopy, Unit))
                                }
                            }
                            vCodec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            val pendingAudioSamples = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()
            fun drainAudio(endOfStream: Boolean) {
                val codec = aCodec ?: return
                val aInfo = MediaCodec.BufferInfo()
                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(aInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            audioTrackIndex = m.addTrack(codec.outputFormat)
                            tryStartMuxer()
                        }
                        outIdx >= 0 -> {
                            val encoded = codec.getOutputBuffer(outIdx)
                            if (encoded != null && aInfo.size > 0 && (aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                encoded.position(aInfo.offset)
                                encoded.limit(aInfo.offset + aInfo.size)
                                if (muxerStarted) {
                                    m.writeSampleData(audioTrackIndex, encoded, aInfo)
                                } else {
                                    val copy = ByteArray(aInfo.size)
                                    encoded.get(copy)
                                    val infoCopy = MediaCodec.BufferInfo().apply {
                                        set(0, copy.size, aInfo.presentationTimeUs, aInfo.flags)
                                    }
                                    pendingAudioSamples.add(copy to infoCopy)
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(245, 166, 35)
                textSize = height * 0.032f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(210, 229, 231, 235)
                textSize = height * 0.022f
                typeface = Typeface.MONOSPACE
            }
            val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = height * 0.036f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                setShadowLayer(4f, 0f, 2f, Color.BLACK)
            }

            // First encode subtle ambient cinema score if enabled
            if (aCodec != null) {
                onProgress(6, "Synthesizing ambient cinema soundtrack…")
                val totalAudioSamples = totalSeconds.toLong() * SAMPLE_RATE.toLong()
                val chunkSamples = 1024
                val pcm = ShortArray(chunkSamples)
                var sampleIndex = 0L
                val roots = doubleArrayOf(110.0, 98.0, 130.81, 87.31) // Am - G - C - F ambient pad
                while (sampleIndex < totalAudioSamples) {
                    coroutineContext.ensureActive()
                    val inIdx = aCodec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = aCodec.getInputBuffer(inIdx) ?: continue
                        inBuf.clear()
                        val count = minOf(chunkSamples.toLong(), totalAudioSamples - sampleIndex).toInt()
                        for (i in 0 until count) {
                            val globalIdx = sampleIndex + i
                            val t = globalIdx.toDouble() / SAMPLE_RATE.toDouble()
                            val chordIdx = ((t / 6.0).toInt()) % roots.size
                            val root = roots[chordIdx]
                            val env = 0.35 + 0.15 * sin(2.0 * PI * 0.18 * t)
                            val fadeOut = if (totalAudioSamples - globalIdx < SAMPLE_RATE * 2) {
                                (totalAudioSamples - globalIdx).toDouble() / (SAMPLE_RATE * 2.0)
                            } else 1.0
                            val wave = (
                                sin(2.0 * PI * root * t) * 0.55 +
                                    sin(2.0 * PI * (root * 1.5) * t) * 0.25 +
                                    sin(2.0 * PI * (root * 2.0) * t) * 0.20
                                ) * env * fadeOut * 0.14
                            pcm[i] = (wave * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                        inBuf.order(ByteOrder.LITTLE_ENDIAN)
                        val shortBuf = inBuf.asShortBuffer()
                        shortBuf.put(pcm, 0, count)
                        val ptsUs = (sampleIndex * 1_000_000L) / SAMPLE_RATE
                        aCodec.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                        sampleIndex += count
                    }
                    drainAudio(false)
                }
                // Signal audio EOS
                val eosIdx = aCodec.dequeueInputBuffer(10_000L)
                if (eosIdx >= 0) {
                    val ptsUs = (sampleIndex * 1_000_000L) / SAMPLE_RATE
                    aCodec.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                }
                drainAudio(true)
            }

            // Render every frame to MediaCodec input surface
            var renderedFrames = 0
            val srcRect = Rect()
            val dstRect = RectF(0f, 0f, width.toFloat(), height.toFloat())

            scenes.forEachIndexed { sceneIdx, scene ->
                val durationSec = sceneDurationsSec[sceneIdx]
                val sceneFrames = durationSec * FPS
                val bmp = loadedBitmaps[sceneIdx]
                val subtitleLine = when (spec.language) {
                    NarrationLanguage.BENGALI -> scene.narrationBn.ifBlank { scene.subtitleText }
                    NarrationLanguage.ENGLISH -> scene.narrationEn.ifBlank { scene.subtitleText }
                    NarrationLanguage.BILINGUAL -> {
                        val en = scene.narrationEn.ifBlank { scene.subtitleText }
                        val bn = scene.narrationBn
                        if (bn.isNotBlank() && bn != en) "$en\n$bn" else en
                    }
                }

                for (f in 0 until sceneFrames) {
                    coroutineContext.ensureActive()
                    val t = f.toFloat() / sceneFrames.coerceAtLeast(1).toFloat()
                    val canvas = inputSurface.lockCanvas(null)
                    try {
                        drawCinemaFrame(
                            canvas = canvas,
                            width = width,
                            height = height,
                            projectTitle = project.title,
                            scene = scene,
                            sceneIndex = sceneIdx,
                            sceneCount = scenes.size,
                            bitmap = bmp,
                            progressInScene = t,
                            subtitleText = if (spec.includeSubtitles) subtitleLine else "",
                            paint = paint,
                            overlayPaint = overlayPaint,
                            titlePaint = titlePaint,
                            metaPaint = metaPaint,
                            subPaint = subPaint,
                            srcRect = srcRect,
                            dstRect = dstRect,
                        )
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }

                    renderedFrames++
                    drainVideo(false)
                    if (muxerStarted) {
                        if (pendingVideoSamples.isNotEmpty()) {
                            pendingVideoSamples.forEach { (bytes, info, _) ->
                                m.writeSampleData(videoTrackIndex, ByteBuffer.wrap(bytes), info)
                            }
                            pendingVideoSamples.clear()
                        }
                        if (pendingAudioSamples.isNotEmpty() && audioTrackIndex >= 0) {
                            pendingAudioSamples.forEach { (bytes, info) ->
                                m.writeSampleData(audioTrackIndex, ByteBuffer.wrap(bytes), info)
                            }
                            pendingAudioSamples.clear()
                        }
                    }

                    if (renderedFrames % FPS == 0 || renderedFrames == totalFrames) {
                        val pct = 12 + ((renderedFrames.toFloat() / totalFrames.toFloat()) * 85f).toInt()
                        onProgress(
                            pct.coerceIn(12, 97),
                            "Encoding scene ${sceneIdx + 1}/${scenes.size} (${renderedFrames / FPS}s / ${totalSeconds}s)…"
                        )
                    }
                }
            }

            onProgress(98, "Finalizing MP4 container…")
            drainVideo(true)
            loadedBitmaps.forEach { it?.recycle() }

            if (muxerStarted) {
                pendingVideoSamples.forEach { (bytes, info, _) ->
                    m.writeSampleData(videoTrackIndex, ByteBuffer.wrap(bytes), info)
                }
                if (audioTrackIndex >= 0) {
                    pendingAudioSamples.forEach { (bytes, info) ->
                        m.writeSampleData(audioTrackIndex, ByteBuffer.wrap(bytes), info)
                    }
                }
                m.stop()
            }
            m.release()
            muxer = null
            vCodec.stop()
            vCodec.release()
            videoCodec = null
            aCodec?.stop()
            aCodec?.release()
            audioCodec = null

            onProgress(100, "Export complete")
            Result.success(outFile)
        } catch (e: Exception) {
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { videoCodec?.stop(); videoCodec?.release() } catch (_: Exception) {}
            try { audioCodec?.stop(); audioCodec?.release() } catch (_: Exception) {}
            Result.failure(e)
        }
    }

    private fun drawCinemaFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        projectTitle: String,
        scene: MovieScene,
        sceneIndex: Int,
        sceneCount: Int,
        bitmap: Bitmap?,
        progressInScene: Float,
        subtitleText: String,
        paint: Paint,
        overlayPaint: Paint,
        titlePaint: Paint,
        metaPaint: Paint,
        subPaint: TextPaint,
        srcRect: Rect,
        dstRect: RectF,
    ) {
        canvas.drawColor(Color.rgb(11, 12, 16))

        if (bitmap != null && !bitmap.isRecycled) {
            // Subtle Ken Burns zoom/pan across scene duration
            val zoomStart = if (sceneIndex % 2 == 0) 1.0f else 1.12f
            val zoomEnd = if (sceneIndex % 2 == 0) 1.12f else 1.0f
            val zoom = zoomStart + (zoomEnd - zoomStart) * progressInScene
            val cropW = (bitmap.width / zoom).toInt().coerceAtLeast(1)
            val cropH = (bitmap.height / zoom).toInt().coerceAtLeast(1)
            val panRangeX = (bitmap.width - cropW).coerceAtLeast(0)
            val left = if (sceneIndex % 3 == 0) (panRangeX * progressInScene).toInt() else panRangeX / 2
            val top = ((bitmap.height - cropH) / 2).coerceAtLeast(0)
            srcRect.set(left, top, (left + cropW).coerceAtMost(bitmap.width), (top + cropH).coerceAtMost(bitmap.height))
            canvas.drawBitmap(bitmap, srcRect, dstRect, paint)
        } else {
            // Atmospheric dark cinema storyboard slate when keyframe isn't generated yet
            val grad = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    Color.rgb(15, 23, 42),
                    Color.rgb(17, 19, 26),
                    Color.rgb(42, 28, 10),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            overlayPaint.shader = grad
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), overlayPaint)
            overlayPaint.shader = null
        }

        // Top subtle vignette + chapter header
        val topVignette = LinearGradient(
            0f, 0f, 0f, height * 0.24f,
            Color.argb(185, 8, 10, 14),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        overlayPaint.shader = topVignette
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.24f, overlayPaint)
        overlayPaint.shader = null

        val padX = width * 0.045f
        canvas.drawText(
            "SC ${sceneIndex + 1}/$sceneCount  •  ${scene.chapterTitle.uppercase()}",
            padX,
            height * 0.075f,
            titlePaint,
        )
        canvas.drawText(
            "${projectTitle}  |  ${scene.cameraMovement}  |  ${scene.mood}",
            padX,
            height * 0.115f,
            metaPaint,
        )

        // Bottom cinema vignette + burned-in subtitle bar
        if (subtitleText.isNotBlank()) {
            val botVignette = LinearGradient(
                0f, height * 0.62f, 0f, height.toFloat(),
                Color.TRANSPARENT,
                Color.argb(230, 8, 10, 14),
                Shader.TileMode.CLAMP,
            )
            overlayPaint.shader = botVignette
            canvas.drawRect(0f, height * 0.62f, width.toFloat(), height.toFloat(), overlayPaint)
            overlayPaint.shader = null

            val textWidth = (width * 0.84f).toInt()
            val layout = StaticLayout.Builder.obtain(subtitleText, 0, subtitleText.length, subPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(4f, 1.15f)
                .setMaxLines(4)
                .build()
            val y = height - layout.height - height * 0.07f
            canvas.save()
            canvas.translate((width - textWidth) / 2f, y)
            layout.draw(canvas)
            canvas.restore()
        }

        // Smooth fade-in and fade-out scene transition envelope
        val fadeFraction = 0.08f
        val fadeAlpha = when {
            progressInScene < fadeFraction -> 1f - (progressInScene / fadeFraction)
            progressInScene > (1f - fadeFraction) -> (progressInScene - (1f - fadeFraction)) / fadeFraction
            else -> 0f
        }.coerceIn(0f, 1f)
        if (fadeAlpha > 0.01f) {
            overlayPaint.color = Color.argb((fadeAlpha * 255).toInt(), 8, 10, 14)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), overlayPaint)
        }
    }
}
