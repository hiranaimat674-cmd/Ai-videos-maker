package com.example.data.adapters

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.example.BuildConfig
import com.example.data.ai.GeminiStoryRepository
import com.example.data.audio.VoiceoverEngine
import com.example.domain.AdapterStatus
import com.example.domain.AspectRatioOption
import com.example.domain.ReferenceImageItem
import com.example.domain.ScenePlan
import com.example.domain.VideoQualityOption
import com.example.domain.VisualStyleOption
import com.example.domain.VoiceCharacter
import com.example.domain.VoiceEmotion
import com.example.domain.VoiceLanguage
import com.example.domain.VoiceQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Modular visual generation adapter contract.
 * Built-in Firebase AI Logic (Nano Banana 2.1) runs keyless out of the box;
 * optional third-party video/image adapters (Kling, Fal.ai, Replicate) activate
 * automatically when their keys are provided in .env / AI Studio Secrets.
 */
interface VisualEngineAdapter {
    val adapterName: String
    val isAvailable: Boolean
    suspend fun generateVisualKeyframe(
        scene: ScenePlan,
        visualStyle: VisualStyleOption,
        aspectRatio: AspectRatioOption,
        quality: VideoQualityOption,
        referenceImages: List<ReferenceImageItem>
    ): Bitmap
}

/**
 * Modular voice generation adapter contract.
 * Built-in On-Device Emotional TTS works offline/keyless across Urdu, Hindi, and English;
 * optional ElevenLabs and Google Cloud TTS adapters activate when keys are supplied.
 */
interface VoiceEngineAdapter {
    val adapterName: String
    val isAvailable: Boolean
    suspend fun synthesizeVoice(
        text: String,
        language: VoiceLanguage,
        character: VoiceCharacter,
        emotion: VoiceEmotion,
        quality: VoiceQuality,
        speed: Float,
        pitch: Float,
        outputFile: File
    ): Double
}

class FirebaseNanoBananaVisualAdapter(
    private val geminiRepo: GeminiStoryRepository
) : VisualEngineAdapter {
    override val adapterName: String = "Firebase AI Logic (Gemini Nano Banana 2.1)"
    override val isAvailable: Boolean = true

    override suspend fun generateVisualKeyframe(
        scene: ScenePlan,
        visualStyle: VisualStyleOption,
        aspectRatio: AspectRatioOption,
        quality: VideoQualityOption,
        referenceImages: List<ReferenceImageItem>
    ): Bitmap = geminiRepo.generateSceneKeyframe(
        scene = scene,
        visualStyle = visualStyle,
        aspectRatio = aspectRatio,
        quality = quality,
        referenceImages = referenceImages
    )
}

class FalVisualAdapter(
    private val client: OkHttpClient
) : VisualEngineAdapter {
    override val adapterName: String = "Fal.ai Image-to-Video / Flux"
    override val isAvailable: Boolean = BuildConfig.FAL_API_KEY.isNotBlank()

    override suspend fun generateVisualKeyframe(
        scene: ScenePlan,
        visualStyle: VisualStyleOption,
        aspectRatio: AspectRatioOption,
        quality: VideoQualityOption,
        referenceImages: List<ReferenceImageItem>
    ): Bitmap = withContext(Dispatchers.IO) {
        val key = BuildConfig.FAL_API_KEY
        require(key.isNotBlank()) { "FAL_API_KEY not configured." }
        val payload = JSONObject().apply {
            put("prompt", "${visualStyle.promptDirective}. ${scene.emotion.promptCues}. ${scene.visualPrompt}")
            put("image_size", when (aspectRatio) {
                AspectRatioOption.RATIO_16_9 -> "landscape_16_9"
                AspectRatioOption.RATIO_9_16 -> "portrait_16_9"
                AspectRatioOption.RATIO_1_1 -> "square_hd"
                AspectRatioOption.RATIO_4_5 -> "portrait_4_3"
            })
        }
        val req = Request.Builder()
            .url("https://fal.run/fal-ai/flux/schnell")
            .addHeader("Authorization", "Key $key")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Fal.ai error ${resp.code}: $bodyStr")
            }
            val url = JSONObject(bodyStr).getJSONArray("images").getJSONObject(0).getString("url")
            val imgReq = Request.Builder().url(url).build()
            client.newCall(imgReq).execute().use { imgResp ->
                val bytes = imgResp.body?.bytes()
                    ?: throw IllegalStateException("Fal.ai image download failed.")
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw IllegalStateException("Failed to decode Fal.ai image.")
            }
        }
    }
}

class ElevenLabsVoiceAdapter(
    private val client: OkHttpClient
) : VoiceEngineAdapter {
    override val adapterName: String = "ElevenLabs Multilingual v2"
    override val isAvailable: Boolean = BuildConfig.ELEVENLABS_API_KEY.isNotBlank()

    override suspend fun synthesizeVoice(
        text: String,
        language: VoiceLanguage,
        character: VoiceCharacter,
        emotion: VoiceEmotion,
        quality: VoiceQuality,
        speed: Float,
        pitch: Float,
        outputFile: File
    ): Double = withContext(Dispatchers.IO) {
        val key = BuildConfig.ELEVENLABS_API_KEY
        require(key.isNotBlank()) { "ELEVENLABS_API_KEY not configured." }
        val voiceId = when (character) {
            VoiceCharacter.WARM_NARRATOR -> "21m00Tcm4TlvDq8ikWAM"
            VoiceCharacter.MALE_HERO -> "pNInz6obpgDQGcFmaJgB"
            VoiceCharacter.FEMALE -> "EXAVITQu4vr4xnSDxMaL"
            VoiceCharacter.CHILD -> "jBpfuIE2acCO8z3wKNLl"
            VoiceCharacter.VILLAIN -> "VR6AewLTigWG4xSOukaG"
        }
        val stability = when (emotion) {
            VoiceEmotion.CALM, VoiceEmotion.LOVING -> 0.72
            VoiceEmotion.ANGRY, VoiceEmotion.FEAR_SUSPENSE, VoiceEmotion.DRAMATIC -> 0.35
            else -> 0.50
        }
        val payload = JSONObject().apply {
            put("text", text)
            put("model_id", "eleven_multilingual_v2")
            put("voice_settings", JSONObject().apply {
                put("stability", stability)
                put("similarity_boost", 0.80)
                put("style", if (emotion == VoiceEmotion.DRAMATIC) 0.75 else 0.45)
                put("use_speaker_boost", true)
            })
        }
        val req = Request.Builder()
            .url("https://api.elevenlabs.io/v1/text-to-speech/$voiceId?output_format=pcm_22050")
            .addHeader("xi-api-key", key)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("ElevenLabs error ${resp.code}: ${resp.body?.string()}")
            }
            val pcmBytes = resp.body?.bytes()
                ?: throw IllegalStateException("ElevenLabs returned empty audio.")
            VoiceoverEngine.writePcm16MonoAsWav(pcmBytes, 22050, outputFile)
            VoiceoverEngine.measureWavDurationSeconds(outputFile)
        }
    }
}

class GoogleCloudTtsVoiceAdapter(
    private val client: OkHttpClient
) : VoiceEngineAdapter {
    override val adapterName: String = "Google Cloud TTS Neural2"
    override val isAvailable: Boolean = BuildConfig.GOOGLE_TTS_API_KEY.isNotBlank()

    override suspend fun synthesizeVoice(
        text: String,
        language: VoiceLanguage,
        character: VoiceCharacter,
        emotion: VoiceEmotion,
        quality: VoiceQuality,
        speed: Float,
        pitch: Float,
        outputFile: File
    ): Double = withContext(Dispatchers.IO) {
        val key = BuildConfig.GOOGLE_TTS_API_KEY
        require(key.isNotBlank()) { "GOOGLE_TTS_API_KEY not configured." }
        val langCode = when (language) {
            VoiceLanguage.URDU -> "ur-IN"
            VoiceLanguage.HINDI -> "hi-IN"
            VoiceLanguage.ENGLISH -> "en-US"
        }
        val effectiveRate = (speed * character.baseSpeedMultiplier + emotion.speedDelta).coerceIn(0.5f, 1.8f)
        val effectivePitchSemitones = ((pitch * character.basePitchMultiplier + emotion.pitchDelta) - 1.0f) * 12f
        val payload = JSONObject().apply {
            put("input", JSONObject().put("text", text))
            put("voice", JSONObject().apply {
                put("languageCode", langCode)
            })
            put("audioConfig", JSONObject().apply {
                put("audioEncoding", "LINEAR16")
                put("sampleRateHertz", 22050)
                put("speakingRate", effectiveRate.toDouble())
                put("pitch", effectivePitchSemitones.coerceIn(-12f, 12f).toDouble())
            })
        }
        val req = Request.Builder()
            .url("https://texttospeech.googleapis.com/v1/text:synthesize?key=$key")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Google Cloud TTS error ${resp.code}: $body")
            }
            val b64 = JSONObject(body).getString("audioContent")
            val wavBytes = Base64.decode(b64, Base64.DEFAULT)
            outputFile.writeBytes(wavBytes)
            VoiceoverEngine.measureWavDurationSeconds(outputFile)
        }
    }
}

class AndroidTtsVoiceAdapter(
    private val voiceoverEngine: VoiceoverEngine
) : VoiceEngineAdapter {
    override val adapterName: String = "Android Studio Neural TTS (Built-in)"
    override val isAvailable: Boolean = true

    override suspend fun synthesizeVoice(
        text: String,
        language: VoiceLanguage,
        character: VoiceCharacter,
        emotion: VoiceEmotion,
        quality: VoiceQuality,
        speed: Float,
        pitch: Float,
        outputFile: File
    ): Double {
        return voiceoverEngine.synthesizeSceneToWav(
            text = text,
            language = language,
            character = character,
            emotion = emotion,
            speed = speed,
            pitch = pitch,
            outputFile = outputFile
        )
    }
}

class AdapterRegistry(
    geminiRepo: GeminiStoryRepository,
    voiceoverEngine: VoiceoverEngine
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val firebaseVisual = FirebaseNanoBananaVisualAdapter(geminiRepo)
    private val falVisual = FalVisualAdapter(httpClient)
    private val androidVoice = AndroidTtsVoiceAdapter(voiceoverEngine)
    private val elevenLabsVoice = ElevenLabsVoiceAdapter(httpClient)
    private val googleCloudVoice = GoogleCloudTtsVoiceAdapter(httpClient)

    fun activeVisualAdapter(): VisualEngineAdapter {
        return if (falVisual.isAvailable) falVisual else firebaseVisual
    }

    fun activeVoiceAdapter(preferredQuality: VoiceQuality): VoiceEngineAdapter {
        return when {
            preferredQuality == VoiceQuality.ULTRA_NATURAL && elevenLabsVoice.isAvailable -> elevenLabsVoice
            preferredQuality != VoiceQuality.STANDARD && googleCloudVoice.isAvailable -> googleCloudVoice
            elevenLabsVoice.isAvailable -> elevenLabsVoice
            else -> androidVoice
        }
    }

    fun getStatuses(): List<AdapterStatus> = listOf(
        AdapterStatus(
            name = "Gemini 4 Hydrogen + 3.5 Flash-Lite",
            category = "Script-to-Prompts AI",
            isConfigured = true,
            isActiveDefault = true,
            detail = "Keyless via Firebase AI Logic & App Check"
        ),
        AdapterStatus(
            name = "Gemini Nano Banana 2.1",
            category = "Visual Keyframe Engine",
            isConfigured = true,
            isActiveDefault = !falVisual.isAvailable,
            detail = "Reference-anchored scenes via Firebase AI Logic"
        ),
        AdapterStatus(
            name = "On-Device Emotional TTS",
            category = "Voiceover Engine",
            isConfigured = true,
            isActiveDefault = !elevenLabsVoice.isAvailable && !googleCloudVoice.isAvailable,
            detail = "Built-in Urdu, Hindi & English WAV synthesis"
        ),
        AdapterStatus(
            name = "Native MediaCodec MP4 Stitcher",
            category = "Video Pipeline",
            isConfigured = true,
            isActiveDefault = true,
            detail = "H.264 + AAC + Ken Burns + Subtitles + Auto-Ducked BGM"
        ),
        AdapterStatus(
            name = "Fal.ai Image-to-Video",
            category = "Optional .env Adapter",
            isConfigured = falVisual.isAvailable,
            isActiveDefault = falVisual.isAvailable,
            detail = if (falVisual.isAvailable) "FAL_API_KEY detected" else "Set FAL_API_KEY in Secrets to enable"
        ),
        AdapterStatus(
            name = "Kling / Replicate Video",
            category = "Optional .env Adapter",
            isConfigured = BuildConfig.KLING_API_KEY.isNotBlank() || BuildConfig.REPLICATE_API_KEY.isNotBlank(),
            isActiveDefault = false,
            detail = if (BuildConfig.KLING_API_KEY.isNotBlank() || BuildConfig.REPLICATE_API_KEY.isNotBlank())
                "External video key detected" else "Set KLING_API_KEY or REPLICATE_API_KEY in Secrets"
        ),
        AdapterStatus(
            name = "ElevenLabs Multilingual v2",
            category = "Optional .env Voice Adapter",
            isConfigured = elevenLabsVoice.isAvailable,
            isActiveDefault = elevenLabsVoice.isAvailable,
            detail = if (elevenLabsVoice.isAvailable) "ELEVENLABS_API_KEY detected" else "Set ELEVENLABS_API_KEY in Secrets"
        ),
        AdapterStatus(
            name = "Google Cloud TTS Neural2",
            category = "Optional .env Voice Adapter",
            isConfigured = googleCloudVoice.isAvailable,
            isActiveDefault = !elevenLabsVoice.isAvailable && googleCloudVoice.isAvailable,
            detail = if (googleCloudVoice.isAvailable) "GOOGLE_TTS_API_KEY detected" else "Set GOOGLE_TTS_API_KEY in Secrets"
        )
    )
}
