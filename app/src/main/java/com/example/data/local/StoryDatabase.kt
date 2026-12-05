package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.domain.AspectRatioOption
import com.example.domain.ReferenceImageItem
import com.example.domain.ReferenceRole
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "story_projects")
data class StoryProjectEntity(
    @PrimaryKey val id: String,
    val payloadJson: String,
    val updatedAtMs: Long
)

@Dao
interface StoryProjectDao {
    @Query("SELECT * FROM story_projects WHERE id = :id LIMIT 1")
    fun observeProject(id: String): Flow<StoryProjectEntity?>

    @Query("SELECT * FROM story_projects WHERE id = :id LIMIT 1")
    suspend fun getProject(id: String): StoryProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(entity: StoryProjectEntity)

    @Query("DELETE FROM story_projects WHERE id = :id")
    suspend fun deleteProject(id: String)
}

@Database(entities = [StoryProjectEntity::class], version = 1, exportSchema = false)
abstract class StoryDatabase : RoomDatabase() {
    abstract fun projectDao(): StoryProjectDao

    companion object {
        @Volatile
        private var INSTANCE: StoryDatabase? = null

        fun getInstance(context: Context): StoryDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StoryDatabase::class.java,
                    "story_studio_db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

class StoryProjectRepository(private val dao: StoryProjectDao) {
    fun observeActiveProject(): Flow<StoryProject> {
        return dao.observeProject("active_project").map { entity ->
            entity?.let { deserializeProject(it.payloadJson) } ?: StoryProject()
        }
    }

    suspend fun loadActiveProject(): StoryProject {
        val entity = dao.getProject("active_project") ?: return StoryProject()
        return deserializeProject(entity.payloadJson)
    }

    suspend fun saveProject(project: StoryProject) {
        val updated = project.copy(updatedAtMs = System.currentTimeMillis())
        dao.upsertProject(
            StoryProjectEntity(
                id = updated.id,
                payloadJson = serializeProject(updated),
                updatedAtMs = updated.updatedAtMs
            )
        )
    }

    private fun serializeProject(p: StoryProject): String {
        val root = JSONObject().apply {
            put("id", p.id)
            put("title", p.title)
            put("scriptText", p.scriptText)
            put("targetDuration", p.targetDuration.name)
            put("aspectRatio", p.aspectRatio.name)
            put("videoQuality", p.videoQuality.name)
            put("visualStyle", p.visualStyle.name)
            put("defaultVideoEmotion", p.defaultVideoEmotion.name)
            put("voiceLanguage", p.voiceLanguage.name)
            put("voiceCharacter", p.voiceCharacter.name)
            put("voiceQuality", p.voiceQuality.name)
            put("voiceEmotion", p.voiceEmotion.name)
            put("voiceSpeed", p.voiceSpeed.toDouble())
            put("voicePitch", p.voicePitch.toDouble())
            put("subtitlesEnabled", p.subtitlesEnabled)
            put("backgroundMusicEnabled", p.backgroundMusicEnabled)
            put("hybridEngineEnabled", p.hybridEngineEnabled)
            put("exportedMp4Path", p.exportedMp4Path ?: JSONObject.NULL)
            put("exportedDurationSec", p.exportedDurationSec)
            put("updatedAtMs", p.updatedAtMs)
        }

        val refs = JSONArray()
        p.referenceImages.forEach { ref ->
            refs.put(
                JSONObject().apply {
                    put("id", ref.id)
                    put("localPath", ref.localPath)
                    put("role", ref.role.name)
                    put("customLabel", ref.customLabel)
                }
            )
        }
        root.put("referenceImages", refs)

        val scenesArr = JSONArray()
        p.scenes.forEach { s ->
            scenesArr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("sceneNumber", s.sceneNumber)
                    put("startTimeSec", s.startTimeSec)
                    put("targetDurationSec", s.targetDurationSec)
                    put("measuredVoiceDurationSec", s.measuredVoiceDurationSec ?: JSONObject.NULL)
                    put("visualPrompt", s.visualPrompt)
                    put("emotion", s.emotion.name)
                    put("dialogueOrNarration", s.dialogueOrNarration)
                    put("renderMode", s.renderMode.name)
                    put("voiceWavPath", s.voiceWavPath ?: JSONObject.NULL)
                    put("keyframeImagePath", s.keyframeImagePath ?: JSONObject.NULL)
                    put("status", s.status.name)
                    put("errorMessage", s.errorMessage ?: JSONObject.NULL)
                    val roleArr = JSONArray()
                    s.referencedRoles.forEach { roleArr.put(it.name) }
                    put("referencedRoles", roleArr)
                }
            )
        }
        root.put("scenes", scenesArr)
        return root.toString()
    }

    private fun deserializeProject(raw: String): StoryProject {
        return try {
            val obj = JSONObject(raw)
            val refsArr = obj.optJSONArray("referenceImages") ?: JSONArray()
            val refs = (0 until refsArr.length()).mapNotNull { i ->
                val item = refsArr.optJSONObject(i) ?: return@mapNotNull null
                ReferenceImageItem(
                    id = item.optString("id"),
                    localPath = item.optString("localPath"),
                    role = enumOrDefault(item.optString("role"), ReferenceRole.HERO),
                    customLabel = item.optString("customLabel", "Hero")
                )
            }

            val scenesArr = obj.optJSONArray("scenes") ?: JSONArray()
            val scenes = (0 until scenesArr.length()).mapNotNull { i ->
                val item = scenesArr.optJSONObject(i) ?: return@mapNotNull null
                val rolesArr = item.optJSONArray("referencedRoles") ?: JSONArray()
                val roles = (0 until rolesArr.length()).mapNotNull { r ->
                    runCatching { ReferenceRole.valueOf(rolesArr.getString(r)) }.getOrNull()
                }
                val measured = if (item.isNull("measuredVoiceDurationSec")) null
                else item.optDouble("measuredVoiceDurationSec")
                ScenePlan(
                    id = item.optString("id"),
                    sceneNumber = item.optInt("sceneNumber", i + 1),
                    startTimeSec = item.optDouble("startTimeSec", 0.0),
                    targetDurationSec = item.optDouble("targetDurationSec", 6.0),
                    measuredVoiceDurationSec = measured,
                    visualPrompt = item.optString("visualPrompt"),
                    emotion = enumOrDefault(item.optString("emotion"), VideoEmotion.HEROIC),
                    dialogueOrNarration = item.optString("dialogueOrNarration"),
                    renderMode = enumOrDefault(
                        item.optString("renderMode"),
                        RenderMode.KEYFRAME_KEN_BURNS
                    ),
                    referencedRoles = roles,
                    voiceWavPath = item.optString("voiceWavPath").takeIf { it.isNotBlank() && it != "null" },
                    keyframeImagePath = item.optString("keyframeImagePath").takeIf { it.isNotBlank() && it != "null" },
                    status = enumOrDefault(item.optString("status"), SceneStatus.PENDING),
                    errorMessage = item.optString("errorMessage").takeIf { it.isNotBlank() && it != "null" }
                )
            }

            StoryProject(
                id = obj.optString("id", "active_project"),
                title = obj.optString("title", "Untitled Story"),
                scriptText = obj.optString("scriptText", ""),
                targetDuration = enumOrDefault(obj.optString("targetDuration"), TargetDurationOption.ONE_MIN),
                aspectRatio = enumOrDefault(obj.optString("aspectRatio"), AspectRatioOption.RATIO_16_9),
                videoQuality = enumOrDefault(obj.optString("videoQuality"), VideoQualityOption.HD_720P),
                visualStyle = enumOrDefault(obj.optString("visualStyle"), VisualStyleOption.PIXAR_3D),
                defaultVideoEmotion = enumOrDefault(obj.optString("defaultVideoEmotion"), VideoEmotion.HEROIC),
                voiceLanguage = enumOrDefault(obj.optString("voiceLanguage"), VoiceLanguage.ENGLISH),
                voiceCharacter = enumOrDefault(obj.optString("voiceCharacter"), VoiceCharacter.WARM_NARRATOR),
                voiceQuality = enumOrDefault(obj.optString("voiceQuality"), VoiceQuality.HD_STUDIO),
                voiceEmotion = enumOrDefault(obj.optString("voiceEmotion"), VoiceEmotion.CALM),
                voiceSpeed = obj.optDouble("voiceSpeed", 1.0).toFloat(),
                voicePitch = obj.optDouble("voicePitch", 1.0).toFloat(),
                subtitlesEnabled = obj.optBoolean("subtitlesEnabled", true),
                backgroundMusicEnabled = obj.optBoolean("backgroundMusicEnabled", true),
                hybridEngineEnabled = obj.optBoolean("hybridEngineEnabled", true),
                referenceImages = refs,
                scenes = scenes,
                exportedMp4Path = obj.optString("exportedMp4Path").takeIf { it.isNotBlank() && it != "null" },
                exportedDurationSec = obj.optDouble("exportedDurationSec", 0.0),
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
            )
        } catch (_: Exception) {
            StoryProject()
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T {
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }
}
