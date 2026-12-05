package com.example.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.adapters.AdapterRegistry
import com.example.data.ai.GeminiStoryRepository
import com.example.data.audio.VoiceoverEngine
import com.example.data.local.StoryDatabase
import com.example.data.local.StoryProjectRepository
import com.example.data.video.Mp4VideoStitcher
import com.example.domain.AdapterStatus
import com.example.domain.AspectRatioOption
import com.example.domain.QueuePhase
import com.example.domain.ReferenceImageItem
import com.example.domain.ReferenceRole
import com.example.domain.RenderJobProgress
import com.example.domain.RenderMode
import com.example.domain.ScenePlan
import com.example.domain.SceneStatus
import com.example.domain.StoryProject
import com.example.domain.TargetDurationOption
import com.example.domain.VideoEmotion
import com.example.domain.VideoQualityOption
import com.example.domain.VisualStyleOption
import com.example.domain.VoiceCharacter
import com.example.domain.VoiceEmotion
import com.example.domain.VoiceLanguage
import com.example.domain.VoiceQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private val Context.studioPrefs by preferencesDataStore(name = "story_studio_prefs")
private val KEY_DARK_THEME = booleanPreferencesKey("dark_studio_theme")
private const val TAG = "StoryStudioViewModel"

sealed interface PromptGenState {
    data object Idle : PromptGenState
    data class Generating(val statusText: String) : PromptGenState
    data class Success(val sceneCount: Int) : PromptGenState
    data class Error(val message: String) : PromptGenState
}

class StoryStudioViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val db = StoryDatabase.getInstance(appContext)
    private val projectRepo = StoryProjectRepository(db.projectDao())
    private val geminiRepo = GeminiStoryRepository()
    private val voiceEngine = VoiceoverEngine(appContext)
    private val adapterRegistry = AdapterRegistry(geminiRepo, voiceEngine)
    private val mp4Stitcher = Mp4VideoStitcher(appContext)

    val isDarkTheme: StateFlow<Boolean> = appContext.studioPrefs.data
        .map { prefs -> prefs[KEY_DARK_THEME] ?: true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    private val _project = MutableStateFlow(StoryProject())
    val project: StateFlow<StoryProject> = _project.asStateFlow()

    private val _promptGenState = MutableStateFlow<PromptGenState>(PromptGenState.Idle)
    val promptGenState: StateFlow<PromptGenState> = _promptGenState.asStateFlow()

    private val _queueProgress = MutableStateFlow(RenderJobProgress())
    val queueProgress: StateFlow<RenderJobProgress> = _queueProgress.asStateFlow()

    private val _isPreviewingVoice = MutableStateFlow(false)
    val isPreviewingVoice: StateFlow<Boolean> = _isPreviewingVoice.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private var activeRenderJob: Job? = null

    init {
        viewModelScope.launch {
            val loaded = projectRepo.loadActiveProject()
            // Reset transient in-progress states if app restarted mid-render
            val sanitized = loaded.copy(
                scenes = loaded.scenes.map { s ->
                    if (s.status == SceneStatus.GENERATING_VOICE || s.status == SceneStatus.GENERATING_VISUAL) {
                        s.copy(status = SceneStatus.PENDING)
                    } else s
                }
            )
            _project.value = sanitized
        }
    }

    fun toggleDarkTheme() {
        viewModelScope.launch {
            val next = !isDarkTheme.value
            appContext.studioPrefs.edit { it[KEY_DARK_THEME] = next }
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun getAdapterStatuses(): List<AdapterStatus> = adapterRegistry.getStatuses()

    private fun updateProject(transform: (StoryProject) -> StoryProject) {
        _project.update(transform)
        val snapshot = _project.value
        viewModelScope.launch(Dispatchers.IO) {
            projectRepo.saveProject(snapshot)
        }
    }

    fun addReferenceImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val current = _project.value.referenceImages
            val remainingSlots = (5 - current.size).coerceAtLeast(0)
            if (remainingSlots == 0) {
                _toastMessage.value = "Maximum 5 reference images reached."
                return@launch
            }
            val refDir = File(appContext.filesDir, "references").apply { mkdirs() }
            val newItems = mutableListOf<ReferenceImageItem>()
            uris.take(remainingSlots).forEachIndexed { idx, uri ->
                val targetFile = File(refDir, "ref_${System.currentTimeMillis()}_$idx.jpg")
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(targetFile).use { output -> input.copyTo(output) }
                    }
                    if (targetFile.exists() && targetFile.length() > 0L) {
                        val defaultRole = ReferenceRole.entries[
                            (current.size + newItems.size).coerceAtMost(ReferenceRole.entries.lastIndex)
                        ]
                        newItems.add(
                            ReferenceImageItem(
                                id = UUID.randomUUID().toString(),
                                localPath = targetFile.absolutePath,
                                role = defaultRole,
                                customLabel = defaultRole.label
                            )
                        )
                    }
                }.onFailure { e ->
                    Log.e(TAG, "Failed copying reference image", e)
                }
            }
            if (newItems.isNotEmpty()) {
                updateProject { it.copy(referenceImages = it.referenceImages + newItems) }
            }
        }
    }

    fun updateReferenceRole(id: String, role: ReferenceRole) {
        updateProject { p ->
            p.copy(
                referenceImages = p.referenceImages.map { item ->
                    if (item.id == id) item.copy(role = role, customLabel = role.label) else item
                }
            )
        }
    }

    fun removeReferenceImage(id: String) {
        updateProject { p ->
            p.copy(referenceImages = p.referenceImages.filterNot { it.id == id })
        }
    }

    fun updateScriptText(text: String) {
        updateProject { it.copy(scriptText = text) }
    }

    fun applySampleScript(language: VoiceLanguage) {
        val sample = when (language) {
            VoiceLanguage.URDU ->
                "رات کے سناٹے میں چھوٹا آریان پرانے مینار کی طرف بڑھا۔ آسمان پر ستارے چمک رہے تھے اور ہوا میں ایک پرانا راز چھپا تھا۔ اچانک روشنی کا ایک سنہرا دروازہ کھلا اور ایک خوبصورت جادوئی پرندہ باہر آیا۔ آریان نے ہمت سے قدم آگے بڑھایا اور اپنے خوابوں کے سفر کا آغاز کیا۔"
            VoiceLanguage.HINDI ->
                "चाँदनी रात में नन्हा आरव पुराने पहाड़ी किले की ओर बढ़ा। हवा में एक अनकहा रहस्य तैर रहा था और जंगल में सुनहरी रोशनी चमक रही थी। अचानक उसके सामने एक जादुई द्वार खुला, जहाँ से एक चमकता हुआ संरक्षक पक्षी प्रकट हुआ। आरव ने साहस के साथ अपने जीवन के सबसे बड़े सफ़र की शुरुआत की।"
            VoiceLanguage.ENGLISH ->
                "Under a silver twilight sky, young Leo stepped onto the ancient moss-covered bridge carrying only a glowing compass. Mist curled around the towering cliffs as a hidden golden archway shimmered to life ahead of him. A loyal winged guardian descended from the clouds, warning him of the shadow keeper waiting beyond the ridge. Taking a deep breath, Leo raised his lantern and began the greatest journey of his life."
        }
        updateProject { it.copy(scriptText = sample, voiceLanguage = language) }
    }

    fun updateTargetDuration(option: TargetDurationOption) {
        updateProject { it.copy(targetDuration = option) }
    }

    fun updateAspectRatio(option: AspectRatioOption) {
        updateProject { it.copy(aspectRatio = option) }
    }

    fun updateVideoQuality(option: VideoQualityOption) {
        updateProject { it.copy(videoQuality = option) }
    }

    fun updateVisualStyle(option: VisualStyleOption) {
        updateProject { it.copy(visualStyle = option) }
    }

    fun updateDefaultEmotion(emotion: VideoEmotion) {
        updateProject { it.copy(defaultVideoEmotion = emotion) }
    }

    fun updateVoiceLanguage(language: VoiceLanguage) {
        updateProject { it.copy(voiceLanguage = language) }
    }

    fun updateVoiceCharacter(character: VoiceCharacter) {
        updateProject { it.copy(voiceCharacter = character) }
    }

    fun updateVoiceQuality(quality: VoiceQuality) {
        updateProject { it.copy(voiceQuality = quality) }
    }

    fun updateVoiceEmotion(emotion: VoiceEmotion) {
        updateProject { it.copy(voiceEmotion = emotion) }
    }

    fun updateVoiceSpeed(speed: Float) {
        updateProject { it.copy(voiceSpeed = speed) }
    }

    fun updateVoicePitch(pitch: Float) {
        updateProject { it.copy(voicePitch = pitch) }
    }

    fun toggleSubtitles(enabled: Boolean) {
        updateProject { it.copy(subtitlesEnabled = enabled) }
    }

    fun toggleBackgroundMusic(enabled: Boolean) {
        updateProject { it.copy(backgroundMusicEnabled = enabled) }
    }

    fun toggleHybridEngine(enabled: Boolean) {
        updateProject { it.copy(hybridEngineEnabled = enabled) }
    }

    fun previewVoice() {
        if (_isPreviewingVoice.value) {
            voiceEngine.stopPreview()
            _isPreviewingVoice.value = false
            return
        }
        val p = _project.value
        val sampleText = p.scenes.firstOrNull()?.dialogueOrNarration
            ?.takeIf { it.isNotBlank() }
            ?: p.scriptText.trim().take(160).takeIf { it.isNotBlank() }
            ?: p.voiceLanguage.sampleLine

        viewModelScope.launch {
            _isPreviewingVoice.value = true
            try {
                val ok = voiceEngine.previewVoice(
                    text = sampleText,
                    language = p.voiceLanguage,
                    character = p.voiceCharacter,
                    emotion = p.voiceEmotion,
                    speed = p.voiceSpeed,
                    pitch = p.voicePitch
                )
                if (!ok) {
                    _toastMessage.value = "TTS voice preview unavailable on this device."
                }
            } finally {
                _isPreviewingVoice.value = false
            }
        }
    }

    fun clearScenePrompts() {
        activeRenderJob?.cancel()
        _promptGenState.value = PromptGenState.Idle
        _queueProgress.value = RenderJobProgress()
        updateProject { it.copy(scenes = emptyList(), exportedMp4Path = null) }
        _toastMessage.value = "Scene prompts cleared."
    }

    fun autoScriptToPrompts(onReady: (() -> Unit)? = null) {
        val p = _project.value
        if (p.scriptText.isBlank()) {
            _promptGenState.value = PromptGenState.Error("Please write or paste a script first.")
            return
        }
        viewModelScope.launch {
            _promptGenState.value = PromptGenState.Generating("Analyzing script & reference characters...")
            try {
                val (title, scenes) = geminiRepo.generateSceneBreakdown(p) { progressLabel ->
                    _promptGenState.value = PromptGenState.Generating(progressLabel)
                }
                updateProject { current ->
                    current.copy(
                        title = title,
                        scenes = scenes,
                        exportedMp4Path = null
                    )
                }
                _promptGenState.value = PromptGenState.Success(scenes.size)
                onReady?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Auto Script-to-Prompts failed", e)
                _promptGenState.value = PromptGenState.Error(
                    e.localizedMessage ?: "Failed to generate scene prompts."
                )
            }
        }
    }

    fun updateScene(
        sceneId: String,
        visualPrompt: String,
        emotion: VideoEmotion,
        dialogueOrNarration: String,
        renderMode: RenderMode
    ) {
        updateProject { p ->
            p.copy(
                scenes = p.scenes.map { s ->
                    if (s.id == sceneId) {
                        s.copy(
                            visualPrompt = visualPrompt,
                            emotion = emotion,
                            dialogueOrNarration = dialogueOrNarration,
                            renderMode = renderMode
                        )
                    } else s
                }
            )
        }
    }

    fun startFullVideoGeneration(onNavigateToQueue: () -> Unit) {
        val current = _project.value
        if (current.scriptText.isBlank() && current.scenes.isEmpty()) {
            _toastMessage.value = "Write or paste a script before generating."
            return
        }

        activeRenderJob?.cancel()
        onNavigateToQueue()

        activeRenderJob = viewModelScope.launch {
            try {
                if (_project.value.scenes.isEmpty()) {
                    _queueProgress.value = RenderJobProgress(
                        phase = QueuePhase.GENERATING_SCENES,
                        currentStepLabel = "Converting script into numbered scenes..."
                    )
                    val (title, generatedScenes) = geminiRepo.generateSceneBreakdown(_project.value) { msg ->
                        _queueProgress.update { it.copy(currentStepLabel = msg) }
                    }
                    updateProject { it.copy(title = title, scenes = generatedScenes) }
                }

                runSceneQueueAndStitch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Full video generation failed", e)
                _queueProgress.update {
                    it.copy(
                        phase = QueuePhase.ERROR,
                        errorBanner = e.localizedMessage ?: "Generation pipeline failed."
                    )
                }
            }
        }
    }

    private suspend fun runSceneQueueAndStitch() {
        val total = _project.value.scenes.size
        if (total == 0) return

        val scenesDir = File(appContext.filesDir, "scenes").apply { mkdirs() }
        val audioDir = File(appContext.filesDir, "audio").apply { mkdirs() }

        for (index in 0 until total) {
            while (_queueProgress.value.isPaused) {
                _queueProgress.update { it.copy(phase = QueuePhase.PAUSED) }
                delay(300L)
            }

            val proj = _project.value
            val scene = proj.scenes.getOrNull(index) ?: continue

            val hasAssets = scene.status == SceneStatus.READY &&
                scene.voiceWavPath?.let { File(it).exists() } == true &&
                scene.keyframeImagePath?.let { File(it).exists() } == true

            if (hasAssets) continue

            _queueProgress.value = RenderJobProgress(
                phase = QueuePhase.GENERATING_SCENES,
                currentSceneIndex = index + 1,
                totalScenes = total,
                currentStepLabel = "Generating Scene ${scene.sceneNumber} of $total — Voiceover"
            )

            // 1. Voiceover first + measure exact duration
            updateSceneStatus(scene.id, SceneStatus.GENERATING_VOICE, null)
            val wavFile = File(audioDir, "scene_${scene.sceneNumber}_${scene.id.take(6)}.wav")
            val measuredDur = try {
                adapterRegistry.activeVoiceAdapter(proj.voiceQuality).synthesizeVoice(
                    text = scene.dialogueOrNarration,
                    language = proj.voiceLanguage,
                    character = proj.voiceCharacter,
                    emotion = proj.voiceEmotion,
                    quality = proj.voiceQuality,
                    speed = proj.voiceSpeed,
                    pitch = proj.voicePitch,
                    outputFile = wavFile
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice generation failed for scene ${scene.sceneNumber}", e)
                updateSceneStatus(scene.id, SceneStatus.ERROR, e.localizedMessage ?: "Voiceover failed.")
                _queueProgress.update {
                    it.copy(
                        phase = QueuePhase.ERROR,
                        errorBanner = "Scene ${scene.sceneNumber} voice failed: ${e.localizedMessage}"
                    )
                }
                return
            }

            updateProject { p ->
                p.copy(
                    scenes = p.scenes.map { s ->
                        if (s.id == scene.id) {
                            s.copy(
                                voiceWavPath = wavFile.absolutePath,
                                measuredVoiceDurationSec = measuredDur
                            )
                        } else s
                    }
                )
            }

            // 2. Reference-anchored visual keyframe generation
            _queueProgress.value = RenderJobProgress(
                phase = QueuePhase.GENERATING_SCENES,
                currentSceneIndex = index + 1,
                totalScenes = total,
                currentStepLabel = "Generating Scene ${scene.sceneNumber} of $total — Visual Keyframe"
            )
            updateSceneStatus(scene.id, SceneStatus.GENERATING_VISUAL, null)

            val keyframeFile = File(scenesDir, "scene_${scene.sceneNumber}_${scene.id.take(6)}.png")
            try {
                val bmp = adapterRegistry.activeVisualAdapter().generateVisualKeyframe(
                    scene = scene,
                    visualStyle = proj.visualStyle,
                    aspectRatio = proj.aspectRatio,
                    quality = proj.videoQuality,
                    referenceImages = proj.referenceImages
                )
                withContext(Dispatchers.IO) {
                    FileOutputStream(keyframeFile).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                }
                bmp.recycle()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Visual generation failed for scene ${scene.sceneNumber}", e)
                val msg = e.localizedMessage ?: "Visual generation failed."
                updateSceneStatus(scene.id, SceneStatus.ERROR, msg)
                _queueProgress.update {
                    it.copy(
                        phase = QueuePhase.ERROR,
                        currentSceneIndex = index + 1,
                        totalScenes = total,
                        errorBanner = "Scene ${scene.sceneNumber} visual failed: $msg"
                    )
                }
                return
            }

            updateProject { p ->
                p.copy(
                    scenes = p.scenes.map { s ->
                        if (s.id == scene.id) {
                            s.copy(
                                keyframeImagePath = keyframeFile.absolutePath,
                                status = SceneStatus.READY,
                                errorMessage = null
                            )
                        } else s
                    }
                )
            }
        }

        // 3. Stitch all completed scenes into downloadable MP4
        stitchReadyScenesInternal()
    }

    fun stitchCurrentReadyScenes() {
        activeRenderJob?.cancel()
        activeRenderJob = viewModelScope.launch {
            try {
                stitchReadyScenesInternal()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Stitch failed", e)
                _queueProgress.update {
                    it.copy(
                        phase = QueuePhase.ERROR,
                        errorBanner = e.localizedMessage ?: "MP4 stitching failed."
                    )
                }
            }
        }
    }

    private suspend fun stitchReadyScenesInternal() {
        val p = _project.value
        val ready = p.scenes.filter { it.keyframeImagePath != null && File(it.keyframeImagePath).exists() }
        if (ready.isEmpty()) {
            _queueProgress.update {
                it.copy(
                    phase = QueuePhase.ERROR,
                    errorBanner = "No ready scene visuals to stitch yet."
                )
            }
            return
        }

        val videosDir = File(appContext.filesDir, "videos").apply { mkdirs() }
        val mp4File = File(videosDir, "storystudio_${System.currentTimeMillis()}.mp4")

        _queueProgress.value = RenderJobProgress(
            phase = QueuePhase.STITCHING_MP4,
            currentSceneIndex = ready.size,
            totalScenes = p.scenes.size,
            currentStepLabel = "Stitching MP4 (${p.aspectRatio.shortTag} • ${p.videoQuality.shortLabel})...",
            stitchProgress = 0.05f
        )

        val totalDur = mp4Stitcher.stitchProjectToMp4(
            project = p,
            scenes = ready,
            outputFile = mp4File
        ) { pct, msg ->
            _queueProgress.update {
                it.copy(
                    phase = QueuePhase.STITCHING_MP4,
                    stitchProgress = pct,
                    currentStepLabel = msg
                )
            }
        }

        updateProject {
            it.copy(
                exportedMp4Path = mp4File.absolutePath,
                exportedDurationSec = totalDur
            )
        }
        _queueProgress.value = RenderJobProgress(
            phase = QueuePhase.COMPLETED,
            currentSceneIndex = ready.size,
            totalScenes = p.scenes.size,
            currentStepLabel = "MP4 ready to preview & download!",
            stitchProgress = 1.0f
        )
    }

    fun togglePauseQueue() {
        val current = _queueProgress.value
        val nextPaused = !current.isPaused
        _queueProgress.update {
            it.copy(
                isPaused = nextPaused,
                phase = if (nextPaused) QueuePhase.PAUSED else QueuePhase.GENERATING_SCENES
            )
        }
    }

    fun resumeOrRetryQueue() {
        val current = _queueProgress.value
        if (current.isPaused) {
            _queueProgress.update { it.copy(isPaused = false, phase = QueuePhase.GENERATING_SCENES) }
            return
        }
        activeRenderJob?.cancel()
        activeRenderJob = viewModelScope.launch {
            try {
                runSceneQueueAndStitch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _queueProgress.update {
                    it.copy(
                        phase = QueuePhase.ERROR,
                        errorBanner = e.localizedMessage ?: "Retry failed."
                    )
                }
            }
        }
    }

    fun regenerateSingleScene(sceneId: String) {
        viewModelScope.launch {
            val proj = _project.value
            val scene = proj.scenes.firstOrNull { it.id == sceneId } ?: return@launch
            val scenesDir = File(appContext.filesDir, "scenes").apply { mkdirs() }
            val audioDir = File(appContext.filesDir, "audio").apply { mkdirs() }

            updateSceneStatus(scene.id, SceneStatus.GENERATING_VOICE, null)
            try {
                val wavFile = File(audioDir, "scene_${scene.sceneNumber}_${System.currentTimeMillis()}.wav")
                val dur = adapterRegistry.activeVoiceAdapter(proj.voiceQuality).synthesizeVoice(
                    text = scene.dialogueOrNarration,
                    language = proj.voiceLanguage,
                    character = proj.voiceCharacter,
                    emotion = proj.voiceEmotion,
                    quality = proj.voiceQuality,
                    speed = proj.voiceSpeed,
                    pitch = proj.voicePitch,
                    outputFile = wavFile
                )

                updateSceneStatus(scene.id, SceneStatus.GENERATING_VISUAL, null)
                val keyframeFile = File(scenesDir, "scene_${scene.sceneNumber}_${System.currentTimeMillis()}.png")
                val bmp = adapterRegistry.activeVisualAdapter().generateVisualKeyframe(
                    scene = scene,
                    visualStyle = proj.visualStyle,
                    aspectRatio = proj.aspectRatio,
                    quality = proj.videoQuality,
                    referenceImages = proj.referenceImages
                )
                withContext(Dispatchers.IO) {
                    FileOutputStream(keyframeFile).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                    }
                }
                bmp.recycle()

                updateProject { p ->
                    p.copy(
                        scenes = p.scenes.map { s ->
                            if (s.id == scene.id) {
                                s.copy(
                                    voiceWavPath = wavFile.absolutePath,
                                    measuredVoiceDurationSec = dur,
                                    keyframeImagePath = keyframeFile.absolutePath,
                                    status = SceneStatus.READY,
                                    errorMessage = null
                                )
                            } else s
                        }
                    )
                }
                _toastMessage.value = "Scene ${scene.sceneNumber} regenerated!"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Single scene regeneration failed", e)
                updateSceneStatus(
                    scene.id,
                    SceneStatus.ERROR,
                    e.localizedMessage ?: "Scene regeneration failed."
                )
            }
        }
    }

    fun previewSingleSceneVoice(scene: ScenePlan) {
        val p = _project.value
        viewModelScope.launch {
            _isPreviewingVoice.value = true
            try {
                voiceEngine.previewVoice(
                    text = scene.dialogueOrNarration,
                    language = p.voiceLanguage,
                    character = p.voiceCharacter,
                    emotion = p.voiceEmotion,
                    speed = p.voiceSpeed,
                    pitch = p.voicePitch
                )
            } finally {
                _isPreviewingVoice.value = false
            }
        }
    }

    fun exportMp4ToDownloads() {
        val path = _project.value.exportedMp4Path ?: return
        val file = File(path)
        if (!file.exists()) {
            _toastMessage.value = "Exported video file not found."
            return
        }
        viewModelScope.launch {
            val uri = mp4Stitcher.saveMp4ToDownloads(file, _project.value.title)
            _toastMessage.value = if (uri != null) {
                "Saved MP4 to Movies/StoryStudioAI!"
            } else {
                "Could not save MP4 to device gallery."
            }
        }
    }

    private fun updateSceneStatus(sceneId: String, status: SceneStatus, error: String?) {
        updateProject { p ->
            p.copy(
                scenes = p.scenes.map { s ->
                    if (s.id == sceneId) s.copy(status = status, errorMessage = error) else s
                }
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceEngine.shutdown()
    }
}
