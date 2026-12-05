package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.AspectRatioOption
import com.example.domain.VideoEmotion
import com.example.domain.VideoQualityOption
import com.example.domain.VisualStyleOption
import com.example.domain.VoiceCharacter
import com.example.domain.VoiceEmotion
import com.example.domain.VoiceLanguage
import com.example.domain.VoiceQuality
import java.util.Locale

@Composable
fun StudioSectionCard(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    collapsible: Boolean = false,
    initiallyExpanded: Boolean = true,
    trailingHeader: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (collapsible) {
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { expanded = !expanded }
                                .padding(vertical = 4.dp)
                        } else Modifier
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (trailingHeader != null) {
                    trailingHeader()
                }
                if (collapsible) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 14.dp)) {
                    content()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> StudioPillGroup(
    label: String,
    options: List<T>,
    selected: T,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
    testTagPrefix: String,
    scrollableRow: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (scrollableRow) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEachIndexed { idx, opt ->
                    StudioOptionPill(
                        text = itemLabel(opt),
                        selected = opt == selected,
                        onClick = { onSelect(opt) },
                        modifier = Modifier.testTag("${testTagPrefix}_$idx")
                    )
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEachIndexed { idx, opt ->
                    StudioOptionPill(
                        text = itemLabel(opt),
                        selected = opt == selected,
                        onClick = { onSelect(opt) },
                        modifier = Modifier.testTag("${testTagPrefix}_$idx")
                    )
                }
            }
        }
    }
}

@Composable
fun StudioOptionPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }

    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = border
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = fg
            )
        }
    }
}

@Composable
fun <T> StudioDropdownSelector(
    label: String,
    options: List<T>,
    selected: T,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box {
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag(testTag)
                    .clickable { expanded = true },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = itemLabel(selected),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Select $label",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(itemLabel(option)) },
                        onClick = {
                            onSelect(option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun VideoAndVoiceControlsPanel(
    aspectRatio: AspectRatioOption,
    onAspectRatioChange: (AspectRatioOption) -> Unit,
    videoQuality: VideoQualityOption,
    onVideoQualityChange: (VideoQualityOption) -> Unit,
    visualStyle: VisualStyleOption,
    onVisualStyleChange: (VisualStyleOption) -> Unit,
    videoEmotion: VideoEmotion,
    onVideoEmotionChange: (VideoEmotion) -> Unit,
    voiceLanguage: VoiceLanguage,
    onVoiceLanguageChange: (VoiceLanguage) -> Unit,
    voiceCharacter: VoiceCharacter,
    onVoiceCharacterChange: (VoiceCharacter) -> Unit,
    voiceQuality: VoiceQuality,
    onVoiceQualityChange: (VoiceQuality) -> Unit,
    voiceEmotion: VoiceEmotion,
    onVoiceEmotionChange: (VoiceEmotion) -> Unit,
    voiceSpeed: Float,
    onVoiceSpeedChange: (Float) -> Unit,
    voicePitch: Float,
    onVoicePitchChange: (Float) -> Unit,
    isPreviewingVoice: Boolean,
    onPreviewVoice: () -> Unit,
    subtitlesEnabled: Boolean,
    onSubtitlesChange: (Boolean) -> Unit,
    backgroundMusicEnabled: Boolean,
    onBackgroundMusicChange: (Boolean) -> Unit,
    hybridEngineEnabled: Boolean,
    onHybridEngineChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Group 1: Visual Style, Aspect Ratio, Video Quality & Scene Emotion
        StudioSectionCard(
            title = "Video Format & Visual Direction",
            subtitle = "${aspectRatio.shortTag} • ${videoQuality.shortLabel} • ${visualStyle.label}",
            collapsible = true,
            initiallyExpanded = true
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                StudioPillGroup(
                    label = "Aspect Ratio (Zero Cropping / Distortion)",
                    options = AspectRatioOption.entries,
                    selected = aspectRatio,
                    itemLabel = { it.label },
                    onSelect = onAspectRatioChange,
                    testTagPrefix = "aspect_ratio_pill"
                )

                StudioPillGroup(
                    label = "AI Video Quality",
                    options = VideoQualityOption.entries,
                    selected = videoQuality,
                    itemLabel = { it.label },
                    onSelect = onVideoQualityChange,
                    testTagPrefix = "video_quality_pill"
                )

                StudioPillGroup(
                    label = "Visual Style",
                    options = VisualStyleOption.entries,
                    selected = visualStyle,
                    itemLabel = { it.label },
                    onSelect = onVisualStyleChange,
                    testTagPrefix = "visual_style_pill"
                )

                StudioPillGroup(
                    label = "AI Video Emotion (Facial Expression, Lighting & Camera)",
                    options = VideoEmotion.entries,
                    selected = videoEmotion,
                    itemLabel = { it.label },
                    onSelect = onVideoEmotionChange,
                    testTagPrefix = "video_emotion_pill"
                )
            }
        }

        // Group 2: Voiceover Language, Character, Quality, Emotion, Speed/Pitch & Preview
        StudioSectionCard(
            title = "AI Voiceover & Audio Studio",
            subtitle = "${voiceLanguage.label} • ${voiceCharacter.label} • ${voiceEmotion.label}",
            collapsible = true,
            initiallyExpanded = true
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StudioDropdownSelector(
                        label = "Language",
                        options = VoiceLanguage.entries,
                        selected = voiceLanguage,
                        itemLabel = { it.label },
                        onSelect = onVoiceLanguageChange,
                        modifier = Modifier.weight(1f),
                        testTag = "voice_language_dropdown"
                    )
                    StudioDropdownSelector(
                        label = "Voice Character",
                        options = VoiceCharacter.entries,
                        selected = voiceCharacter,
                        itemLabel = { it.label },
                        onSelect = onVoiceCharacterChange,
                        modifier = Modifier.weight(1f),
                        testTag = "voice_character_dropdown"
                    )
                }

                StudioPillGroup(
                    label = "Voice Quality",
                    options = VoiceQuality.entries,
                    selected = voiceQuality,
                    itemLabel = { it.label },
                    onSelect = onVoiceQualityChange,
                    testTagPrefix = "voice_quality_pill"
                )

                StudioPillGroup(
                    label = "AI Voice Emotion",
                    options = VoiceEmotion.entries,
                    selected = voiceEmotion,
                    itemLabel = { it.label },
                    onSelect = onVoiceEmotionChange,
                    testTagPrefix = "voice_emotion_pill"
                )

                // Speed & Pitch Sliders
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Voice Speed",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = String.format(Locale.US, "%.2fx", voiceSpeed),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = voiceSpeed,
                        onValueChange = onVoiceSpeedChange,
                        valueRange = 0.6f..1.6f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("voice_speed_slider")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Voice Pitch",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = String.format(Locale.US, "%.2fx", voicePitch),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = voicePitch,
                        onValueChange = onVoicePitchChange,
                        valueRange = 0.6f..1.5f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("voice_pitch_slider")
                    )
                }

                // Preview Voice button
                FilledTonalButton(
                    onClick = onPreviewVoice,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("preview_voice_button"),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPreviewingVoice) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = "Preview Voice",
                            tint = MaterialTheme.colorScheme.onSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isPreviewingVoice) "Stop Voice Preview" else "Preview Voice (${voiceLanguage.label})",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                // Smart Mixing & Hybrid Engine toggles
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioToggleRow(
                        title = "Auto-Generated Subtitles (${voiceLanguage.label})",
                        subtitle = "Burn crisp RTL/LTR captions into final MP4",
                        checked = subtitlesEnabled,
                        onCheckedChange = onSubtitlesChange,
                        testTag = "toggle_subtitles"
                    )
                    StudioToggleRow(
                        title = "Soft Background Music (Auto-Ducked)",
                        subtitle = "Cinematic ambient score lowers smoothly under voice",
                        checked = backgroundMusicEnabled,
                        onCheckedChange = onBackgroundMusicChange,
                        testTag = "toggle_bgm"
                    )
                    StudioToggleRow(
                        title = "Smart 30-Min Hybrid Engine",
                        subtitle = "Ken Burns 3D keyframes for narration + action clips for dialogue",
                        checked = hybridEngineEnabled,
                        onCheckedChange = onHybridEngineChange,
                        testTag = "toggle_hybrid"
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
