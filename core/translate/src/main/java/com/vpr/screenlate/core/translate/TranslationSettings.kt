package com.vpr.screenlate.core.translate

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.cached
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray

/** A service in the cascade and whether it takes part. */
@Serializable
data class ServiceChoice(val service: TranslationService, val enabled: Boolean = true)

/**
 * @property button the translation button in the popup; off on new installs, see [TranslationSettingsRepository.keepButtonOn].
 * @property ankiField whether notes get `{sentence-translation}`.
 * @property services the cascade: the first enabled service translates, the next ones take over when it fails.
 * @property language BCP 47 tag of the language translations go into; null follows the interface language.
 * @property favorites tags starred in the language list.
 * @property externalAppPackage package name of a supported installed translator app used for popup single-tap translation,
 *   or null to use the built-in cascade / AI translation. Never used for Anki auto-translation.
 */
data class TranslationSettings(
    val button: Boolean = false,
    val ankiField: Boolean = true,
    val services: List<ServiceChoice> = DEFAULT_SERVICES,
    val language: String? = null,
    val favorites: Set<String> = emptySet(),
    val externalAppPackage: String? = null,
) {
    val enabledServices: List<TranslationService> get() = services.filter { it.enabled }.map { it.service }

    companion object {
        val DEFAULT_SERVICES = TranslationService.entries.map { ServiceChoice(it) }
    }
}

@Singleton
class TranslationSettingsRepository @Inject constructor(private val dataStore: DataStore<Preferences>) {
    private data class RawTranslationSettings(
        val button: Boolean?,
        val ankiField: Boolean?,
        val services: String?,
        val language: String?,
        val favorites: Set<String>?,
        val externalApp: String?,
    )

    private fun readRaw(prefs: Preferences) = RawTranslationSettings(
        button = prefs[BUTTON],
        ankiField = prefs[ANKI],
        services = prefs[SERVICES],
        language = prefs[LANGUAGE],
        favorites = prefs[FAVORITES],
        externalApp = prefs[EXTERNAL_APP],
    )

    val settings: Flow<TranslationSettings> = dataStore.data
        .map(::readRaw)
        .distinctUntilChanged()
        .map(::decodeRaw)
        .distinctUntilChanged()

    /** The settings as last read, for a screen's first frame; null before the first read. */
    val cachedSettings: TranslationSettings? get() = dataStore.cached(::read)

    suspend fun current(): TranslationSettings = settings.first()

    suspend fun setButton(on: Boolean) {
        dataStore.edit { it[BUTTON] = on }
    }

    suspend fun setAnkiField(on: Boolean) {
        dataStore.edit { it[ANKI] = on }
    }

    suspend fun setServices(services: List<ServiceChoice>) {
        dataStore.edit { it[SERVICES] = json.encodeToString(services) }
    }

    /** Reads and writes in one step, so quick successive switches do not overwrite each other. */
    suspend fun setServiceEnabled(service: TranslationService, enabled: Boolean) {
        dataStore.edit { prefs ->
            val services = readServices(prefs).map { if (it.service == service) it.copy(enabled = enabled) else it }
            prefs[SERVICES] = json.encodeToString(services)
        }
    }

    /** Null follows the interface language. */
    suspend fun setLanguage(tag: String?) {
        dataStore.edit { if (tag == null) it.remove(LANGUAGE) else it[LANGUAGE] = tag }
    }

    suspend fun setFavorite(tag: String, favorite: Boolean) {
        dataStore.edit { prefs ->
            val favorites = prefs[FAVORITES].orEmpty()
            prefs[FAVORITES] = if (favorite) favorites + tag else favorites - tag
        }
    }

    /** Null uses the built-in translation cascade (or AI if enabled). */
    suspend fun setExternalAppPackage(packageName: String?) {
        val clean = packageName?.trim()?.ifEmpty { null }
        dataStore.edit { prefs ->
            if (clean == null) prefs.remove(EXTERNAL_APP) else prefs[EXTERNAL_APP] = clean
        }
    }

    private fun read(prefs: Preferences) = decodeRaw(readRaw(prefs))

    private fun decodeRaw(raw: RawTranslationSettings) = TranslationSettings(
        button = raw.button ?: DEFAULT.button,
        ankiField = raw.ankiField ?: true,
        services = decodeServices(raw.services),
        language = raw.language?.takeIf { TranslationLanguages.of(it) != null },
        favorites = raw.favorites.orEmpty(),
        externalAppPackage = raw.externalApp?.trim()?.ifEmpty { null },
    )

    /**
     * The stored order; services this version does not know (settings of a newer version) are left out, and services
     * missing from it (added by a newer version) come last, turned on.
     */
    private fun readServices(prefs: Preferences): List<ServiceChoice> = decodeServices(prefs[SERVICES])

    private fun decodeServices(raw: String?): List<ServiceChoice> {
        if (raw == null) return TranslationSettings.DEFAULT_SERVICES
        val stored = runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { item ->
                (item as? JsonObject)?.let { runCatching { json.decodeFromJsonElement<ServiceChoice>(it) }.getOrNull() }
            }
        }.getOrElse {
            Log.w(TAG, "Stored services are unreadable, using the defaults", it.redacted())
            return TranslationSettings.DEFAULT_SERVICES
        }
        val known = stored.distinctBy { it.service }
        return known + TranslationService.entries.filter { service -> known.none { it.service == service } }.map { ServiceChoice(it) }
    }

    companion object {
        /** Every key of this page starts with it, for the page's reset and the backup. */
        const val KEY_PREFIX = "translation_"

        private const val TAG = "TranslationSettings"

        private val BUTTON = booleanPreferencesKey("${KEY_PREFIX}button")
        private val ANKI = booleanPreferencesKey("${KEY_PREFIX}anki")
        private val SERVICES = stringPreferencesKey("${KEY_PREFIX}services")
        private val LANGUAGE = stringPreferencesKey("${KEY_PREFIX}language")
        private val FAVORITES = stringSetPreferencesKey("${KEY_PREFIX}favorites")
        private val EXTERNAL_APP = stringPreferencesKey("${KEY_PREFIX}external_app")

        private val json = Json { ignoreUnknownKeys = true }

        private val DEFAULT = TranslationSettings()

        /**
         * Settings from versions where the translation button was on by default keep it on: an upgrade from such a
         * version and the restore of its backup call this. A value the user chose stays.
         */
        fun keepButtonOn(prefs: MutablePreferences) {
            if (prefs[BUTTON] == null) prefs[BUTTON] = true
        }

        /** [prefs] with the button written out, so that a backup without it is known to come from an older version. */
        fun withButton(prefs: Preferences): Preferences =
            if (prefs[BUTTON] != null) prefs else prefs.toMutablePreferences().apply { this[BUTTON] = DEFAULT.button }
    }
}
