package com.example.domain

enum class ReferenceRole(val label: String) {
    HERO("Hero"),
    CO_STAR("Co-Star"),
    VILLAIN("Villain"),
    BACKGROUND("Background"),
    PROP("Prop / Scene")
}

data class ReferenceImageItem(
    val id: String,
    val localPath: String,
    val role: ReferenceRole,
    val customLabel: String = role.label
)

enum class TargetDurationOption(
    val minutes: Int,
    val label: String,
    val recommendedSceneSeconds: Int
) {
    ONE_MIN(1, "1 min", 6),
    FIVE_MIN(5, "5 min", 6),
    TEN_MIN(10, "10 min", 7),
    TWENTY_MIN(20, "20 min", 7),
    THIRTY_MIN(30, "30 min", 8);

    val maxRecommendedScenes: Int
        get() = (minutes * 60) / recommendedSceneSeconds
}

enum class AspectRatioOption(
    val label: String,
    val shortTag: String,
    val subtitle: String,
    val widthRatio: Int,
    val heightRatio: Int
) {
    RATIO_16_9("16:9 (YouTube Widescreen)", "16:9", "YouTube", 16, 9),
    RATIO_9_16("9:16 (Shorts / Reels / TikTok)", "9:16", "Shorts", 9, 16),
    RATIO_1_1("1:1 (Square)", "1:1", "Square", 1, 1),
    RATIO_4_5("4:5 (Social)", "4:5", "Social", 4, 5);

    fun outputDimensions(quality: VideoQualityOption): Pair<Int, Int> {
        val base = when (quality) {
            VideoQualityOption.HD_720P -> 720
            VideoQualityOption.FHD_1080P -> 1080
            VideoQualityOption.UHD_4K -> 1440 // Safe mobile hardware encoder ceiling with 4K-upscaled crisp bitrate
        }
        val (rawW, rawH) = when (this) {
            RATIO_16_9 -> (base * 16 / 9) to base
            RATIO_9_16 -> base to (base * 16 / 9)
            RATIO_1_1 -> base to base
            RATIO_4_5 -> base to (base * 5 / 4)
        }
        // Hardware H.264 encoders require even dimensions (multiples of 16 preferred)
        val evenW = (rawW / 16) * 16
        val evenH = (rawH / 16) * 16
        return evenW.coerceAtLeast(256) to evenH.coerceAtLeast(256)
    }
}

enum class VideoQualityOption(
    val label: String,
    val shortLabel: String,
    val bitrateBps: Int,
    val fps: Int
) {
    HD_720P("720p Fast", "720p", 3_500_000, 24),
    FHD_1080P("1080p Full HD", "1080p", 6_500_000, 30),
    UHD_4K("4K Upscaled", "4K", 12_000_000, 30)
}

enum class VisualStyleOption(
    val label: String,
    val promptDirective: String
) {
    PIXAR_3D(
        "3D Pixar Animation",
        "3D Pixar-inspired animated film style, expressive stylized characters, soft subsurface scattering, lush volumetric rim lighting, rich 3D depth"
    ),
    CINEMATIC_REALISTIC(
        "Cinematic Realistic",
        "Photorealistic live-action cinema still, anamorphic 35mm lens, shallow depth of field, natural skin textures, dramatic Hollywood color grading"
    ),
    STORYBOOK_2D(
        "2D Storybook",
        "Hand-crafted 2D storybook illustration, painterly gouache textures, warm ink linework, magical atmosphere, classic illustrated frame"
    )
}

enum class VideoEmotion(
    val label: String,
    val promptCues: String
) {
    HAPPY("Happy", "joyful radiant smile, open warm posture, golden sunlight, gentle upbeat camera push"),
    SAD("Sad", "downcast tearful eyes, slumped shoulders, cool misty blue lighting, slow lingering dolly out"),
    ANGRY("Angry", "furrowed brows, intense clenched posture, high-contrast crimson rim lighting, tight dynamic Dutch angle"),
    SCARED_SUSPENSE("Scared / Suspense", "wide alert eyes, cautious tense stance, shadowy low-key chiaroscuro lighting, slow creeping zoom"),
    EXCITED("Excited", "energetic wide grin, dynamic forward motion, vibrant rim glow, sweeping kinetic camera pan"),
    EMOTIONAL_CRYING("Emotional / Crying", "glistening tears, trembling heartfelt expression, soft backlit halo, intimate close-up framing"),
    HEROIC("Heroic", "determined noble gaze, upright heroic stance, epic golden-hour backlight, heroic low-angle upward tilt");

    companion object {
        fun fromNameOrLabel(raw: String): VideoEmotion {
            return entries.firstOrNull {
                it.name.equals(raw, ignoreCase = true) ||
                    it.label.equals(raw, ignoreCase = true) ||
                    raw.contains(it.label.substringBefore(" /"), ignoreCase = true)
            } ?: HEROIC
        }
    }
}

enum class VoiceLanguage(
    val label: String,
    val localeTag: String,
    val sampleLine: String
) {
    URDU("Urdu", "ur-PK", "اس کہانی کا ہر منظر آپ کے خوابوں کو حقیقت میں بدل دے گا۔"),
    HINDI("Hindi", "hi-IN", "इस कहानी का हर दृश्य आपके सपनों को जीवंत कर देगा।"),
    ENGLISH("English", "en-US", "Every scene in this story brings your imagination to life.")
}

enum class VoiceCharacter(
    val label: String,
    val basePitchMultiplier: Float,
    val baseSpeedMultiplier: Float
) {
    WARM_NARRATOR("Warm Narrator", 0.96f, 0.94f),
    MALE_HERO("Male Hero", 0.84f, 1.0f),
    FEMALE("Female", 1.14f, 1.0f),
    CHILD("Child", 1.32f, 1.06f),
    VILLAIN("Villain", 0.72f, 0.90f)
}

enum class VoiceQuality(val label: String) {
    STANDARD("Standard"),
    HD_STUDIO("HD Studio"),
    ULTRA_NATURAL("Ultra Natural")
}

enum class VoiceEmotion(
    val label: String,
    val pitchDelta: Float,
    val speedDelta: Float
) {
    CALM("Calm", -0.04f, -0.06f),
    HAPPY("Happy", 0.08f, 0.05f),
    SAD("Sad", -0.10f, -0.14f),
    ANGRY("Angry", -0.05f, 0.10f),
    FEAR_SUSPENSE("Fear / Suspense", 0.06f, 0.04f),
    DRAMATIC("Dramatic", -0.06f, -0.05f),
    LOVING("Loving", 0.04f, -0.08f)
}

enum class RenderMode(val label: String) {
    KEYFRAME_KEN_BURNS("3D Keyframe + Ken Burns"),
    ACTION_LIP_SYNC("Animated Action / Lip-Sync")
}

enum class SceneStatus {
    PENDING,
    GENERATING_VOICE,
    GENERATING_VISUAL,
    READY,
    ERROR
}

data class ScenePlan(
    val id: String,
    val sceneNumber: Int,
    val startTimeSec: Double,
    val targetDurationSec: Double,
    val measuredVoiceDurationSec: Double? = null,
    val visualPrompt: String,
    val emotion: VideoEmotion,
    val dialogueOrNarration: String,
    val renderMode: RenderMode = RenderMode.KEYFRAME_KEN_BURNS,
    val referencedRoles: List<ReferenceRole> = emptyList(),
    val voiceWavPath: String? = null,
    val keyframeImagePath: String? = null,
    val status: SceneStatus = SceneStatus.PENDING,
    val errorMessage: String? = null
) {
    val effectiveDurationSec: Double
        get() = (measuredVoiceDurationSec ?: targetDurationSec).coerceIn(2.5, 18.0)
}

data class StoryProject(
    val id: String = "active_project",
    val title: String = "Untitled Story",
    val scriptText: String = "",
    val targetDuration: TargetDurationOption = TargetDurationOption.ONE_MIN,
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_16_9,
    val videoQuality: VideoQualityOption = VideoQualityOption.HD_720P,
    val visualStyle: VisualStyleOption = VisualStyleOption.PIXAR_3D,
    val defaultVideoEmotion: VideoEmotion = VideoEmotion.HEROIC,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.ENGLISH,
    val voiceCharacter: VoiceCharacter = VoiceCharacter.WARM_NARRATOR,
    val voiceQuality: VoiceQuality = VoiceQuality.HD_STUDIO,
    val voiceEmotion: VoiceEmotion = VoiceEmotion.CALM,
    val voiceSpeed: Float = 1.0f,
    val voicePitch: Float = 1.0f,
    val subtitlesEnabled: Boolean = true,
    val backgroundMusicEnabled: Boolean = true,
    val hybridEngineEnabled: Boolean = true,
    val referenceImages: List<ReferenceImageItem> = emptyList(),
    val scenes: List<ScenePlan> = emptyList(),
    val exportedMp4Path: String? = null,
    val exportedDurationSec: Double = 0.0,
    val updatedAtMs: Long = System.currentTimeMillis()
)

enum class QueuePhase(val label: String) {
    IDLE("Ready"),
    GENERATING_SCENES("Generating Scenes"),
    STITCHING_MP4("Stitching Final MP4"),
    PAUSED("Paused"),
    COMPLETED("Video Ready"),
    ERROR("Needs Attention")
}

data class RenderJobProgress(
    val phase: QueuePhase = QueuePhase.IDLE,
    val currentSceneIndex: Int = 0,
    val totalScenes: Int = 0,
    val currentStepLabel: String = "",
    val stitchProgress: Float = 0f,
    val isPaused: Boolean = false,
    val errorBanner: String? = null
)

data class AdapterStatus(
    val name: String,
    val category: String,
    val isConfigured: Boolean,
    val isActiveDefault: Boolean,
    val detail: String
)
