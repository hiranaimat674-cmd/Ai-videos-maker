package com.example.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.domain.AspectRatioOption
import com.example.domain.ReferenceImageItem
import com.example.domain.ReferenceRole
import com.example.domain.RenderMode
import com.example.domain.ScenePlan
import com.example.domain.StoryProject
import com.example.domain.VideoEmotion
import com.example.domain.VideoQualityOption
import com.example.domain.VisualStyleOption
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private const val TAG = "GeminiStoryRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val SCENES_PER_GEMINI_BATCH = 14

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

class GeminiStoryRepository {

    private val sceneBreakdownSchema = Schema.obj(
        properties = mapOf(
            "projectTitle" to Schema.string(description = "Short cinematic title for the story"),
            "scenes" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "sceneNumber" to Schema.integer(description = "1-based sequential scene number"),
                        "durationSec" to Schema.integer(description = "Recommended scene duration between 5 and 8 seconds"),
                        "visualPrompt" to Schema.string(description = "Detailed visual prompt for 3D/cinematic scene generation referencing character roles, camera framing, lighting, and emotion"),
                        "emotion" to Schema.enumeration(
                            values = listOf(
                                "Happy",
                                "Sad",
                                "Angry",
                                "Scared / Suspense",
                                "Excited",
                                "Emotional / Crying",
                                "Heroic"
                            ),
                            description = "Dominant scene emotion"
                        ),
                        "dialogueOrNarration" to Schema.string(description = "Exact narration or character dialogue in the requested script language (Urdu, Hindi, or English)"),
                        "isDialogueHeavy" to Schema.boolean(description = "True if characters speak directly on screen (Action/Lip-Sync), false if narrator voiceover (Keyframe + Ken Burns)"),
                        "rolesUsed" to Schema.array(
                            items = Schema.string(),
                            description = "Reference roles appearing in this scene (e.g. Hero, Co-Star, Villain, Background, Prop)"
                        )
                    )
                )
            )
        )
    )

    private fun breakdownConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = sceneBreakdownSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryBreakdownModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = breakdownConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackBreakdownModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = breakdownConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    /**
     * Converts a script (supporting Urdu, Hindi, English, and up to 30 minutes duration)
     * into sequential 5-8 second numbered scenes using batched streaming calls so long scripts
     * never exceed token or timeout budgets.
     */
    suspend fun generateSceneBreakdown(
        project: StoryProject,
        onBatchProgress: (String) -> Unit
    ): Pair<String, List<ScenePlan>> {
        val script = project.scriptText.trim()
        require(script.isNotEmpty()) { "Please write or paste a script first." }

        val targetSeconds = project.targetDuration.minutes * 60
        val avgSceneSec = project.targetDuration.recommendedSceneSeconds
        val desiredScenes = (targetSeconds / avgSceneSec).coerceIn(4, 240)
        val totalBatches = max(1, ceil(desiredScenes / SCENES_PER_GEMINI_BATCH.toDouble()).toInt())

        val scriptSegments = splitScriptIntoSegments(script, totalBatches)
        val referenceSummary = if (project.referenceImages.isEmpty()) {
            "No reference images uploaded; maintain consistent character descriptions across every scene."
        } else {
            project.referenceImages.joinToString("\n") {
                "- [${it.role.label}] ${it.customLabel}"
            }
        }

        // Load compact reference thumbnails for batch 1 multimodal grounding (<= 384px, well under 20MB)
        val refThumbnails = withContext(Dispatchers.IO) {
            project.referenceImages.take(3).mapNotNull { item ->
                decodeScaledBitmap(item.localPath, 384)?.let { bmp -> item to bmp }
            }
        }

        val allScenes = mutableListOf<ScenePlan>()
        var detectedTitle = project.title.takeIf { it.isNotBlank() && it != "Untitled Story" } ?: "StoryStudio Film"
        var runningTimeSec = 0.0

        for (batchIdx in 0 until totalBatches) {
            currentCoroutineContext().ensureActive()
            val startSceneNum = batchIdx * SCENES_PER_GEMINI_BATCH + 1
            val remainingScenes = desiredScenes - allScenes.size
            val batchSceneCount = min(SCENES_PER_GEMINI_BATCH, remainingScenes)
            if (batchSceneCount <= 0) break

            onBatchProgress("Generating scene prompts (Batch ${batchIdx + 1} of $totalBatches)...")

            val segmentText = scriptSegments[batchIdx]
            val promptText = buildString {
                appendLine("You are StoryStudio AI, an expert 3D animation & film director.")
                appendLine("Convert the following story segment into EXACTLY $batchSceneCount sequential 5-to-8 second scenes.")
                appendLine("Start numbering scenes at sceneNumber = $startSceneNum.")
                appendLine()
                appendLine("PROJECT SETTINGS:")
                appendLine("- Visual Style: ${project.visualStyle.label} (${project.visualStyle.promptDirective})")
                appendLine("- Aspect Ratio: ${project.aspectRatio.label} (frame subjects cleanly inside ${project.aspectRatio.shortTag} with zero awkward cropping)")
                appendLine("- Default Mood: ${project.defaultVideoEmotion.label} (${project.defaultVideoEmotion.promptCues})")
                appendLine("- Voiceover Language: ${project.voiceLanguage.label} (keep dialogueOrNarration strictly in ${project.voiceLanguage.label}, preserving Urdu/Hindi/English script naturally)")
                appendLine()
                appendLine("UPLOADED CHARACTER & SCENE REFERENCES:")
                appendLine(referenceSummary)
                appendLine()
                appendLine("RULES:")
                appendLine("1. Each scene durationSec MUST be between 5 and 8 seconds.")
                appendLine("2. Each visualPrompt MUST describe the scene clearly with character consistency, facial expression, body language, lighting, and camera movement.")
                appendLine("3. Expand or pace narration/dialogue naturally so the segment fills ~$batchSceneCount scenes cleanly without skipping story beats.")
                appendLine("4. Output valid JSON matching the schema.")
                appendLine()
                appendLine("STORY SEGMENT (${batchIdx + 1}/$totalBatches):")
                appendLine(segmentText)
            }

            val jsonString = runWithFallback(
                primary = primaryBreakdownModel,
                fallback = fallbackBreakdownModel
            ) { model ->
                val buffer = StringBuilder()
                val reqContent = content {
                    if (batchIdx == 0 && refThumbnails.isNotEmpty()) {
                        refThumbnails.forEach { (item, bmp) ->
                            text("Reference [${item.role.label} - ${item.customLabel}]:")
                            image(bmp)
                        }
                    }
                    text(promptText)
                }
                model.generateContentStream(reqContent).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                throw IllegalStateException("AI returned an empty scene list for batch ${batchIdx + 1}.")
            }

            val parsed = JSONObject(jsonString)
            if (batchIdx == 0) {
                val t = parsed.optString("projectTitle").trim()
                if (t.isNotBlank()) detectedTitle = t
            }
            val scenesArr = parsed.getJSONArray("scenes")
            for (i in 0 until scenesArr.length()) {
                val obj = scenesArr.getJSONObject(i)
                val dur = obj.optInt("durationSec", avgSceneSec).coerceIn(5, 8).toDouble()
                val emotion = VideoEmotion.fromNameOrLabel(
                    obj.optString("emotion", project.defaultVideoEmotion.label)
                )
                val rolesArr = obj.optJSONArray("rolesUsed")
                val roles = mutableListOf<ReferenceRole>()
                if (rolesArr != null) {
                    for (r in 0 until rolesArr.length()) {
                        val roleStr = rolesArr.optString(r)
                        ReferenceRole.entries.firstOrNull {
                            it.label.equals(roleStr, ignoreCase = true) ||
                                roleStr.contains(it.name, ignoreCase = true)
                        }?.let { roles.add(it) }
                    }
                }
                val isDialogue = obj.optBoolean("isDialogueHeavy", false)
                val renderMode = if (project.hybridEngineEnabled && !isDialogue) {
                    RenderMode.KEYFRAME_KEN_BURNS
                } else {
                    RenderMode.ACTION_LIP_SYNC
                }

                allScenes.add(
                    ScenePlan(
                        id = UUID.randomUUID().toString(),
                        sceneNumber = allScenes.size + 1,
                        startTimeSec = runningTimeSec,
                        targetDurationSec = dur,
                        visualPrompt = obj.optString("visualPrompt").trim(),
                        emotion = emotion,
                        dialogueOrNarration = obj.optString("dialogueOrNarration").trim(),
                        renderMode = renderMode,
                        referencedRoles = roles.distinct()
                    )
                )
                runningTimeSec += dur
            }
        }

        return detectedTitle to allScenes
    }

    /**
     * Generates a high-resolution reference-anchored scene keyframe using Firebase AI Logic
     * (`gemini-nano-banana-2.1`) with exact AspectRatio and Resolution framing.
     */
    suspend fun generateSceneKeyframe(
        scene: ScenePlan,
        visualStyle: VisualStyleOption,
        aspectRatio: AspectRatioOption,
        quality: VideoQualityOption,
        referenceImages: List<ReferenceImageItem>
    ): Bitmap {
        val modelAspect = when (aspectRatio) {
            AspectRatioOption.RATIO_16_9 -> AspectRatio.LANDSCAPE_16x9
            AspectRatioOption.RATIO_9_16 -> AspectRatio.PORTRAIT_9x16
            AspectRatioOption.RATIO_1_1 -> AspectRatio.SQUARE_1x1
            AspectRatioOption.RATIO_4_5 -> AspectRatio.PORTRAIT_3x4
        }

        val imageSize = when (quality) {
            VideoQualityOption.HD_720P -> ImageSize.SIZE_1K
            VideoQualityOption.FHD_1080P -> ImageSize.SIZE_1K
            VideoQualityOption.UHD_4K -> ImageSize.SIZE_2K
        }

        val config = generationConfig {
            responseModalities = listOf(ResponseModality.IMAGE)
            imageConfig = ImageConfig.builder()
                .setAspectRatio(modelAspect)
                .setImageSize(imageSize)
                .build()
        }

        val imageModel = Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = config
        )

        val prioritizedRefs = withContext(Dispatchers.IO) {
            val matching = referenceImages.filter { it.role in scene.referencedRoles }
            val chosen = (matching + referenceImages).distinctBy { it.id }.take(4)
            chosen.mapNotNull { ref ->
                decodeScaledBitmap(ref.localPath, 768)?.let { bmp -> ref to bmp }
            }
        }

        val fullPrompt = buildString {
            appendLine("Create a single cohesive film frame in ${visualStyle.label} style.")
            appendLine("Style directive: ${visualStyle.promptDirective}.")
            appendLine("Framing: Strict ${aspectRatio.shortTag} composition. Keep all characters, faces, and focal elements comfortably inside safe margins with zero awkward cropping or distortion.")
            appendLine("Emotion & Cinematography: ${scene.emotion.label} — ${scene.emotion.promptCues}.")
            if (prioritizedRefs.isNotEmpty()) {
                appendLine("Preserve exact character appearance, clothing, and visual identity from the attached reference images.")
            }
            appendLine("Scene action: ${scene.visualPrompt}")
            appendLine("No text overlays, no watermarks, no split panels.")
        }

        val response = withTimeout(IMAGE_TIMEOUT_MS) {
            imageModel.generateContent(
                content {
                    prioritizedRefs.forEach { (ref, bmp) ->
                        text("Reference [${ref.role.label}: ${ref.customLabel}]:")
                        image(bmp)
                    }
                    text(fullPrompt)
                }
            )
        }

        val imagePart = response.candidates.firstOrNull()
            ?.content?.parts?.filterIsInstance<ImagePart>()
            ?.firstOrNull()

        return imagePart?.image
            ?: throw IllegalStateException("No keyframe image was returned by Gemini Nano Banana 2.1.")
    }

    private fun splitScriptIntoSegments(script: String, segmentCount: Int): List<String> {
        if (segmentCount <= 1) return listOf(script)
        val paragraphs = script.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (paragraphs.size >= segmentCount) {
            val perBucket = ceil(paragraphs.size / segmentCount.toDouble()).toInt()
            val buckets = paragraphs.chunked(perBucket).map { it.joinToString("\n") }.toMutableList()
            while (buckets.size < segmentCount) {
                buckets.add(script)
            }
            return buckets.take(segmentCount)
        }
        val words = script.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= segmentCount * 4) {
            val perBucket = ceil(words.size / segmentCount.toDouble()).toInt()
            val buckets = words.chunked(perBucket).map { it.joinToString(" ") }.toMutableList()
            while (buckets.size < segmentCount) {
                buckets.add("Continue the story smoothly with emotional visual pacing from: $script")
            }
            return buckets.take(segmentCount)
        }
        return List(segmentCount) { idx ->
            "Part ${idx + 1} of $segmentCount of this story:\n$script"
        }
    }

    private fun decodeScaledBitmap(path: String, maxDim: Int): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        val sample = if (maxSide > maxDim) {
            Integer.highestOneBit(maxSide / maxDim).coerceAtLeast(1)
        } else 1
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, opts)
    }
}
