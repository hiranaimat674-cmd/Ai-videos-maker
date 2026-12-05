package com.example.data.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.example.data.audio.VoiceoverEngine
import com.example.domain.RenderMode
import com.example.domain.ScenePlan
import com.example.domain.StoryProject
import com.example.domain.VideoEmotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val TAG = "Mp4VideoStitcher"
private const val AUDIO_SAMPLE_RATE = 44100
private const val AUDIO_CHANNEL_COUNT = 1
private const val AUDIO_BITRATE = 128_000

class Mp4VideoStitcher(private val context: Context) {

    /**
     * Stitches all ready scenes, emotional voiceovers, optional subtitles, and auto-ducked
     * ambient background music into one seamless .mp4 file using Android MediaCodec + MediaMuxer.
     */
    suspend fun stitchProjectToMp4(
        project: StoryProject,
        scenes: List<ScenePlan>,
        outputFile: File,
        onProgress: (Float, String) -> Unit
    ): Double = withContext(Dispatchers.Default) {
        val readyScenes = scenes.filter { it.keyframeImagePath != null && File(it.keyframeImagePath).exists() }
        require(readyScenes.isNotEmpty()) { "No rendered scene keyframes available to stitch." }

        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val (width, height) = project.aspectRatio.outputDimensions(project.videoQuality)
        val fps = project.videoQuality.fps
        val bitrate = project.videoQuality.bitrateBps

        // Pre-compute exact scene audio tracks and durations
        val sceneAudioSamples = readyScenes.map { scene ->
            val wavFile = scene.voiceWavPath?.let { File(it) }
            val pcm = if (wavFile != null && wavFile.exists()) {
                VoiceoverEngine.readWavAsPcm16Mono(wavFile, AUDIO_SAMPLE_RATE)
            } else {
                ShortArray(0)
            }
            val durSec = if (pcm.isNotEmpty()) {
                (pcm.size.toDouble() / AUDIO_SAMPLE_RATE.toDouble()).coerceIn(2.5, 18.0)
            } else {
                scene.effectiveDurationSec
            }
            scene to (pcm to durSec)
        }

        val totalDurationSec = sceneAudioSamples.sumOf { it.second.second }

        val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }

        val audioFormat = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            AUDIO_SAMPLE_RATE,
            AUDIO_CHANNEL_COUNT
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null

        try {
            videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = videoEncoder.createInputSurface()
            videoEncoder.start()

            audioEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            audioEncoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val videoBufferInfo = MediaCodec.BufferInfo()
            val audioBufferInfo = MediaCodec.BufferInfo()
            var videoTrackIndex = -1
            var audioTrackIndex = -1
            var muxerStarted = false

            fun tryStartMuxer() {
                if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
                    muxer.start()
                    muxerStarted = true
                }
            }

            fun drainEncoder(
                encoder: MediaCodec,
                bufferInfo: MediaCodec.BufferInfo,
                isVideo: Boolean,
                endOfStream: Boolean
            ): Boolean {
                var sawEos = false
                while (true) {
                    val outIdx = encoder.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFormat = encoder.outputFormat
                            if (isVideo) {
                                videoTrackIndex = muxer.addTrack(newFormat)
                            } else {
                                audioTrackIndex = muxer.addTrack(newFormat)
                            }
                            tryStartMuxer()
                        }
                        outIdx >= 0 -> {
                            val encodedData = encoder.getOutputBuffer(outIdx)
                            if (encodedData != null && bufferInfo.size > 0 &&
                                (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                muxerStarted
                            ) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                val track = if (isVideo) videoTrackIndex else audioTrackIndex
                                muxer.writeSampleData(track, encodedData, bufferInfo)
                            }
                            val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            encoder.releaseOutputBuffer(outIdx, false)
                            if (isEos) {
                                sawEos = true
                                break
                            }
                        }
                    }
                }
                return sawEos
            }

            // First, pump a tiny silent/initial video + audio buffer until both track formats are added
            // so muxerStarted becomes true before writing samples.
            val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (height * 0.036f).coerceIn(22f, 48f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setShadowLayer(4f, 0f, 2f, Color.argb(200, 0, 0, 0))
            }
            val subtitleBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, 14, 16, 22)
            }
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            // Queue all video frames sequentially while interleaving audio chunks
            val totalVideoFrames = max(1, (totalDurationSec * fps).toInt())
            var currentFrameIndex = 0
            var audioSampleCursor = 0L
            val totalAudioSamples = (totalDurationSec * AUDIO_SAMPLE_RATE).toLong()

            // Flatten voice PCM timeline with auto-ducked background music
            val voiceTimeline = ShortArray(totalAudioSamples.toInt())
            var writePos = 0
            for ((_, pair) in sceneAudioSamples) {
                val (pcm, dur) = pair
                val targetSamples = (dur * AUDIO_SAMPLE_RATE).toInt()
                val copyLen = min(pcm.size, min(targetSamples, voiceTimeline.size - writePos))
                if (copyLen > 0) {
                    System.arraycopy(pcm, 0, voiceTimeline, writePos, copyLen)
                }
                writePos += min(targetSamples, voiceTimeline.size - writePos)
            }

            var audioFeedSamplePos = 0
            var audioEosSent = false
            val samplesPerChunk = 1024

            fun feedAudioChunk(forceFlush: Boolean) {
                if (audioEosSent) return
                while (true) {
                    val inIdx = audioEncoder.dequeueInputBuffer(0L)
                    if (inIdx < 0) break
                    val inBuf = audioEncoder.getInputBuffer(inIdx) ?: break
                    inBuf.clear()

                    if (audioFeedSamplePos >= voiceTimeline.size) {
                        audioEncoder.queueInputBuffer(
                            inIdx,
                            0,
                            0,
                            (audioFeedSamplePos * 1_000_000L) / AUDIO_SAMPLE_RATE,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        audioEosSent = true
                        break
                    }

                    val count = min(samplesPerChunk, voiceTimeline.size - audioFeedSamplePos)
                    val ptsUs = (audioFeedSamplePos.toLong() * 1_000_000L) / AUDIO_SAMPLE_RATE
                    for (i in 0 until count) {
                        val globalIdx = audioFeedSamplePos + i
                        val voiceSample = voiceTimeline[globalIdx].toFloat()
                        val mixed = if (project.backgroundMusicEnabled) {
                            val bgm = synthesizeAmbientPadSample(globalIdx, AUDIO_SAMPLE_RATE)
                            val voiceActive = abs(voiceSample) > 280f
                            val duckGain = if (voiceActive) 0.11f else 0.32f
                            (voiceSample * 0.94f + bgm * duckGain).coerceIn(-32767f, 32767f).toInt().toShort()
                        } else {
                            voiceSample.toInt().toShort()
                        }
                        inBuf.putShort(mixed)
                    }
                    audioEncoder.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                    audioFeedSamplePos += count
                    if (!forceFlush) break
                }
            }

            for ((sceneIdx, entry) in sceneAudioSamples.withIndex()) {
                coroutineContext.ensureActive()
                val (scene, pair) = entry
                val sceneDur = pair.second
                val sceneFrames = max(1, (sceneDur * fps).toInt())

                val keyframeBitmap = decodeFitBitmap(scene.keyframeImagePath!!, width, height)
                onProgress(
                    (sceneIdx.toFloat() / sceneAudioSamples.size.toFloat()).coerceIn(0f, 0.95f),
                    "Rendering Scene ${scene.sceneNumber} of ${sceneAudioSamples.size} (${width}x$height)"
                )

                for (f in 0 until sceneFrames) {
                    coroutineContext.ensureActive()
                    val t = if (sceneFrames <= 1) 0f else f.toFloat() / (sceneFrames - 1).toFloat()

                    val canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        inputSurface.lockHardwareCanvas()
                    } else {
                        inputSurface.lockCanvas(null)
                    }

                    try {
                        drawSceneFrame(
                            canvas = canvas,
                            width = width,
                            height = height,
                            bitmap = keyframeBitmap,
                            scene = scene,
                            progress = t,
                            subtitlesEnabled = project.subtitlesEnabled,
                            bitmapPaint = bitmapPaint,
                            subtitlePaint = subtitlePaint,
                            subtitleBoxPaint = subtitleBoxPaint
                        )
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }

                    // Drain encoders & interleave audio so muxer initializes immediately
                    feedAudioChunk(forceFlush = false)
                    drainEncoder(videoEncoder, videoBufferInfo, isVideo = true, endOfStream = false)
                    drainEncoder(audioEncoder, audioBufferInfo, isVideo = false, endOfStream = false)

                    currentFrameIndex++
                    audioSampleCursor = (currentFrameIndex.toLong() * AUDIO_SAMPLE_RATE) / fps
                }

                keyframeBitmap.recycle()
            }

            // Signal video EOS and flush remaining audio
            videoEncoder.signalEndOfInputStream()
            while (!audioEosSent) {
                feedAudioChunk(forceFlush = true)
                drainEncoder(audioEncoder, audioBufferInfo, isVideo = false, endOfStream = false)
            }

            onProgress(0.97f, "Finalizing MP4 container...")
            var videoDone = false
            var audioDone = false
            var safetyCycles = 0
            while ((!videoDone || !audioDone) && safetyCycles < 400) {
                if (!videoDone) {
                    videoDone = drainEncoder(videoEncoder, videoBufferInfo, isVideo = true, endOfStream = true)
                }
                if (!audioDone) {
                    audioDone = drainEncoder(audioEncoder, audioBufferInfo, isVideo = false, endOfStream = true)
                }
                safetyCycles++
            }

            onProgress(1.0f, "Export complete!")
            totalDurationSec
        } finally {
            runCatching { videoEncoder.stop(); videoEncoder.release() }
            runCatching { audioEncoder.stop(); audioEncoder.release() }
            runCatching { muxer?.stop(); muxer?.release() }
        }
    }

    private fun drawSceneFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        bitmap: Bitmap,
        scene: ScenePlan,
        progress: Float,
        subtitlesEnabled: Boolean,
        bitmapPaint: Paint,
        subtitlePaint: TextPaint,
        subtitleBoxPaint: Paint
    ) {
        canvas.drawColor(Color.rgb(12, 14, 20))

        // Aspect-preserving Ken Burns camera motion with ZERO awkward cropping/stretching
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val fitScale = min(width / bw, height / bh)

        val isAction = scene.renderMode == RenderMode.ACTION_LIP_SYNC
        val zoomRange = if (isAction) 0.08f else 0.06f
        val baseScale = fitScale * (1.0f + zoomRange * progress)
        val swayX = if (isAction) sin(progress * PI.toFloat() * 2f) * width * 0.008f else (progress - 0.5f) * width * 0.025f
        val swayY = if (scene.emotion == VideoEmotion.HEROIC) (0.5f - progress) * height * 0.015f else 0f

        val drawnW = bw * baseScale
        val drawnH = bh * baseScale
        val tx = (width - drawnW) / 2f + swayX
        val ty = (height - drawnH) / 2f + swayY

        val matrix = Matrix().apply {
            postScale(baseScale, baseScale)
            postTranslate(tx, ty)
        }
        canvas.drawBitmap(bitmap, matrix, bitmapPaint)

        // Subtle emotional lighting grade at edges
        val tintColor = when (scene.emotion) {
            VideoEmotion.HAPPY, VideoEmotion.EXCITED -> Color.argb(26, 251, 191, 36)
            VideoEmotion.SAD, VideoEmotion.EMOTIONAL_CRYING -> Color.argb(34, 59, 130, 246)
            VideoEmotion.ANGRY -> Color.argb(34, 239, 68, 68)
            VideoEmotion.SCARED_SUSPENSE -> Color.argb(56, 15, 23, 42)
            VideoEmotion.HEROIC -> Color.argb(24, 245, 158, 11)
        }
        val gradPaint = Paint().apply {
            shader = LinearGradient(
                0f,
                0f,
                0f,
                height.toFloat(),
                intArrayOf(tintColor, Color.TRANSPARENT, Color.argb(110, 8, 10, 14)),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), gradPaint)

        // Smooth fade-in/fade-out at scene boundaries
        val fadeAlpha = when {
            progress < 0.08f -> ((1f - progress / 0.08f) * 180).toInt()
            progress > 0.92f -> (((progress - 0.92f) / 0.08f) * 180).toInt()
            else -> 0
        }.coerceIn(0, 220)
        if (fadeAlpha > 0) {
            canvas.drawColor(Color.argb(fadeAlpha, 10, 12, 18))
        }

        // Crisp auto-generated subtitles in safe bottom zone (supports Urdu RTL, Hindi, English)
        if (subtitlesEnabled && scene.dialogueOrNarration.isNotBlank()) {
            val maxTextW = (width * 0.84f).toInt().coerceAtLeast(160)
            val layout = StaticLayout.Builder.obtain(
                scene.dialogueOrNarration,
                0,
                scene.dialogueOrNarration.length,
                subtitlePaint,
                maxTextW
            )
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(3)
                .build()

            val padX = width * 0.03f
            val padY = height * 0.014f
            val boxW = maxTextW + padX * 2
            val boxH = layout.height + padY * 2
            val boxLeft = (width - boxW) / 2f
            val boxBottom = height - height * 0.055f
            val boxTop = boxBottom - boxH

            canvas.drawRoundRect(
                RectF(boxLeft, boxTop, boxLeft + boxW, boxBottom),
                18f,
                18f,
                subtitleBoxPaint
            )
            canvas.save()
            canvas.translate((width - maxTextW) / 2f, boxTop + padY)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun synthesizeAmbientPadSample(sampleIndex: Int, sampleRate: Int): Float {
        val t = sampleIndex.toDouble() / sampleRate.toDouble()
        // Soft cinematic chord progression shifting every 8 seconds (D minor -> Bb -> F -> C)
        val chordIdx = ((t / 8.0).toInt()) % 4
        val freqs = when (chordIdx) {
            0 -> doubleArrayOf(146.83, 220.00, 261.63) // Dm7
            1 -> doubleArrayOf(116.54, 174.61, 220.00) // Bbmaj7
            2 -> doubleArrayOf(174.61, 220.00, 261.63) // F
            else -> doubleArrayOf(130.81, 196.00, 246.94) // Cmaj7
        }
        val env = 0.75 + 0.25 * sin(2.0 * PI * 0.125 * t)
        var sum = 0.0
        for (f in freqs) {
            sum += sin(2.0 * PI * f * t)
        }
        return ((sum / freqs.size) * env * 2200.0).toFloat()
    }

    private fun decodeFitBitmap(path: String, targetW: Int, targetH: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val scale = max(1, min(bounds.outWidth / targetW, bounds.outHeight / targetH))
        val opts = BitmapFactory.Options().apply { inSampleSize = scale }
        return BitmapFactory.decodeFile(path, opts)
            ?: Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
    }

    suspend fun saveMp4ToDownloads(sourceFile: File, title: String): Uri? = withContext(Dispatchers.IO) {
        if (!sourceFile.exists()) return@withContext null
        val safeTitle = title.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "StoryStudio_Video" }
        val fileName = "${safeTitle}_${System.currentTimeMillis()}.mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/StoryStudioAI")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return@withContext uri
        } else {
            val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val appDir = File(moviesDir, "StoryStudioAI").apply { mkdirs() }
            val dest = File(appDir, fileName)
            sourceFile.copyTo(dest, overwrite = true)
            return@withContext Uri.fromFile(dest)
        }
    }
}
