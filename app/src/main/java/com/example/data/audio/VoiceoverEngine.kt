package com.example.data.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.domain.VoiceCharacter
import com.example.domain.VoiceEmotion
import com.example.domain.VoiceLanguage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.max

private const val TAG = "VoiceoverEngine"

class VoiceoverEngine(context: Context) {
    private val appContext = context.applicationContext
    private val initDeferred = CompletableDeferred<Boolean>()
    private val ttsMutex = Mutex()
    private val pendingUtterances = mutableMapOf<String, CompletableDeferred<Boolean>>()

    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(appContext) { status ->
            val ok = status == TextToSpeech.SUCCESS
            if (!ok) {
                Log.w(TAG, "TextToSpeech init returned status=$status")
            }
            initDeferred.complete(ok)
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { pendingUtterances.remove(it)?.complete(true) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { pendingUtterances.remove(it)?.complete(false) }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    Log.w(TAG, "TTS utterance error id=$utteranceId code=$errorCode")
                    utteranceId?.let { pendingUtterances.remove(it)?.complete(false) }
                }
            })
        }
    }

    private suspend fun ensureInitialized(): Boolean {
        return withTimeoutOrNull(8_000L) { initDeferred.await() } ?: false
    }

    private fun configureTtsParams(
        engine: TextToSpeech,
        language: VoiceLanguage,
        character: VoiceCharacter,
        emotion: VoiceEmotion,
        speed: Float,
        pitch: Float
    ) {
        val targetLocale = Locale.forLanguageTag(language.localeTag)
        val availability = engine.setLanguage(targetLocale)
        if (availability == TextToSpeech.LANG_MISSING_DATA ||
            availability == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            if (language == VoiceLanguage.URDU) {
                // Hindi/Urdu share closely compatible prosody fallback when Urdu pack isn't installed
                val hiRes = engine.setLanguage(Locale.forLanguageTag("hi-IN"))
                if (hiRes == TextToSpeech.LANG_MISSING_DATA || hiRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.US)
                }
            } else {
                engine.setLanguage(Locale.US)
            }
        }

        val finalPitch = (pitch * character.basePitchMultiplier + emotion.pitchDelta)
            .coerceIn(0.55f, 1.75f)
        val finalSpeed = (speed * character.baseSpeedMultiplier + emotion.speedDelta)
            .coerceIn(0.55f, 1.75f)

        engine.setPitch(finalPitch)
        engine.setSpeechRate(finalSpeed)
    }

    suspend fun previewVoice(
        text: String,
        language: VoiceLanguage,
        character: VoiceCharacter,
        emotion: VoiceEmotion,
        speed: Float,
        pitch: Float
    ): Boolean = ttsMutex.withLock {
        val ok = ensureInitialized()
        val engine = tts ?: return@withLock false
        if (!ok) return@withLock false

        configureTtsParams(engine, language, character, emotion, speed, pitch)
        val utteranceId = "preview_${UUID.randomUUID()}"
        val done = CompletableDeferred<Boolean>()
        pendingUtterances[utteranceId] = done

        val line = text.trim().ifBlank { language.sampleLine }
        val res = engine.speak(line, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId)
        if (res != TextToSpeech.SUCCESS) {
            pendingUtterances.remove(utteranceId)
            return@withLock false
        }
        return@withLock withTimeoutOrNull(20_000L) { done.await() } ?: true
    }

    fun stopPreview() {
        tts?.stop()
    }

    suspend fun synthesizeSceneToWav(
        text: String,
        language: VoiceLanguage,
        character: VoiceCharacter,
        emotion: VoiceEmotion,
        speed: Float,
        pitch: Float,
        outputFile: File
    ): Double = ttsMutex.withLock {
        val cleanText = text.trim().ifBlank { "..." }
        outputFile.parentFile?.mkdirs()

        val initialized = ensureInitialized()
        val engine = tts
        if (initialized && engine != null) {
            configureTtsParams(engine, language, character, emotion, speed, pitch)
            val utteranceId = "scene_${UUID.randomUUID()}"
            val done = CompletableDeferred<Boolean>()
            pendingUtterances[utteranceId] = done

            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            val result = engine.synthesizeToFile(cleanText, params, outputFile, utteranceId)
            if (result == TextToSpeech.SUCCESS) {
                val success = withTimeoutOrNull(30_000L) { done.await() } ?: false
                if (success && outputFile.exists() && outputFile.length() > 44L) {
                    val dur = measureWavDurationSeconds(outputFile)
                    if (dur > 0.2) return@withLock dur
                }
            } else {
                pendingUtterances.remove(utteranceId)
            }
        }

        // Fallback if device/emulator lacks TTS audio synthesis backend: write a clean timed silent WAV
        val estimatedSeconds = estimateSpeechDurationSec(cleanText, speed)
        withContext(Dispatchers.IO) {
            val sampleCount = (22050 * estimatedSeconds).toInt().coerceAtLeast(22050)
            val silentPcm = ByteArray(sampleCount * 2)
            writePcm16MonoAsWav(silentPcm, 22050, outputFile)
        }
        return@withLock estimatedSeconds
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    companion object {
        fun estimateSpeechDurationSec(text: String, speed: Float): Double {
            val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.size
            val wordsPerSec = 2.35 * speed.coerceIn(0.6f, 1.6f)
            return max(3.5, words / wordsPerSec).coerceAtMost(16.0)
        }

        fun writePcm16MonoAsWav(pcm16: ByteArray, sampleRate: Int, outFile: File) {
            outFile.parentFile?.mkdirs()
            val channels = 1
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val blockAlign = channels * bitsPerSample / 8
            val dataSize = pcm16.size
            val chunkSize = 36 + dataSize

            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(chunkSize)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM fmt chunk size
                putShort(1.toShort()) // PCM format
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(bitsPerSample.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataSize)
            }

            FileOutputStream(outFile).use { fos ->
                fos.write(header.array())
                fos.write(pcm16)
            }
        }

        fun measureWavDurationSeconds(wavFile: File): Double {
            if (!wavFile.exists() || wavFile.length() < 44L) return 5.0
            return try {
                RandomAccessFile(wavFile, "r").use { raf ->
                    val hdr = ByteArray(44)
                    raf.readFully(hdr)
                    val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                    val channels = bb.getShort(22).toInt().coerceAtLeast(1)
                    val sampleRate = bb.getInt(24).coerceAtLeast(8000)
                    val bitsPerSample = bb.getShort(34).toInt().coerceAtLeast(8)
                    val bytesPerSecond = sampleRate * channels * (bitsPerSample / 8)
                    val dataBytes = (wavFile.length() - 44L).coerceAtLeast(0L)
                    if (bytesPerSecond <= 0) 5.0 else dataBytes.toDouble() / bytesPerSecond.toDouble()
                }
            } catch (_: Exception) {
                5.0
            }
        }

        /**
         * Reads a WAV file and resamples/downmixes it cleanly to mono 16-bit PCM at [targetRate].
         */
        fun readWavAsPcm16Mono(wavFile: File, targetRate: Int): ShortArray {
            if (!wavFile.exists() || wavFile.length() < 44L) return ShortArray(0)
            return try {
                val all = wavFile.readBytes()
                if (all.size < 44) return ShortArray(0)
                val bb = ByteBuffer.wrap(all, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
                val channels = bb.getShort(22).toInt().coerceIn(1, 2)
                val sampleRate = bb.getInt(24).coerceIn(8000, 96000)
                val bitsPerSample = bb.getShort(34).toInt()

                // Locate "data" chunk robustly (some TTS engines add extra chunks)
                var dataOffset = 12
                var dataSize = all.size - 44
                while (dataOffset + 8 <= all.size) {
                    val chunkId = String(all, dataOffset, 4, Charsets.US_ASCII)
                    val chunkLen = ByteBuffer.wrap(all, dataOffset + 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN).int
                    if (chunkId == "data") {
                        dataOffset += 8
                        dataSize = chunkLen.coerceAtMost(all.size - dataOffset).coerceAtLeast(0)
                        break
                    }
                    dataOffset += 8 + chunkLen.coerceAtLeast(0)
                }

                val sampleBytes = if (bitsPerSample == 8) 1 else 2
                val frameBytes = sampleBytes * channels
                val totalFrames = if (frameBytes > 0) dataSize / frameBytes else 0
                if (totalFrames <= 0) return ShortArray(0)

                val monoSrc = ShortArray(totalFrames)
                val pcmBb = ByteBuffer.wrap(all, dataOffset, totalFrames * frameBytes)
                    .order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until totalFrames) {
                    var sum = 0
                    for (c in 0 until channels) {
                        val s = if (bitsPerSample == 8) {
                            ((pcmBb.get().toInt() and 0xFF) - 128) shl 8
                        } else {
                            pcmBb.short.toInt()
                        }
                        sum += s
                    }
                    monoSrc[i] = (sum / channels).toShort()
                }

                if (sampleRate == targetRate) return monoSrc
                val outLen = ((totalFrames.toLong() * targetRate) / sampleRate).toInt().coerceAtLeast(1)
                val out = ShortArray(outLen)
                val ratio = sampleRate.toDouble() / targetRate.toDouble()
                for (i in 0 until outLen) {
                    val srcPos = i * ratio
                    val idx0 = srcPos.toInt().coerceIn(0, monoSrc.size - 1)
                    val idx1 = (idx0 + 1).coerceIn(0, monoSrc.size - 1)
                    val frac = srcPos - idx0
                    out[i] = (monoSrc[idx0] * (1.0 - frac) + monoSrc[idx1] * frac).toInt().toShort()
                }
                out
            } catch (e: Exception) {
                Log.w(TAG, "Failed reading WAV ${wavFile.name}", e)
                ShortArray(0)
            }
        }
    }
}
