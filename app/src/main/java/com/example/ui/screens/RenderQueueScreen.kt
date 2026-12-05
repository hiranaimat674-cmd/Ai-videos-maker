package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.domain.QueuePhase
import com.example.domain.RenderJobProgress
import com.example.domain.ScenePlan
import com.example.domain.SceneStatus
import com.example.domain.StoryProject
import com.example.ui.StoryStudioViewModel
import java.io.File
import java.util.Locale

@Composable
fun RenderQueueScreen(
    project: StoryProject,
    queueProgress: RenderJobProgress,
    viewModel: StoryStudioViewModel,
    onOpenVideoPlayer: () -> Unit,
    onBackToStudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    var previewScene by remember { mutableStateOf<ScenePlan?>(null) }

    val readyCount = project.scenes.count { it.status == SceneStatus.READY }
    val totalCount = project.scenes.size
    val overallFraction = when {
        queueProgress.phase == QueuePhase.COMPLETED -> 1f
        queueProgress.phase == QueuePhase.STITCHING_MP4 ->
            0.85f + queueProgress.stitchProgress * 0.15f
        totalCount > 0 -> (readyCount.toFloat() / totalCount.toFloat()) * 0.85f
        else -> 0f
    }.coerceIn(0f, 1f)

    if (project.scenes.isEmpty() && queueProgress.phase == QueuePhase.IDLE) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.widthIn(max = 460.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_studio_hero_1796449186754),
                    contentDescription = "Render Queue Empty",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(MaterialTheme.shapes.large),
                    contentScale = ContentScale.Crop
                )
                Text(
                    text = "Render Queue Ready",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "Tap Generate Full Video in the Studio tab to launch sequential voiceover, reference-matched visual generation, and MP4 stitching.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onBackToStudio,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Back to Studio")
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val headline = when {
                                queueProgress.phase == QueuePhase.COMPLETED -> "Full Video Stitched!"
                                queueProgress.phase == QueuePhase.STITCHING_MP4 -> "Stitching Final MP4..."
                                totalCount > 0 && queueProgress.currentSceneIndex > 0 ->
                                    "Generating Scene ${queueProgress.currentSceneIndex} of $totalCount"
                                totalCount > 0 -> "$readyCount of $totalCount Scenes Ready"
                                else -> queueProgress.phase.label
                            }
                            Text(
                                text = headline,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("queue_headline")
                            )
                            Text(
                                text = queueProgress.currentStepLabel.ifBlank {
                                    "${project.aspectRatio.shortTag} • ${project.videoQuality.label} • ${project.visualStyle.label}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${(overallFraction * 100).toInt()}%",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    LinearProgressIndicator(
                        progress = { overallFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(6.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )

                    if (!queueProgress.errorBanner.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = "Error",
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = queueProgress.errorBanner,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (queueProgress.phase == QueuePhase.GENERATING_SCENES || queueProgress.phase == QueuePhase.PAUSED) {
                            OutlinedButton(
                                onClick = viewModel::togglePauseQueue,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("pause_resume_queue_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    imageVector = if (queueProgress.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (queueProgress.isPaused) "Resume" else "Pause")
                            }
                        }

                        if (queueProgress.phase == QueuePhase.ERROR || queueProgress.phase == QueuePhase.IDLE) {
                            FilledTonalButton(
                                onClick = viewModel::resumeOrRetryQueue,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("retry_queue_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (queueProgress.phase == QueuePhase.ERROR) "Retry Queue" else "Continue Queue")
                            }
                        }

                        if (readyCount > 0 && queueProgress.phase != QueuePhase.STITCHING_MP4) {
                            FilledTonalButton(
                                onClick = viewModel::stitchCurrentReadyScenes,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("stitch_mp4_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Stitch MP4 ($readyCount)")
                            }
                        }
                    }

                    if (!project.exportedMp4Path.isNullOrBlank() && File(project.exportedMp4Path).exists()) {
                        Button(
                            onClick = onOpenVideoPlayer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_exported_video_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                contentColor = MaterialTheme.colorScheme.onTertiary
                            )
                        ) {
                            Icon(Icons.Default.SmartDisplay, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Watch & Download Final MP4 (${String.format(Locale.US, "%.1fs", project.exportedDurationSec)})",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }

        items(project.scenes, key = { it.id }) { scene ->
            QueueSceneRow(
                scene = scene,
                onPreview = { previewScene = scene },
                onRegenerate = { viewModel.regenerateSingleScene(scene.id) }
            )
        }
    }

    previewScene?.let { scene ->
        AlertDialog(
            onDismissRequest = { previewScene = null },
            title = { Text("Scene ${scene.sceneNumber} Preview") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (scene.keyframeImagePath != null && File(scene.keyframeImagePath).exists()) {
                        AsyncImage(
                            model = File(scene.keyframeImagePath),
                            contentDescription = "Scene ${scene.sceneNumber} visual",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Fit
                        )
                    } else {
                        Text(
                            text = "Keyframe not generated yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = scene.dialogueOrNarration,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Visual Prompt: ${scene.visualPrompt}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.previewSingleSceneVoice(scene) }) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Play Voice")
                }
            },
            dismissButton = {
                TextButton(onClick = { previewScene = null }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun QueueSceneRow(
    scene: ScenePlan,
    onPreview: () -> Unit,
    onRegenerate: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 760.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onPreview),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (scene.keyframeImagePath != null && File(scene.keyframeImagePath).exists()) {
                    AsyncImage(
                        model = File(scene.keyframeImagePath),
                        contentDescription = "Scene ${scene.sceneNumber} thumbnail",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else if (scene.status == SceneStatus.GENERATING_VOICE || scene.status == SceneStatus.GENERATING_VISUAL) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                } else {
                    Text(
                        text = "#${scene.sceneNumber}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Scene ${scene.sceneNumber}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = String.format(Locale.US, "%.1fs", scene.effectiveDurationSec),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    SceneStatusBadge(scene.status)
                }

                Text(
                    text = scene.dialogueOrNarration.ifBlank { scene.visualPrompt },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!scene.errorMessage.isNullOrBlank()) {
                    Text(
                        text = scene.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedButton(
                onClick = onRegenerate,
                enabled = scene.status != SceneStatus.GENERATING_VOICE && scene.status != SceneStatus.GENERATING_VISUAL,
                modifier = Modifier.minimumInteractiveComponentSize(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Regenerate scene ${scene.sceneNumber}", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun SceneStatusBadge(status: SceneStatus) {
    val (label, color) = when (status) {
        SceneStatus.PENDING -> "Pending" to MaterialTheme.colorScheme.onSurfaceVariant
        SceneStatus.GENERATING_VOICE -> "Voiceover..." to MaterialTheme.colorScheme.secondary
        SceneStatus.GENERATING_VISUAL -> "Rendering..." to MaterialTheme.colorScheme.primary
        SceneStatus.READY -> "Ready" to MaterialTheme.colorScheme.tertiary
        SceneStatus.ERROR -> "Error" to MaterialTheme.colorScheme.error
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (status == SceneStatus.READY) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}
