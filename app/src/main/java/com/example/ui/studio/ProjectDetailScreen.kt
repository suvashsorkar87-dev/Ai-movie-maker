package com.example.ui.studio

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ai.GeminiMovieEngine
import com.example.data.model.MovieProject
import com.example.data.model.MovieScene
import com.example.data.model.NarrationLanguage
import com.example.data.model.VideoStyle
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun ProjectDetailScreen(
    project: MovieProject,
    scenes: List<MovieScene>,
    generatingSceneIds: Set<String>,
    exportProgress: Pair<Int, String>?,
    backendConfigured: Boolean,
    onBack: () -> Unit,
    onGenerateKeyframe: (MovieScene) -> Unit,
    onGenerateAllKeyframes: () -> Unit,
    onExportMp4: (fullLength: Boolean, includeSubs: Boolean, includeMusic: Boolean) -> Unit,
    onShareFile: (path: String, mimeType: String) -> Unit,
    onExportSrt: (bengali: Boolean) -> Unit,
    onDispatchWorker: () -> Unit,
    onSpeakScene: (MovieScene, useBengali: Boolean) -> Unit,
    onStopNarration: () -> Unit,
    onSaveSceneNarration: (sceneId: String, en: String, bn: String) -> Unit,
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var editingScene by remember { mutableStateOf<MovieScene?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }

    val tabs = listOf("Preview", "Scenes", "Bible", "SRT")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("detail_back_button")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to projects",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project.title.ifBlank { "Untitled Movie" },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${project.durationMinutes}m • ${project.quality} • ${project.videoStyle.label} • ${scenes.size} scenes",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SecondaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    modifier = Modifier.testTag("detail_tab_${label.lowercase()}"),
                )
            }
        }

        when (selectedTab) {
            0 -> PreviewExportTab(
                project = project,
                scenes = scenes,
                exportProgress = exportProgress,
                backendConfigured = backendConfigured,
                onGenerateAllKeyframes = onGenerateAllKeyframes,
                onOpenExportDialog = { showExportDialog = true },
                onShareMp4 = {
                    if (project.exportedMp4Path.isNotBlank()) {
                        onShareFile(project.exportedMp4Path, "video/mp4")
                    }
                },
                onExportSrt = onExportSrt,
                onDispatchWorker = onDispatchWorker,
                onSpeakScene = onSpeakScene,
                onStopNarration = onStopNarration,
            )
            1 -> ScenesTab(
                project = project,
                scenes = scenes,
                generatingSceneIds = generatingSceneIds,
                onGenerateKeyframe = onGenerateKeyframe,
                onSpeakScene = onSpeakScene,
                onEditNarration = { editingScene = it },
            )
            2 -> BibleTab(project = project)
            3 -> SubtitlesTab(
                project = project,
                scenes = scenes,
                onExportSrt = onExportSrt,
            )
        }
    }

    // Export MP4 Options Dialog
    if (showExportDialog) {
        var fullLength by remember { mutableStateOf(false) }
        var includeSubs by remember { mutableStateOf(true) }
        var includeMusic by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Compile Playable MP4") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Compiles scenes using native Android MediaCodec/MediaMuxer with smooth Ken Burns camera motion, crossfade transitions, subtitles, and an ambient soundtrack.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = fullLength, onCheckedChange = { fullLength = it })
                        Column {
                            Text("Full ${project.durationMinutes}-Minute Movie", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Unchecked exports a fast ~${scenes.size * 5}s preview reel first.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeSubs, onCheckedChange = { includeSubs = it })
                        Text("Burn in ${project.narrationLanguage.label} subtitles")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeMusic, onCheckedChange = { includeMusic = it })
                        Text("Synthesize ambient soundtrack bed")
                    }
                    if (project.quality == "4K") {
                        Text(
                            text = "Note: On-device H.264 encoder caps at 1080p. Dispatch to FastAPI GPU Worker for native 4K.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showExportDialog = false
                        onExportMp4(fullLength, includeSubs, includeMusic)
                    },
                    modifier = Modifier.testTag("confirm_export_mp4_button"),
                ) {
                    Text("Start Export")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) { Text("Cancel") }
            },
        )
    }

    // Scene Narration Edit Dialog
    editingScene?.let { sc ->
        var enDraft by remember(sc.id) { mutableStateOf(sc.narrationEn) }
        var bnDraft by remember(sc.id) { mutableStateOf(sc.narrationBn) }
        AlertDialog(
            onDismissRequest = { editingScene = null },
            title = { Text("Edit Scene ${sc.sceneIndex + 1} Narration") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = enDraft,
                        onValueChange = { enDraft = it },
                        label = { Text("English Voiceover") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = bnDraft,
                        onValueChange = { bnDraft = it },
                        label = { Text("Bengali Voiceover (বাংলা)") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onSaveSceneNarration(sc.id, enDraft, bnDraft)
                    editingScene = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingScene = null }) { Text("Cancel") }
            },
        )
    }

    // Suppress unused warning if context only needed for future actions
    @Suppress("UNUSED_EXPRESSION")
    context
}

@Composable
private fun PreviewExportTab(
    project: MovieProject,
    scenes: List<MovieScene>,
    exportProgress: Pair<Int, String>?,
    backendConfigured: Boolean,
    onGenerateAllKeyframes: () -> Unit,
    onOpenExportDialog: () -> Unit,
    onShareMp4: () -> Unit,
    onExportSrt: (bengali: Boolean) -> Unit,
    onDispatchWorker: () -> Unit,
    onSpeakScene: (MovieScene, useBengali: Boolean) -> Unit,
    onStopNarration: () -> Unit,
) {
    val exportedExists = project.exportedMp4Path.isNotBlank() && File(project.exportedMp4Path).exists()
    var showVideoPlayer by remember(project.exportedMp4Path) { mutableStateOf(exportedExists) }
    var isPlayingStoryboard by remember { mutableStateOf(false) }
    var activeSceneIdx by remember { mutableIntStateOf(0) }

    LaunchedEffect(isPlayingStoryboard, scenes.size) {
        if (isPlayingStoryboard && scenes.isNotEmpty()) {
            val useBn = project.narrationLanguage == NarrationLanguage.BENGALI
            while (isPlayingStoryboard) {
                val sc = scenes[activeSceneIdx.coerceIn(0, scenes.lastIndex)]
                onSpeakScene(sc, useBn)
                delay(4500L)
                activeSceneIdx = (activeSceneIdx + 1) % scenes.size
            }
        } else {
            onStopNarration()
        }
    }

    val keyframesReady = scenes.count { it.keyframePath.isNotBlank() && File(it.keyframePath).exists() }
    val fallbackStyleDrawable = when (project.videoStyle) {
        VideoStyle.REALISTIC -> R.drawable.img_style_realistic
        VideoStyle.CARTOON_3D -> R.drawable.img_style_cartoon3d
        VideoStyle.ANIME -> R.drawable.img_style_anime
        VideoStyle.HORROR_ACTION -> R.drawable.img_studio_hero
    }
    val previewPainter = if (LocalInspectionMode.current) painterResource(fallbackStyleDrawable) else null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Player Monitor
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp)),
            ) {
                if (showVideoPlayer && exportedExists) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val controller = MediaController(ctx)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setVideoURI(Uri.fromFile(File(project.exportedMp4Path)))
                                setOnPreparedListener { mp -> mp.isLooping = false }
                                start()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val activeScene = scenes.getOrNull(activeSceneIdx)
                    val imgModel: Any = if (activeScene != null && activeScene.keyframePath.isNotBlank() && File(activeScene.keyframePath).exists()) {
                        File(activeScene.keyframePath)
                    } else fallbackStyleDrawable
                    AsyncImage(
                        model = imgModel,
                        contentDescription = "Storyboard monitor preview",
                        placeholder = previewPainter,
                        error = previewPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(listOf(Color(0x550B0C10), Color.Transparent, Color(0xDD0B0C10)))
                            )
                    )
                    if (activeScene != null) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "SC ${activeScene.sceneIndex + 1}/${scenes.size} • ${activeScene.chapterTitle}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (project.narrationLanguage == NarrationLanguage.BENGALI) {
                                    activeScene.narrationBn.ifBlank { activeScene.subtitleText }
                                } else {
                                    activeScene.narrationEn.ifBlank { activeScene.subtitleText }
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Surface(
                        color = Color(0xCC0B0C10),
                        shape = RoundedCornerShape(99.dp),
                        modifier = Modifier
                            .align(Alignment.Center),
                    ) {
                        IconButton(
                            onClick = { isPlayingStoryboard = !isPlayingStoryboard },
                            modifier = Modifier.testTag("preview_play_toggle"),
                        ) {
                            Icon(
                                imageVector = if (isPlayingStoryboard) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlayingStoryboard) "Stop preview" else "Play storyboard preview",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }
            }
            if (exportedExists) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { showVideoPlayer = !showVideoPlayer },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (showVideoPlayer) "Storyboard Mode" else "Play Exported MP4")
                    }
                    Button(
                        onClick = onShareMp4,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share MP4")
                    }
                }
            }
        }

        // Export progress bar
        if (exportProgress != null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${exportProgress.first}% — ${exportProgress.second}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        LinearProgressIndicator(
                            progress = { (exportProgress.first / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(99.dp)),
                        )
                    }
                }
            }
        }

        // Production Stats
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatChip("Scenes", "${scenes.size}", Modifier.weight(1f))
                StatChip("Keyframes", "$keyframesReady/${scenes.size}", Modifier.weight(1f))
                StatChip("Runtime", "${project.durationMinutes}:00", Modifier.weight(1f))
            }
        }

        // Primary Production Actions
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onGenerateAllKeyframes,
                    enabled = scenes.isNotEmpty() && keyframesReady < scenes.size,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("generate_all_keyframes_button"),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (keyframesReady == scenes.size && scenes.isNotEmpty()) "All Keyframes Generated"
                        else "Generate Missing Keyframes (${scenes.size - keyframesReady})"
                    )
                }

                Button(
                    onClick = onOpenExportDialog,
                    enabled = exportProgress == null && scenes.isNotEmpty(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("export_mp4_button"),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Export Playable MP4 (On-Device)")
                }

                OutlinedButton(
                    onClick = onDispatchWorker,
                    enabled = scenes.isNotEmpty(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (backendConfigured) "Send to FastAPI GPU Worker"
                        else "Send to GPU Worker (Configure in Settings)"
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { onExportSrt(false) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("English SRT")
                    }
                    OutlinedButton(
                        onClick = { onExportSrt(true) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("বাংলা SRT")
                    }
                }
            }
        }
    }
}

@Composable
private fun ScenesTab(
    project: MovieProject,
    scenes: List<MovieScene>,
    generatingSceneIds: Set<String>,
    onGenerateKeyframe: (MovieScene) -> Unit,
    onSpeakScene: (MovieScene, useBengali: Boolean) -> Unit,
    onEditNarration: (MovieScene) -> Unit,
) {
    val fallbackStyleDrawable = when (project.videoStyle) {
        VideoStyle.REALISTIC -> R.drawable.img_style_realistic
        VideoStyle.CARTOON_3D -> R.drawable.img_style_cartoon3d
        VideoStyle.ANIME -> R.drawable.img_style_anime
        VideoStyle.HORROR_ACTION -> R.drawable.img_studio_hero
    }
    val previewPainter = if (LocalInspectionMode.current) painterResource(fallbackStyleDrawable) else null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(scenes, key = { it.id }) { scene ->
            val isGenerating = scene.id in generatingSceneIds
            val hasFrame = scene.keyframePath.isNotBlank() && File(scene.keyframePath).exists()

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 112.dp, height = 66.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (hasFrame) {
                                AsyncImage(
                                    model = File(scene.keyframePath),
                                    contentDescription = "Scene ${scene.sceneIndex + 1} keyframe",
                                    placeholder = previewPainter,
                                    error = previewPainter,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else if (isGenerating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Image,
                                    contentDescription = "No keyframe yet",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "SCENE ${scene.sceneIndex + 1} • ${scene.durationSeconds}s • ${scene.transitionType}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = scene.chapterTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${scene.location} • ${scene.cameraMovement}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (scene.narrationEn.isNotBlank()) {
                        Text(
                            text = "EN: ${scene.narrationEn}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (scene.narrationBn.isNotBlank()) {
                        Text(
                            text = "বাংলা: ${scene.narrationBn}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row {
                            IconButton(onClick = { onSpeakScene(scene, false) }) {
                                Icon(Icons.Rounded.VolumeUp, contentDescription = "Play English voiceover", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { onSpeakScene(scene, true) }) {
                                Text("বাংলা VO", style = MaterialTheme.typography.labelMedium)
                            }
                            IconButton(onClick = { onEditNarration(scene) }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit scene narration", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        OutlinedButton(
                            onClick = { onGenerateKeyframe(scene) },
                            enabled = !isGenerating,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(if (hasFrame) "Regen Frame" else "Gen Frame", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BibleTab(project: MovieProject) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            BibleCard("Character Consistency Bible", project.charactersSummary.ifBlank { "Characters will appear after story generation." })
        }
        item {
            BibleCard("Locations & Set Design", project.locationBible.ifBlank { "Recurring locations anchored across every shot." })
        }
        item {
            BibleCard("Music Score & Atmosphere", project.musicStyle.ifBlank { "Ambient cinematic underscore." })
        }
        item {
            BibleCard("Color Grading Palette", project.colorPalette.ifBlank { "Obsidian shadows with warm amber highlights." })
        }
    }
}

@Composable
private fun BibleCard(title: String, body: String) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun SubtitlesTab(
    project: MovieProject,
    scenes: List<MovieScene>,
    onExportSrt: (bengali: Boolean) -> Unit,
) {
    var showBengali by remember { mutableStateOf(project.narrationLanguage == NarrationLanguage.BENGALI) }
    val srtText = remember(scenes, showBengali) {
        GeminiMovieEngine.buildSrt(scenes, bengali = showBengali)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { showBengali = false },
                modifier = Modifier.weight(1f),
            ) { Text("English SRT") }
            OutlinedButton(
                onClick = { showBengali = true },
                modifier = Modifier.weight(1f),
            ) { Text("বাংলা SRT") }
        }
        OutlinedButton(
            onClick = { onExportSrt(showBengali) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Export & Share .SRT File")
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
            contentPadding = PaddingValues(14.dp),
        ) {
            item {
                Text(
                    text = srtText.ifBlank { "No subtitle cues generated yet." },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun StatChip(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
