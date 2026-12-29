package com.vpr.screenlate.core.anki.audio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.network.LocalNetwork
import com.vpr.screenlate.core.common.settings.cached
import com.vpr.screenlate.core.common.settings.preferenceKey
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Yomitan's audio sources.
 *
 * @property languages the languages the source has recordings of; null for any language.
 */
enum class AudioSourceType(val hasUrl: Boolean = false, val languages: Set<Language>? = null) {
    /** JapanesePod101 word audio by kana and kanji. */
    JAPANESE_POD_101(languages = setOf(Language.JAPANESE)),

    /** The JapanesePod101 dictionary search, which has recordings JapanesePod101's word audio lacks. */
    LANGUAGE_POD_101(languages = setOf(Language.JAPANESE)),

    /** Recordings shown on jisho.org. */
    JISHO(languages = setOf(Language.JAPANESE)),

    /** Lingua Libre recordings on Wikimedia Commons, by speaker. */
    LINGUA_LIBRE,

    /** Wiktionary pronunciation files on Wikimedia Commons. */
    WIKTIONARY,

    /** The system's text-to-speech; played only, never put into notes. */
    TEXT_TO_SPEECH,

    /** A URL template with `{term}` and `{reading}` that returns an audio file. */
    URL(hasUrl = true),

    /** A URL template that returns Yomitan's `audioSourceList` JSON. */
    CUSTOM_JSON(hasUrl = true),

    /** Recordings from language-matched collections installed on this device. */
    OFFLINE_COLLECTION,
    ;

    fun covers(language: Language): Boolean = languages == null || language in languages
}

@Serializable
data class AudioSource(
    val type: AudioSourceType,
    val url: String = "",
    val collectionId: String = "",
    val subSource: String = "",
    val enabled: Boolean = true,
) {
    /** Host and port of a URL source, to tell several of them apart; null for the built-in sources. */
    val address: String?
        get() = if (!type.hasUrl) null else ADDRESS.find(url.trim())?.groupValues?.get(1)?.substringAfterLast('@')

    /** Whether this source targets a specific installed offline collection (and optionally a sub-source). */
    val isSpecificOffline: Boolean
        get() = type == AudioSourceType.OFFLINE_COLLECTION && collectionId.isNotEmpty()

    // Not private: the serialization plugin puts the serializer here, which the settings decoding looks up.
    companion object {
        private val ADDRESS = Regex("^[A-Za-z][A-Za-z0-9+.-]*://([^/?#]+)")
    }
}

/**
 * Audio sources in priority order, as in Yomitan. Each language has its own sources and regions; [autoPlay] and
 * [volume] are shared by every language.
 *
 * @property volume playback volume in percent.
 * @property regions ids of the language's regions (`AudioRegion`) in the order Wiktionary recordings are tried; empty
 *   for the default order.
 */
@Serializable
data class AudioSettings(
    val sources: List<AudioSource> = defaultSources(Language.JAPANESE),
    val autoPlay: Boolean = false,
    val volume: Int = 100,
    val regions: List<String> = emptyList(),
    val offlineCollectionsOnly: Boolean = false,
    val offlineSubSources: List<String> = emptyList(),
) {
    fun wordSources(): List<AudioSource> = if (offlineCollectionsOnly) {
        val hasOfflineEntries = sources.any { it.type == AudioSourceType.OFFLINE_COLLECTION }
        if (!hasOfflineEntries) {
            listOf(AudioSource(AudioSourceType.OFFLINE_COLLECTION), AudioSource(AudioSourceType.TEXT_TO_SPEECH))
        } else {
            val active = sources.filter {
                (it.type == AudioSourceType.OFFLINE_COLLECTION && it.enabled) ||
                    it.type == AudioSourceType.TEXT_TO_SPEECH
            }
            if (active.any { it.type == AudioSourceType.TEXT_TO_SPEECH }) active
            else active + AudioSource(AudioSourceType.TEXT_TO_SPEECH)
        }
    } else {
        sources.filter { it.type != AudioSourceType.OFFLINE_COLLECTION || it.enabled }
    }

    companion object {
        fun defaultSources(language: Language): List<AudioSource> = language.support.defaultAudioSources
            .mapNotNull { name -> AudioSourceType.entries.firstOrNull { it.name == name } }
            .map { AudioSource(it) }

        /**
         * Reconciles [sources] with the currently installed offline collections for [language]:
         * - Removes entries for uninstalled collections or removed sub-sources.
         * - Preserves the exact position and [AudioSource.enabled] flag of existing `(collectionId, subSource)` items.
         * - Expands a legacy single `AudioSource(OFFLINE_COLLECTION)` in place (honoring [legacySubSourceOrder]).
         * - Appends newly added sub-sources of a replaced pack right after that pack's last entry, and inserts brand-new
         *   packs at the top (or at the legacy wildcard position).
         */
        fun reconcileOfflineSources(
            sources: List<AudioSource>,
            language: Language,
            packs: List<InstalledOfflineAudio>,
            legacySubSourceOrder: List<String> = emptyList(),
        ): List<AudioSource> {
            val languagePacks = packs.filter { it.collection.language == language }
            if (languagePacks.isEmpty()) {
                return sources.filterNot { it.type == AudioSourceType.OFFLINE_COLLECTION }
            }
            val expectedByPack = linkedMapOf<String, List<AudioSource>>()
            val validKeys = mutableSetOf<Pair<String, String>>()
            for (installed in languagePacks) {
                val pack = installed.collection
                val rawSubSources = pack.sources.filter(String::isNotBlank).distinct()
                val ordered = if (rawSubSources.isEmpty()) {
                    listOf("")
                } else {
                    OfflineAudioOrdering.orderedSubSources(rawSubSources, legacySubSourceOrder)
                }
                val entries = ordered.map { sub ->
                    validKeys.add(pack.id to sub)
                    AudioSource(
                        type = AudioSourceType.OFFLINE_COLLECTION,
                        collectionId = pack.id,
                        subSource = sub,
                        enabled = true,
                    )
                }
                expectedByPack[pack.id] = entries
            }

            val result = mutableListOf<AudioSource>()
            val emitted = mutableSetOf<Pair<String, String>>()
            var legacyInsertIndex: Int? = null
            var legacyEnabled = true

            for (source in sources) {
                if (source.type != AudioSourceType.OFFLINE_COLLECTION) {
                    result.add(source)
                    continue
                }
                if (source.collectionId.isEmpty()) {
                    if (legacyInsertIndex == null) {
                        legacyInsertIndex = result.size
                        legacyEnabled = source.enabled
                    }
                    continue
                }
                val key = source.collectionId to source.subSource
                if (key in validKeys) {
                    if (emitted.add(key)) {
                        result.add(source)
                    }
                } else if (source.subSource.isEmpty() && source.collectionId in expectedByPack) {
                    // Legacy pack entry whose sub-sources were just backfilled: expand in place.
                    for (entry in expectedByPack[source.collectionId].orEmpty()) {
                        if (emitted.add(entry.collectionId to entry.subSource)) {
                            result.add(entry.copy(enabled = source.enabled))
                        }
                    }
                }
            }

            // Insert any unemitted sub-sources of packs that already have entries right after that pack's last entry.
            val brandNew = mutableListOf<AudioSource>()
            for ((packId, entries) in expectedByPack) {
                val missing = entries.filter { (it.collectionId to it.subSource) !in emitted }
                if (missing.isEmpty()) continue
                val lastIdx = result.indexOfLast {
                    it.type == AudioSourceType.OFFLINE_COLLECTION && it.collectionId == packId
                }
                if (lastIdx >= 0) {
                    result.addAll(lastIdx + 1, missing)
                    missing.forEach { emitted.add(it.collectionId to it.subSource) }
                } else {
                    brandNew.addAll(missing.map { it.copy(enabled = if (legacyInsertIndex != null) legacyEnabled else true) })
                }
            }
            if (brandNew.isNotEmpty()) {
                val insertAt = legacyInsertIndex?.coerceIn(0, result.size) ?: 0
                result.addAll(insertAt, brandNew)
            }
            return result
        }
    }
}

/**
 * Audio settings per language. Japanese keeps the keys it had before languages were added; another language keeps
 * its sources under its own key, while [AudioSettings.autoPlay] and [AudioSettings.volume] stay under Japanese's.
 */
@Singleton
class AudioSettingsRepository private constructor(
    private val dataStore: DataStore<Preferences>,
    private val installed: Flow<List<InstalledOfflineAudio>>,
    private val installedNow: () -> List<InstalledOfflineAudio>,
    private val loadCollections: suspend () -> Unit,
) {
    @Inject
    constructor(dataStore: DataStore<Preferences>, collections: OfflineAudioCollections) :
        this(dataStore, collections.installed, { collections.installed.value }, { collections.ensureLoaded() })

    internal constructor(dataStore: DataStore<Preferences>) :
        this(dataStore, kotlinx.coroutines.flow.flowOf(emptyList()), { emptyList() }, {})

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private data class RawAudioSettings(
        val sharedJson: String?,
        val chosen: Boolean?,
        val ownJson: String?,
    )

    fun settings(language: Language): Flow<AudioSettings> {
        val ownKey = if (language == Language.JAPANESE) null else keyFor(language)
        val rawPrefs = dataStore.data
            .map { prefs -> RawAudioSettings(prefs[KEY], prefs[CHOSEN], ownKey?.let { prefs[it] }) }
            .distinctUntilChanged()
            .map { raw -> decodeForLanguage(language, raw.sharedJson, raw.chosen, raw.ownJson) }
            .distinctUntilChanged()
        val languagePacks = installed
            .map { packs -> packs.filter { it.collection.language == language } }
            .distinctUntilChanged()
        return combine(rawPrefs, languagePacks) { settings, packs ->
            settings.withCollections(language, packs)
        }.distinctUntilChanged().onStart { loadCollections() }
    }

    /** Configured URL templates that can require local network permission, in language and source order. */
    fun localAudioUrls(): Flow<List<String>> = dataStore.data
        .map { prefs -> SOURCE_KEYS.mapNotNull { prefs[it] } }
        .distinctUntilChanged()
        .map { stored ->
            stored.flatMap { raw ->
                decode(raw)?.sources.orEmpty().mapNotNull { source ->
                    source.url.takeIf { source.type.hasUrl && LocalNetwork.isLocalUrl(it) }
                }
            }
        }
        .distinctUntilChanged()

    /** The settings as last read, for a screen's first frame; null before the first read. */
    fun cachedSettings(language: Language): AudioSettings? = dataStore.cached { read(it, language).withCollections(language, installedNow()) }

    suspend fun current(language: Language): AudioSettings = settings(language).first()

    /** The volume every language plays at, in percent. */
    suspend fun volume(): Int = dataStore.data.map { read(it, Language.JAPANESE).volume }.first()

    /** Reads and writes in one step, so quick successive changes do not overwrite each other. */
    suspend fun update(language: Language, transform: (AudioSettings) -> AudioSettings) {
        loadCollections()
        dataStore.edit { prefs ->
            val updated = transform(read(prefs, language).withCollections(language, installedNow()))
            if (language == Language.JAPANESE) {
                prefs[KEY] = json.encodeToString(updated)
                prefs[CHOSEN] = true
            } else {
                val shared = readOwn(prefs, Language.JAPANESE)
                if (updated.autoPlay != shared.autoPlay || updated.volume != shared.volume) {
                    prefs[KEY] = json.encodeToString(shared.copy(autoPlay = updated.autoPlay, volume = updated.volume))
                }
                prefs[keyFor(language)] =
                    json.encodeToString(updated.copy(autoPlay = false, volume = 100))
            }
        }
    }

    /** Puts [AudioSettings.autoPlay] and [AudioSettings.volume] back to their defaults; every language's sources stay. */
    suspend fun resetShared() {
        dataStore.edit { prefs ->
            val stored = prefs[KEY]?.let(::decode) ?: return@edit
            val defaults = AudioSettings()
            prefs[KEY] = json.encodeToString(stored.copy(autoPlay = defaults.autoPlay, volume = defaults.volume))
        }
    }

    private fun AudioSettings.withCollections(language: Language, packs: List<InstalledOfflineAudio>): AudioSettings {
        val reconciled = AudioSettings.reconcileOfflineSources(sources, language, packs, offlineSubSources)
        return if (reconciled == sources) this else copy(sources = reconciled)
    }

    private fun read(prefs: Preferences, language: Language): AudioSettings = decodeForLanguage(
        language = language,
        sharedRaw = prefs[KEY],
        chosen = prefs[CHOSEN],
        ownRaw = if (language == Language.JAPANESE) null else prefs[keyFor(language)],
    )

    private fun decodeForLanguage(
        language: Language,
        sharedRaw: String?,
        chosen: Boolean?,
        ownRaw: String?,
    ): AudioSettings {
        val shared = decodeOwnJapanese(sharedRaw, chosen)
        if (language == Language.JAPANESE) return shared
        val own = ownRaw?.let(::decode) ?: AudioSettings(sources = AudioSettings.defaultSources(language))
        return own.copy(autoPlay = shared.autoPlay, volume = shared.volume)
    }

    /** What [language]'s own key holds; for languages other than Japanese only the sources and regions count. */
    private fun readOwn(prefs: Preferences, language: Language): AudioSettings {
        if (language != Language.JAPANESE) {
            return prefs[keyFor(language)]?.let(::decode)
                ?: AudioSettings(sources = AudioSettings.defaultSources(language))
        }
        return decodeOwnJapanese(prefs[KEY], prefs[CHOSEN])
    }

    private fun decodeOwnJapanese(raw: String?, chosen: Boolean?): AudioSettings {
        val stored = raw?.let(::decode) ?: return AudioSettings()
        // Versions before the full source set stored their only default; that was never the user's choice.
        return if (chosen != true && stored.sources == LEGACY_DEFAULT) stored.copy(sources = AudioSettings().sources) else stored
    }

    /** Sources of a type this version does not know (settings of a newer version) are left out, not the whole list. */
    private fun decode(raw: String): AudioSettings? = runCatching {
        val stored = json.parseToJsonElement(raw).jsonObject
        val sources = stored["sources"]?.jsonArray?.filter { source ->
            runCatching { json.decodeFromJsonElement<AudioSource>(source) }.isSuccess
        }
        json.decodeFromJsonElement<AudioSettings>(
            if (sources == null) stored else JsonObject(stored + ("sources" to JsonArray(sources))),
        )
    }.getOrNull()

    private companion object {
        val KEY = stringPreferencesKey("audio_settings")
        val LANGUAGE_KEYS = ConcurrentHashMap<Language, Preferences.Key<String>>()
        fun keyFor(language: Language): Preferences.Key<String> =
            if (language == Language.JAPANESE) KEY
            else LANGUAGE_KEYS.computeIfAbsent(language) { stringPreferencesKey(it.preferenceKey(KEY.name)) }
        val SOURCE_KEYS by lazy { Language.entries.map(::keyFor) }
        val CHOSEN = booleanPreferencesKey("audio_sources_chosen")
        val LEGACY_DEFAULT = listOf(AudioSource(AudioSourceType.JAPANESE_POD_101))
    }
}

/**
 * The values of Japanese's audio key that every language shares ([AudioSettings.autoPlay], [AudioSettings.volume]), for
 * a backup that leaves Japanese out. A value missing from the stored JSON is the default.
 */
object SharedAudioSettings {
    private val names = setOf("autoPlay", "volume")

    /** Japanese's stored settings [raw] with only the shared values. */
    fun only(raw: String): String = runCatching {
        JsonObject(Json.parseToJsonElement(raw).jsonObject.filterKeys { it in names }).toString()
    }.getOrDefault("{}")

    /** Japanese's stored settings [own] (null when not set) with the shared values of [from]. */
    fun with(own: String?, from: String): String = runCatching {
        val kept = own?.let { Json.parseToJsonElement(it).jsonObject.filterKeys { name -> name !in names } }.orEmpty()
        JsonObject(kept + Json.parseToJsonElement(from).jsonObject.filterKeys { it in names }).toString()
    }.getOrElse { own ?: only(from) }
}
