package com.audnext.reader.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.audnext.reader.core.json
import com.audnext.reader.domain.SoundEffect
import com.audnext.reader.domain.isBookListId
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

private val Context.settingsStore by preferencesDataStore(name = "preferences")

@Serializable
enum class GlassBackground { GRID, DOTS, WAVE }

/** Device-wide UI preferences. Keep these out of the site's Appearance request. */
@Serializable
data class MaterialPreferences(
    val liquidGlass: Boolean = true,
    val reduceTransparency: Boolean = false,
    val reduceMotion: Boolean = false,
    val soundLight: Boolean = true,
    val background: GlassBackground = GlassBackground.GRID,
)

internal fun readMaterial(value: String?): MaterialPreferences =
    value?.let { runCatching { json.decodeFromString<MaterialPreferences>(it) }.getOrNull() }
        ?: MaterialPreferences()

@Serializable
data class SkipSettings(
    val introSeconds: Int = 0,
    val outroSeconds: Int = 0,
    val revision: Long = 0,
    val pendingKey: String? = null,
)

@Serializable data class CaptionPreference(val version: String, val separate: Boolean)

@Serializable data class ActiveOrder(val bookId: String, val collectionId: String)

internal const val SYSTEM_ACCENT = "wallpaper"

internal fun supportedAccent(accent: String, sdk: Int): String =
    if (accent == SYSTEM_ACCENT && sdk < 31) "forest" else accent

@Serializable
data class Preferences(
    val appearance: com.audnext.reader.domain.Appearance? = null,
    val accent: String = SYSTEM_ACCENT,
    val homeActions: List<String>? = null,
    val trueBlack: Boolean = false,
    val playerCoverColors: Boolean = true,
    val nightPlayer: Boolean = false,
    val sidePlayer: Boolean = true,
    val privateWidget: Boolean = false,
    val captionSize: Int = 19,
    val captionAwake: Boolean = false,
    val captionScopes: Map<String, CaptionPreference> = emptyMap(),
    val speed: Float = 1f,
    val titleSpeeds: Map<String, Float> = emptyMap(),
    val jumpSeconds: Int = 15,
    val rewindSeconds: Int = 0,
    val playbackMode: String = "auto",
    val wifiOnly: Boolean = false,
    val preferLocal: Boolean = true,
    val libraryId: String? = null,
    val listView: Boolean = false,
    val bookSort: String? = null,
    val searchByRelevance: Boolean = false,
    val searchHistory: Map<String, List<String>> = emptyMap(),
    val skip: Map<String, SkipSettings> = emptyMap(),
    val automaticNext: Boolean = true,
    val activeOrder: ActiveOrder? = null,
    val lastTimerMinutes: Int = 30,
    val finishTimerChapter: Boolean = false,
    val rememberBedtime: Boolean = true,
    val bedtime: com.audnext.reader.domain.BedtimeRecord? = null,
    val dailyGoalMinutes: Int = 0,
    val fadeSeconds: Int = 0,
    val downloadSort: String = "new",
    val showTimeLeft: Boolean = true,
    val useCoverGestures: Boolean = true,
    val skipSilence: Boolean = false,
    val soundEffectKey: String = SoundEffect.ORIGINAL.key,
    val continueDuringInterruptions: Boolean = false,
    val readAnnouncement: String? = null,
) {
    val soundEffect: SoundEffect
        get() = SoundEffect.from(soundEffectKey)

    fun speedFor(item: String) = (titleSpeeds[item] ?: speed).coerceIn(.5f, 3f)

    fun speedChange(item: String?, value: Float): Preferences =
        if (item != null && item in titleSpeeds) copy(titleSpeeds = titleSpeeds + (item to value))
        else copy(speed = value)
}

// Discard stale shortcuts and playback context on upgrade without resetting
// any other preferences. The next settings write persists the cleaned values.
internal fun Preferences.withoutLegacyQueue(): Preferences {
    val actions = homeActions?.filterNot { it == "queue" }
    val order = activeOrder?.takeIf { isBookListId(it.collectionId) }
    return if (actions == homeActions && order == activeOrder) this
    else copy(homeActions = actions, activeOrder = order)
}

@Singleton
class Settings @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.settingsStore
    private val materialKey = stringPreferencesKey("android_visual_material")
    val material: Flow<MaterialPreferences> =
        store.data
            .map { readMaterial(it[materialKey]) }
            .catch { if (it is IOException) emit(MaterialPreferences()) else throw it }
            .distinctUntilChanged()

    suspend fun changeMaterial(update: (MaterialPreferences) -> MaterialPreferences) {
        store.edit { it[materialKey] = json.encodeToString(update(readMaterial(it[materialKey]))) }
    }

    private val themeKey = stringPreferencesKey("theme")
    val theme: Flow<String> =
        store.data
            .map { it[themeKey] ?: "system" }
            .catch {
                if (it is IOException) emit("system") else throw it
            }
            .distinctUntilChanged()

    suspend fun theme(value: String) {
        store.edit { it[themeKey] = value }
    }

    private fun parse(value: String?) =
        value?.let {
            runCatching { json.decodeFromString<Preferences>(it).withoutLegacyQueue() }.getOrNull()
        } ?: Preferences()

    fun forUser(owner: String): Flow<Preferences> {
        val key = stringPreferencesKey(owner)
        return store.data
            .map { parse(it[key]) }
            .catch { if (it is IOException) emit(Preferences()) else throw it }
            .distinctUntilChanged()
    }

    suspend fun set(owner: String, change: (Preferences) -> Preferences) {
        val key = stringPreferencesKey(owner)
        store.edit { it[key] = json.encodeToString(change(parse(it[key]))) }
    }

    suspend fun remember(owner: String, library: String?, query: String?) =
        set(owner) {
            val scope = library ?: "*"
            val history = it.searchHistory[scope].orEmpty()
            val values =
                if (query.isNullOrBlank()) emptyList()
                else (listOf(query.trim()) + history).distinct().take(12)
            it.copy(searchHistory = it.searchHistory + (scope to values))
        }
}
