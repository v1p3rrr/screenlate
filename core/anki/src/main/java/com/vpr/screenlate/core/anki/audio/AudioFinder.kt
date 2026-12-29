package com.vpr.screenlate.core.anki.audio

import android.content.Context
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.AudioRegion
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.network.LocalNetwork
import com.vpr.screenlate.core.common.network.OfflineCancellation
import com.vpr.screenlate.core.common.network.OfflineModeException
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ConnectionPool
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** A downloaded pronunciation. */
data class AudioClip(val file: File, val url: String, val extension: String, val offlineGeneration: String? = null)

/**
 * A pronunciation a source offers, not downloaded yet. [id] is stable for the same sources and term.
 *
 * @property url empty for text-to-speech, which has nothing to download.
 * @property name the speaker or file name when the source has one, otherwise empty.
 * @property language the language of the lookup that found it.
 * @property rank how close the recording's title is to the word, in a language whose titles may add vowel marks
 *   (`LanguageSupport.recordingMarks`): 0 the word itself, 1 its vowelled reading, 2 the same letters with other marks.
 *   Clips of all sources are ordered by it first; elsewhere it is 0.
 */
data class AudioCandidate(
    val id: String,
    val sourceIndex: Int,
    val source: AudioSource,
    val url: String,
    val name: String,
    val language: Language,
    val rank: Int = 0,
    val offline: OfflineAudioReference? = null,
) {
    val isSpeech: Boolean get() = source.type == AudioSourceType.TEXT_TO_SPEECH
}

/** What to play for a term. */
sealed interface Pronunciation {
    data class Clip(val clip: AudioClip) : Pronunciation

    /** Read [text] aloud with the system's text-to-speech. */
    data class Speech(val text: String, val language: Language) : Pronunciation {
        companion object {
            /** A word read aloud in the form its language's voices read best (`LanguageSupport.speechText`). */
            fun of(term: String, reading: String, language: Language) =
                Speech(language.support.speechText(term, reading), language)
        }
    }
}

/**
 * A source that failed recently for another reason than having no audio for a word, in a lookup in [language]. A source
 * several languages share fails for each language on its own.
 */
data class AudioSourceFailure(val source: AudioSource, val error: AudioError, val language: Language)

/** Why a word audio lookup or download failed instead of reporting no recording for the word. */
data class AudioLookupFailure(val error: AudioError, val sourceUrl: String = "")

/** Result of [AudioFinder.resolvePronunciation]. */
data class PronunciationLookup(val pronunciation: Pronunciation?, val failure: AudioLookupFailure? = null)

/** Result of [AudioFinder.findCandidates]. */
data class CandidateLookup(val candidates: List<AudioCandidate>, val failure: AudioLookupFailure? = null)

/** Result of [AudioFinder.downloadClip]. */
data class ClipDownload(val clip: AudioClip?, val failure: AudioLookupFailure? = null)

/**
 * Finds word audio in the configured sources. All sources are asked at once, each for at most [sourceTimeoutMs], and
 * the highest one in the list with a clip of the lowest [AudioCandidate.rank] wins. Answers and downloaded clips are
 * kept for [CACHE_MS].
 */
@Singleton
class AudioFinder internal constructor(
    private val directory: File,
    client: OkHttpClient,
    private val settings: AudioSettingsRepository,
    private val sourceTimeoutMs: Long = SOURCE_TIMEOUT_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val isOffline: () -> Boolean = { false },
    private val offlineCollections: OfflineAudioCollections? = null,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        httpClient: OkHttpClient,
        settings: AudioSettingsRepository,
        appSettings: AppSettingsRepository,
        offlineCollections: OfflineAudioCollections,
    ) : this(
        File(context.cacheDir, "audio"),
        httpClient,
        settings,
        isOffline = appSettings::blocksRemoteAccess,
        offlineCollections = offlineCollections,
    )

    /**
     * Every request opens its own connection: some mobile networks freeze a connection to foreign hosting after its
     * first answers, and a request sent over such a kept-open connection hangs.
     */
    private val httpClient = client.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
    private val clipCache = mutableMapOf<ClipKey, Kept<AudioClip?>>()
    private val downloads = ConcurrentHashMap<String, Kept<AudioClip>>()
    private val failures = ConcurrentHashMap<Pair<AudioSource, Language>, FailureRecord>()
    private val json = Json { ignoreUnknownKeys = true }

    private fun isLocal(source: AudioSource): Boolean =
        source.type == AudioSourceType.OFFLINE_COLLECTION ||
            (source.type.hasUrl && LocalNetwork.isLoopbackUrl(source.url))

    /** The first clip of the sources in priority order, for notes; text-to-speech is skipped. */
    suspend fun find(term: String, reading: String, language: Language): AudioClip? =
        find(term, reading, language, settings.current(language).wordSources())

    /** The first clip of [sources] in priority order, for notes; text-to-speech is skipped. */
    suspend fun find(
        term: String,
        reading: String,
        language: Language,
        sources: List<AudioSource>,
    ): AudioClip? = findWithFailure(term, reading, language, sources).first

    private suspend fun findWithFailure(
        term: String,
        reading: String,
        language: Language,
        sources: List<AudioSource>,
    ): Pair<AudioClip?, AudioLookupFailure?> = withContext(Dispatchers.IO) {
        offlineCollections?.ensureLoaded()
        val profile = settings.current(language)
        val requested = if (profile.offlineCollectionsOnly) profile.wordSources() else sources
        val offline = isOffline()
        val generations = offlineCollections?.generations(language).orEmpty()
        val regions = AudioRegion.ordered(profile.regions, language.support.audioRegions)
        val offlineSubSources = profile.offlineSubSources
        // Other sources may have the clip, or no longer have it.
        val key = ClipKey(requested, regions, language, term, reading, generations, offline, offlineSubSources)
        synchronized(clipCache) {
            val kept = clipCache[key]
            if (kept != null && kept.fresh() && kept.value?.file?.isFile != false) return@withContext kept.value to null
            clipCache.remove(key)
        }
        val effectiveSources = if (offline) requested.filter(::isLocal) else requested
        val candidates = effectiveSources.withIndex().filter { it.value.type != AudioSourceType.TEXT_TO_SPEECH }
        val leadingOffline = candidates.takeWhile { it.value.type == AudioSourceType.OFFLINE_COLLECTION }
        var bestLeading: Ranked? = null
        var leadingNormalMiss = false
        for (entry in leadingOffline) {
            val res = firstClip(entry.index, entry.value, term, reading, language, regions, offlineSubSources)
            val ranked = res.getOrNull()
            if (res.isSuccess && ranked == null) leadingNormalMiss = true
            if (ranked != null && (bestLeading == null || ranked.readingRank < bestLeading.readingRank)) {
                bestLeading = ranked
            }
            if (bestLeading?.readingRank == 0) break
        }
        bestLeading?.let { return@withContext it.clip to null }
        if (offline && !profile.offlineCollectionsOnly) {
            cachedClip(term, reading, language)?.let { return@withContext it to null }
        }
        var failed = false
        var normalMiss = leadingNormalMiss
        var firstFailure: AudioLookupFailure? = null
        val started = clock()
        var position = 0
        val asked = candidates.drop(leadingOffline.size)
        if (asked.isEmpty()) {
            val offlineFailure = if (offline && requested.any { !isLocal(it) && it.type != AudioSourceType.TEXT_TO_SPEECH }) {
                AudioLookupFailure(AudioError(AudioError.Kind.OFFLINE_MODE, ""))
            } else {
                null
            }
            return@withContext null to offlineFailure.takeUnless { normalMiss }
        }
        val best = coroutineScope {
            val answers = asked.map { (index, source) ->
                async { firstClip(index, source, term, reading, language, regions, offlineSubSources) }
            }
            var best: Ranked? = null
            var bestIsOffline = false
            for ((n, answer) in answers.withIndex()) {
                val result = answer.await()
                val err = result.exceptionOrNull()
                if (err != null) {
                    failed = true
                    if (firstFailure == null && err !is CancellationException) {
                        firstFailure = AudioLookupFailure(AudioError.of(err), asked[n].value.url)
                    }
                    continue
                }
                val ranked = result.getOrNull()
                if (ranked == null) {
                    normalMiss = true
                    // If we already have a leading offline fallback and just left the contiguous offline run, stop.
                    val nextIsOffline = asked.getOrNull(n + 1)?.value?.type == AudioSourceType.OFFLINE_COLLECTION
                    if (best != null && best.rank == 0 && (!bestIsOffline || !nextIsOffline)) break
                    continue
                }
                val isOfflineSource = asked[n].value.type == AudioSourceType.OFFLINE_COLLECTION
                val improves = best == null ||
                    ranked.rank < best.rank ||
                    (ranked.rank == best.rank && bestIsOffline && isOfflineSource && ranked.readingRank < best.readingRank)
                if (improves) {
                    best = ranked
                    bestIsOffline = isOfflineSource
                    position = n + 1
                }
                // No lower source has a closer clip, unless we are still inside a contiguous offline run with a reading-less match.
                val nextIsOffline = asked.getOrNull(n + 1)?.value?.type == AudioSourceType.OFFLINE_COLLECTION
                if (best.rank == 0 && (!bestIsOffline || best.readingRank == 0 || !nextIsOffline)) break
            }
            // The sources below the one with the clip are not needed; their requests stop.
            answers.forEach { it.cancel() }
            best
        }
        val clip = best?.clip
        val outcome = if (clip != null) "found at source $position of ${asked.size}" else "none in ${asked.size} sources"
        Log.d(TAG, "Audio: $outcome in ${clock() - started} ms")
        // A network error is worth retrying later, also when a failed source might have had a closer clip; "no audio
        // for this word" is not.
        if (!failed || best?.rank == 0) {
            synchronized(clipCache) {
                clipCache.values.removeAll { !it.fresh() }
                clipCache[key] = Kept(clip, clock())
            }
        }
        val failure = if (clip == null && !normalMiss) firstFailure else null
        clip to failure
    }

    /**
     * What to play: a clip of the sources, or text-to-speech when it is the first source or no source has a clip,
     * paired with the first source failure if all queried sources failed.
     * In Forced Offline Mode, remote network requests are skipped: plays cached clip if present, or queries local loopback
     * endpoints, else falls back to text-to-speech.
     */
    suspend fun resolvePronunciation(term: String, reading: String, language: Language): PronunciationLookup {
        val sources = settings.current(language).wordSources()
        val speech = Pronunciation.Speech.of(term, reading, language)
        if (sources.firstOrNull()?.type == AudioSourceType.TEXT_TO_SPEECH) return PronunciationLookup(speech)
        if (withContext(Dispatchers.IO) { isOffline() }) {
            findWithFailure(term, reading, language, sources).first?.let { return PronunciationLookup(Pronunciation.Clip(it)) }
            return PronunciationLookup(speech)
        }
        val (clip, failure) = findWithFailure(term, reading, language, sources)
        if (clip != null) return PronunciationLookup(Pronunciation.Clip(clip))
        if (sources.any { it.type == AudioSourceType.TEXT_TO_SPEECH }) return PronunciationLookup(speech)
        return PronunciationLookup(null, failure)
    }

    /** What to play: a clip of the sources, or text-to-speech when it is the first source or no source has a clip. */
    suspend fun pronunciation(term: String, reading: String, language: Language): Pronunciation? =
        resolvePronunciation(term, reading, language).pronunciation

    fun collectionVersions(language: Language): List<String> =
        offlineCollections?.installed?.value.orEmpty()
            .filter { it.available && it.collection.language == language }.map { it.collection.generation }

    fun offlineCollectionCount(language: Language): Int =
        offlineCollections?.installed?.value.orEmpty()
            .count { it.available && it.collection.language == language }

    suspend fun canReuse(clip: AudioClip, language: Language): Boolean {
        if (!clip.file.isFile) return false
        val generation = clip.offlineGeneration ?: return !settings.current(language).offlineCollectionsOnly
        return withContext(Dispatchers.IO) { generation in offlineCollections?.generations(language).orEmpty() }
    }

    private fun termKey(term: String, reading: String): String =
        sha256("$term\n$reading".toByteArray()).take(16)

    private fun cachedClip(term: String, reading: String, language: Language): AudioClip? {
        synchronized(clipCache) {
            val entry = clipCache.entries.firstOrNull { (key, kept) ->
                key.term == term && key.reading == reading && key.language == language && kept.fresh() &&
                    kept.value?.file?.isFile == true && kept.value.offlineGeneration == null
            }
            if (entry?.value?.value != null) return entry.value.value
        }
        if (!directory.exists()) return null
        val prefix = "${termKey(term, reading)}_"
        val diskFile = directory.listFiles()?.firstOrNull { it.name.startsWith(prefix) && !it.name.endsWith(".meta") && it.length() > 0 }
        if (diskFile != null) {
            val metaFile = File(directory, "${diskFile.nameWithoutExtension}.meta")
            val url = if (metaFile.exists()) metaFile.readText() else ""
            val clip = AudioClip(diskFile, url, diskFile.extension.ifEmpty { "mp3" })
            synchronized(clipCache) {
                clipCache[ClipKey(emptyList(), emptyList(), language, term, reading)] = Kept(clip, clock())
            }
            return clip
        }
        return null
    }

    /**
     * Everything the sources offer for a term, in priority order with clips by [AudioCandidate.rank] first, or the first
     * failure when no source offered anything and every queried source failed.
     */
    suspend fun findCandidates(
        term: String,
        reading: String,
        language: Language,
        sources: List<AudioSource>? = null,
    ): CandidateLookup = withContext(Dispatchers.IO) {
        offlineCollections?.ensureLoaded()
        val profile = settings.current(language)
        val requested = if (profile.offlineCollectionsOnly) {
            profile.wordSources()
        } else {
            (sources ?: profile.wordSources()).filter { it.type != AudioSourceType.OFFLINE_COLLECTION || it.enabled }
        }
        if (isOffline()) {
            val cached = if (profile.offlineCollectionsOnly) null else cachedClip(term, reading, language)
            val asked = requested.withIndex()
            val result = mutableListOf<AudioCandidate>()
            if (cached != null) {
                val candidateSource = AudioSource(AudioSourceType.URL, cached.url)
                result.add(AudioCandidate("offline:0", 0, candidateSource, cached.url, cached.file.name, language))
            }
            val localAsked = asked.filter { isLocal(it.value) }
            var firstLocalFailure: AudioLookupFailure? = null
            var localNormalMiss = false
            if (localAsked.isNotEmpty()) {
                val regions = AudioRegion.ordered(profile.regions, language.support.audioRegions)
                val localResults = coroutineScope {
                    localAsked.map { (index, source) ->
                        async { candidatesResult(index, source, term, reading, language, regions, profile.offlineSubSources) }
                    }.awaitAll()
                }
                val localClips = mutableListOf<AudioCandidate>()
                for ((i, res) in localResults.withIndex()) {
                    val err = res.exceptionOrNull()
                    if (err != null) {
                        if (firstLocalFailure == null && err !is CancellationException) {
                            firstLocalFailure = AudioLookupFailure(AudioError.of(err), localAsked[i].value.url)
                        }
                    } else {
                        val list = res.getOrNull().orEmpty()
                        if (list.isEmpty()) localNormalMiss = true
                        else localClips.addAll(list)
                    }
                }
                result.addAll(orderOfflineRunsByReadingRank(localClips).sortedBy { it.rank })
                if (requested.firstOrNull()?.type == AudioSourceType.OFFLINE_COLLECTION && cached != null) {
                    result.add(result.removeAt(0))
                }
            }
            for ((index, source) in asked) {
                if (source.type == AudioSourceType.TEXT_TO_SPEECH) {
                    result.add(AudioCandidate("$index:0", index, source, "", "", language))
                }
            }
            val failure = when {
                result.isNotEmpty() -> null
                localAsked.isNotEmpty() -> if (localNormalMiss) null else firstLocalFailure
                asked.any { it.value.type != AudioSourceType.TEXT_TO_SPEECH } ->
                    AudioLookupFailure(AudioError(AudioError.Kind.OFFLINE_MODE, ""))
                else -> null
            }
            return@withContext CandidateLookup(result, failure)
        }
        val regions = AudioRegion.ordered(profile.regions, language.support.audioRegions)
        val askedSources = requested.withIndex().toList()
        val results = coroutineScope {
            askedSources.map { (index, source) ->
                async { candidatesResult(index, source, term, reading, language, regions, profile.offlineSubSources) }
            }.awaitAll()
        }
        val found = mutableListOf<AudioCandidate>()
        var firstFailure: AudioLookupFailure? = null
        var normalMiss = false
        for ((i, res) in results.withIndex()) {
            val err = res.exceptionOrNull()
            if (err != null) {
                if (firstFailure == null && err !is CancellationException) {
                    firstFailure = AudioLookupFailure(AudioError.of(err), askedSources[i].value.url)
                }
            } else {
                val list = res.getOrNull().orEmpty()
                if (list.isEmpty()) normalMiss = true
                else found.addAll(list)
            }
        }
        if (found.isEmpty()) {
            return@withContext CandidateLookup(emptyList(), if (normalMiss) null else firstFailure)
        }
        // Clips by rank, as [find] takes them; text to speech keeps its place.
        val clips = orderOfflineRunsByReadingRank(found.filterNot { it.isSpeech }).sortedBy { it.rank }.iterator()
        CandidateLookup(found.map { if (it.isSpeech) it else clips.next() }, null)
    }

    /**
     * Everything the sources offer for a term, in priority order with clips by [AudioCandidate.rank] first, for
     * choosing a clip or testing sources. Lists are fetched, from all sources at once; clips are downloaded only by [download]. Sources
     * that fail are skipped.
     */
    suspend fun candidates(
        term: String,
        reading: String,
        language: Language,
        sources: List<AudioSource>? = null,
    ): List<AudioCandidate> = findCandidates(term, reading, language, sources).candidates

    /** Downloads a candidate and returns any error that prevented fetching it. */
    suspend fun downloadClip(candidate: AudioCandidate, term: String, reading: String): ClipDownload {
        if (candidate.isSpeech) return ClipDownload(null, null)
        return withContext(Dispatchers.IO) {
            candidate.offline?.let { return@withContext ClipDownload(materializeOffline(it)) }
            if (settings.current(candidate.language).offlineCollectionsOnly) return@withContext ClipDownload(null)
            val result = attempt(candidate.source, candidate.language) {
                downloadChecked(candidate, term, reading, Deadline())
            }
            val err = result.exceptionOrNull()
            if (err != null) {
                return@withContext ClipDownload(null, AudioLookupFailure(AudioError.of(err), candidate.source.url))
            }
            val clip = result.getOrNull()
            if (clip == null && isOffline() && !LocalNetwork.isLoopbackUrl(candidate.url)) {
                return@withContext ClipDownload(
                    null,
                    AudioLookupFailure(AudioError(AudioError.Kind.OFFLINE_MODE, ""), candidate.source.url),
                )
            }
            failures.remove(candidate.source to candidate.language)
            ClipDownload(clip, null)
        }
    }

    /** Downloads a candidate; null when it is missing, a placeholder, or text-to-speech. */
    suspend fun download(candidate: AudioCandidate, term: String, reading: String): AudioClip? =
        downloadClip(candidate, term, reading).clip

    /**
     * What one source offers for a term, or why it failed, for testing a source in the settings. A URL source's
     * answer is downloaded here, so a page or a source list instead of a clip shows in the test, not only on playing.
     */
    suspend fun test(source: AudioSource, term: String, reading: String, language: Language): Result<List<AudioCandidate>> =
        withContext(Dispatchers.IO) {
            val settings = settings.current(language)
            if (settings.offlineCollectionsOnly && source.type !in settings.wordSources().map { it.type }) {
                return@withContext Result.failure(OfflineModeException())
            }
            val deadline = Deadline()
            val regions = AudioRegion.ordered(settings.regions, language.support.audioRegions)
            attempt(source, language) {
                val candidates = candidatesOf(0, source, term, reading, language, regions, deadline, settings.offlineSubSources)
                if (source.type != AudioSourceType.URL) candidates
                else candidates.filter { downloadChecked(it, term, reading, deadline) != null }
            }.onSuccess { failures.remove(source to language) }
        }

    /**
     * Sources with an active, non-expired failure warning, e.g. a local server that is not running or a misconfigured
     * URL, once per language whose lookups they failed in.
     */
    fun recentFailures(): List<AudioSourceFailure> {
        val now = clock()
        return buildList {
            for ((key, record) in failures) {
                if (record.isExpired(now)) failures.remove(key, record)
                else if (record.active) add(record.failure)
            }
        }
    }

    fun clearFailures() = failures.clear()

    /** Fails when the source could not be asked, also without a network, which [note] does not count as a failure. */
    private suspend fun firstClip(
        index: Int,
        source: AudioSource,
        term: String,
        reading: String,
        language: Language,
        regions: List<AudioRegion>,
        offlineSubSources: List<String>,
    ): Result<Ranked?> {
        val deadline = Deadline()
        return attempt(source, language) {
            val candidates = candidatesOf(index, source, term, reading, language, regions, deadline, offlineSubSources)
            candidates.firstNotNullOfOrNull { candidate ->
                downloadChecked(candidate, term, reading, deadline)?.let {
                    Ranked(it, candidate.rank, candidate.offline?.readingRank ?: 0)
                }
            }
        }.onSuccess { failures.remove(source to language) }
    }

    private suspend fun candidatesResult(
        index: Int,
        source: AudioSource,
        term: String,
        reading: String,
        language: Language,
        regions: List<AudioRegion>,
        offlineSubSources: List<String>,
    ): Result<List<AudioCandidate>> = attempt(source, language) {
        candidatesOf(index, source, term, reading, language, regions, Deadline(), offlineSubSources)
    }.onSuccess { failures.remove(source to language) }

    /**
     * Runs requests of [source] for a lookup in [language] and notes a failure. A request cancelled because its answer
     * is no longer needed fails too, which is not the source's fault: the cancellation is passed on instead.
     */
    private suspend fun <T> attempt(source: AudioSource, language: Language, block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        note(source, language, e)
        Result.failure(e)
    }

    private fun note(source: AudioSource, language: Language, error: Throwable) {
        Log.i(TAG, "Audio source ${source.type} failed", error.redacted())
        // Without a network or in offline mode every source fails; that is not a setup problem.
        if (error is UnknownHostException || error is OfflineModeException) return
        val now = clock()
        val immediate = error.isImmediateAudioFailure
        val entry = AudioSourceFailure(source, AudioError.of(error), language)
        failures.compute(source to language) { _, current ->
            if (current == null || current.isExpired(now)) {
                FailureRecord(count = 1, firstFailureAt = now, latestFailureAt = now, active = immediate, failure = entry)
            } else {
                val nextCount = current.count + 1
                FailureRecord(
                    count = nextCount,
                    firstFailureAt = current.firstFailureAt,
                    latestFailureAt = now,
                    active = current.active || immediate || nextCount >= FAILURE_THRESHOLD,
                    failure = entry,
                )
            }
        }
    }

    private suspend fun candidatesOf(
        index: Int,
        source: AudioSource,
        term: String,
        reading: String,
        language: Language,
        regions: List<AudioRegion>,
        deadline: Deadline,
        offlineSubSources: List<String>,
    ): List<AudioCandidate> {
        fun candidates(found: List<AudioPages.Found>) =
            found.mapIndexed { n, it -> AudioCandidate("$index:$n", index, source, it.url, it.name, language, it.rank) }
        val marks = language.support.recordingMarks
        return when (source.type) {
            AudioSourceType.OFFLINE_COLLECTION ->
                offlineCollections?.matches(index, source, term, reading, language, offlineSubSources).orEmpty()
            AudioSourceType.JAPANESE_POD_101 -> {
                val kana = reading.ifEmpty { term }
                val url = buildString {
                    append("https://assets.languagepod101.com/dictionary/japanese/audiomp3.php?kana=")
                    append(encode(kana))
                    if (term != kana) append("&kanji=").append(encode(term))
                }
                listOf(AudioCandidate("$index:0", index, source, url, "", language))
            }
            AudioSourceType.LANGUAGE_POD_101 -> {
                val form = FormBody.Builder()
                    .add("post", "dictionary_reference")
                    .add("match_type", "exact")
                    .add("search_query", term)
                    .add("vulgar", "true")
                    .build()
                val html = fetch(request(LANGUAGE_POD_SEARCH).post(form).build(), deadline, allowHtml = true)
                candidates(AudioPages.languagePod(html, term, reading))
            }
            AudioSourceType.JISHO -> {
                val url = "https://jisho.org/search/".toHttpUrl().newBuilder().addPathSegment(term).build()
                candidates(AudioPages.jisho(fetch(request(url).build(), deadline, allowHtml = true), term, reading))
            }
            AudioSourceType.LINGUA_LIBRE -> {
                val title = language.support.linguaLibreTitle(term.nfc())
                val items = language.support.linguaLibreItems
                val variants = language.support.linguaLibreCharacterVariants
                val files = commonsFiles(AudioPages.linguaLibreSearch(title, items, marks, language.caseLocale, variants), deadline)
                candidates(AudioPages.linguaLibre(files, title, items, marks, reading.nfc(), variants))
            }
            AudioSourceType.WIKTIONARY -> {
                val files = coroutineScope {
                    language.support.recordings(term.nfc(), reading.nfc()).distinct().map { (prefix, title) ->
                        async {
                            val search = AudioPages.wiktionarySearch(title, prefix, regions, marks, language.caseLocale)
                            val found = commonsFiles(search, deadline)
                            AudioPages.wiktionary(found, title, reading.nfc(), prefix, regions, marks)
                        }
                    }.awaitAll().flatten().distinctBy { it.name }
                }
                candidates(files.sortedBy { it.rank })
            }
            AudioSourceType.TEXT_TO_SPEECH -> listOf(AudioCandidate("$index:0", index, source, "", "", language))
            AudioSourceType.URL ->
                listOf(AudioCandidate("$index:0", index, source, expand(source.url, term, reading, language), "", language))
            AudioSourceType.CUSTOM_JSON -> {
                val listUrl = expand(source.url, term, reading, language).toHttpUrl()
                val body = fetch(request(listUrl).build(), deadline, allowHtml = true)
                val items = try {
                    json.parseToJsonElement(body).jsonObject["audioSources"]?.jsonArray.orEmpty().map { item ->
                        val url = item.jsonObject["url"]?.jsonPrimitive?.contentOrNull
                        url to item.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    }
                } catch (e: IllegalArgumentException) {
                    // Also covers SerializationException: not JSON, or JSON of another shape.
                    throw NotAudioListException(e)
                }
                items
                    .mapNotNull { (url, name) ->
                        url ?: return@mapNotNull null
                        (listUrl.resolve(url)?.let { fromListHost(it, listUrl) }?.toString() ?: url) to name
                    }
                    .mapIndexed { n, (url, name) -> AudioCandidate("$index:$n", index, source, url, name, language) }
            }
        }
    }

    /** Titles and file URLs of Wikimedia Commons files matching a search. */
    private suspend fun commonsFiles(search: String, deadline: Deadline): List<Pair<String, String>> {
        val searchUrl = COMMONS_API.toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("format", "json")
            .addQueryParameter("list", "search")
            .addQueryParameter("srsearch", search)
            .addQueryParameter("srnamespace", "6")
            .addQueryParameter("srlimit", COMMONS_LIMIT.toString())
            .build()
        val titles = AudioPages.commonsTitles(json.parseToJsonElement(fetch(request(searchUrl).build(), deadline)))
        if (titles.isEmpty()) return emptyList()
        val infoUrl = COMMONS_API.toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("format", "json")
            .addQueryParameter("prop", "imageinfo")
            .addQueryParameter("iiprop", "url")
            .addQueryParameter("titles", titles.joinToString("|"))
            .build()
        return AudioPages.commonsUrls(json.parseToJsonElement(fetch(request(infoUrl).build(), deadline)), titles).toList()
    }

    private suspend fun downloadChecked(candidate: AudioCandidate, term: String, reading: String, deadline: Deadline): AudioClip? =
        if (candidate.offline != null) materializeOffline(candidate.offline)
        else download(candidate.url, term, reading, deadline, listIsError = candidate.source.type == AudioSourceType.URL)
            ?.takeUnless {
                candidate.source.type == AudioSourceType.JAPANESE_POD_101 && sha256(it.file) == JPOD_PLACEHOLDER_SHA256
            }

    /**
     * Null when the server has no such clip (4xx other than 429, or a non-audio answer); throws for server,
     * rate-limit (429), and network errors, and when [listIsError] for a Yomitan source list, which a URL source
     * mistaken for a "Custom URL (JSON)" one gets. A clip downloaded in the last [CACHE_MS] is not downloaded again.
     */
    private fun materializeOffline(reference: OfflineAudioReference): AudioClip? = try {
        offlineCollections?.materialize(reference)
    } catch (_: IOException) {
        null
    }

    private suspend fun download(url: String, term: String, reading: String, deadline: Deadline, listIsError: Boolean): AudioClip? {
        val key = "$term\n$reading\n$url"
        downloads[key]?.let { kept -> if (kept.fresh() && kept.value.file.exists()) return kept.value }
        val termKey = termKey(term, reading)
        val urlKey = sha256(url.toByteArray()).take(8)
        if (isOffline()) {
            val diskFile = directory.listFiles()?.firstOrNull {
                it.name.startsWith("${termKey}_$urlKey.") && !it.name.endsWith(".meta") && it.length() > 0
            } ?: if (url.isEmpty()) directory.listFiles()?.firstOrNull {
                it.name.startsWith("${termKey}_") && !it.name.endsWith(".meta") && it.length() > 0
            } else null
            if (diskFile != null) {
                val extension = diskFile.extension.ifEmpty { "mp3" }
                val clip = AudioClip(diskFile, url, extension)
                downloads.values.removeAll { !it.fresh() }
                downloads[key] = Kept(clip, clock())
                return clip
            }
            if (!LocalNetwork.isLoopbackUrl(url)) return null
        }
        val clip = execute(request(url).build(), deadline) { response ->
            if (response.code >= 500 || response.code == 429) throw HttpStatusException(response.code)
            if (!response.isSuccessful) return@execute null
            val contentType = response.header("Content-Type").orEmpty()
            if (contentType.startsWith("text/") || contentType.contains("json")) {
                if (listIsError && isSourceList(response)) throw SourceListException()
                return@execute null
            }
            // A word clip is small; a stream or a large file from a mistyped URL is not read into memory.
            if (response.body.contentLength() > MAX_CLIP_BYTES) return@execute null
            val body = response.body.source()
            if (body.request(MAX_CLIP_BYTES + 1)) return@execute null
            val bytes = body.buffer.readByteArray()
            if (bytes.isEmpty()) return@execute null
            val extension = extensionFor(contentType, url)
            // The system clears the cache directory when storage runs low, also while the app runs.
            directory.mkdirs()
            val file = File(directory, "${termKey}_$urlKey.$extension")
            publishAudioCacheFile(file) { it.writeBytes(bytes) }
            publishAudioCacheFile(File(directory, "${termKey}_$urlKey.meta")) { it.writeText(url) }
            pruneDiskCacheIfDue()
            AudioClip(file, url, extension)
        }
        if (clip != null) {
            downloads.values.removeAll { !it.fresh() }
            downloads[key] = Kept(clip, clock())
        }
        return clip
    }

    @Volatile
    private var lastDiskPruneAt = Long.MIN_VALUE

    /** Prunes expired or oversized cached clips under [directory] at most once per [DISK_PRUNE_INTERVAL_MS]; leaves subdirectories untouched. */
    internal fun pruneDiskCacheIfDue() {
        val now = clock()
        val previous = lastDiskPruneAt
        if (previous != Long.MIN_VALUE && now - previous < DISK_PRUNE_INTERVAL_MS) return
        synchronized(clipCache) {
            if (lastDiskPruneAt != Long.MIN_VALUE && now - lastDiskPruneAt < DISK_PRUNE_INTERVAL_MS) return
            lastDiskPruneAt = now
        }
        val files = directory.listFiles()?.filter { it.isFile } ?: return
        val cutoff = now - DISK_CACHE_TTL_MS
        val kept = ArrayList<Triple<File, Long, Long>>(files.size)
        var totalBytes = 0L
        for (file in files) {
            val modified = file.lastModified()
            if (modified < cutoff) {
                file.delete()
            } else {
                val len = file.length()
                kept += Triple(file, modified, len)
                totalBytes += len
            }
        }
        if (totalBytes <= DISK_CACHE_MAX_BYTES) return
        kept.sortBy { it.second }
        for ((file, _, len) in kept) {
            if (totalBytes <= DISK_CACHE_MAX_BYTES) break
            if (file.delete()) totalBytes -= len
        }
    }

    /** Whether an answer is Yomitan's `audioSourceList`, with or without its `type`. */
    private fun isSourceList(response: Response): Boolean {
        val body = response.body.source()
        if (body.request(MAX_LIST_BYTES + 1)) return false
        val answer = runCatching { json.parseToJsonElement(body.buffer.readUtf8()) }.getOrNull()
        return (answer as? JsonObject)?.get("audioSources") is JsonArray
    }

    private suspend fun fetch(request: Request, deadline: Deadline, allowHtml: Boolean = false): String =
        execute(request, deadline) { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            if (!allowHtml && (contentType.startsWith("text/html") || contentType.startsWith("application/xhtml+xml"))) {
                throw IOException("Unexpected HTML response")
            }
            if (response.body.contentLength() > MAX_LIST_BYTES) {
                throw IOException("Response exceeds $MAX_LIST_BYTES bytes")
            }
            val source = response.body.source()
            if (source.request(MAX_LIST_BYTES + 1)) {
                throw IOException("Response exceeds $MAX_LIST_BYTES bytes")
            }
            response.body.string()
        }

    /**
     * Runs [request] within the source's [deadline] and reads its answer. Cancelling the coroutine cancels the request,
     * so a source whose answer is no longer needed stops at once instead of when its time is up.
     */
    private suspend fun <T> execute(request: Request, deadline: Deadline, read: (Response) -> T): T {
        val left = deadline.leftMs()
        if (left <= 0) throw InterruptedIOException("timeout")
        val cancellation = OfflineCancellation()
        val call = httpClient.newCall(request.newBuilder().tag(OfflineCancellation::class.java, cancellation).build())
        call.timeout().timeout(left, TimeUnit.MILLISECONDS)
        return withContext(Dispatchers.IO) {
            val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use(read)
            } catch (failure: IOException) {
                if (cancellation.canceledByOfflineMode && failure !is OfflineModeException) {
                    throw OfflineModeException(cause = failure)
                }
                throw failure
            } finally {
                canceller.cancel()
            }
        }
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", USER_AGENT)

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("User-Agent", USER_AGENT)

    /** Yomitan's placeholders of a URL template. */
    private fun expand(template: String, term: String, reading: String, language: Language): String =
        template.replace("{term}", encode(term))
            .replace("{reading}", encode(reading.ifEmpty { term }))
            .replace("{language}", encode(language.dictionaryCode))

    /** Commons stores titles in NFC, which also puts vowel marks in one order. */
    private fun String.nfc(): String = Normalizer.normalize(this, Normalizer.Form.NFC)

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun sha256(file: File): String = sha256(file.readBytes())

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private data class ClipKey(
        val sources: List<AudioSource>,
        val regions: List<AudioRegion>,
        val language: Language,
        val term: String,
        val reading: String,
        val generations: List<String> = emptyList(),
        val offline: Boolean = false,
        val offlineSubSources: List<String> = emptyList(),
    )

    /** Tracked error state for a source and language pair. */
    private data class FailureRecord(
        val count: Int,
        val firstFailureAt: Long,
        val latestFailureAt: Long,
        val active: Boolean,
        val failure: AudioSourceFailure,
    ) {
        fun isExpired(now: Long): Boolean =
            if (active) now - latestFailureAt >= FAILURE_EXPIRY_MS
            else now - firstFailureAt > FAILURE_WINDOW_MS
    }

    /** A source's first clip and the [AudioCandidate.rank] of its candidate. */
    private class Ranked(val clip: AudioClip, val rank: Int, val readingRank: Int = 0)

    /**
     * Within each contiguous run of offline candidates, puts exact reading matches (`readingRank == 0`) ahead of
     * reading-less fallbacks (`readingRank == 1`) while preserving the unified source order within each rank.
     */
    private fun orderOfflineRunsByReadingRank(clips: List<AudioCandidate>): List<AudioCandidate> {
        if (clips.size < 2) return clips
        val result = ArrayList<AudioCandidate>(clips.size)
        var i = 0
        while (i < clips.size) {
            if (clips[i].offline == null) {
                result.add(clips[i])
                i++
                continue
            }
            val start = i
            while (i < clips.size && clips[i].offline != null) i++
            if (i - start == 1) {
                result.add(clips[start])
            } else {
                result.addAll(clips.subList(start, i).sortedBy { it.offline?.readingRank ?: 0 })
            }
        }
        return result
    }

    /** A remembered answer and when it was given. */
    private class Kept<T>(val value: T, val at: Long)

    private fun Kept<*>.fresh() = clock() - at < CACHE_MS

    /** The time one source has left; all its requests share it, so it answers or is skipped within [sourceTimeoutMs]. */
    private inner class Deadline {
        private val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(sourceTimeoutMs)

        fun leftMs(): Long = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
    }

    companion object {
        /**
         * The clip file's extension: by content type, else the extension of the URL's file name (a dot in the host or
         * a folder does not count), else mp3.
         */
        internal fun extensionFor(contentType: String, url: String): String = when {
            contentType.contains("mpeg") || contentType.contains("mp3") -> "mp3"
            contentType.contains("ogg") || contentType.contains("opus") -> "ogg"
            contentType.contains("wav") -> "wav"
            contentType.contains("flac") -> "flac"
            contentType.contains("webm") -> "webm"
            contentType.contains("aac") || contentType.contains("mp4") || contentType.contains("m4a") -> "m4a"
            else -> url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")
                .substringAfterLast('/').substringAfterLast('.', "").lowercase()
                .takeIf { it.length in 1..4 && it.all(Char::isLetterOrDigit) }
                ?: "mp3"
        }

        private val LOCAL_HOSTS = setOf("0.0.0.0", "localhost", "127.0.0.1", "::1")

        /**
         * A list from another machine may name its files by a local address such as `0.0.0.0`, which on this device
         * points to the device itself; such files are fetched from the list's scheme, host and port instead.
         */
        internal fun fromListHost(file: HttpUrl, list: HttpUrl): HttpUrl =
            if (file.host !in LOCAL_HOSTS || list.host in LOCAL_HOSTS) file
            else file.newBuilder().scheme(list.scheme).host(list.host).port(list.port).build()

        /** Case rules for a language's file titles: its own (Turkish i and İ). */
        private val Language.caseLocale: Locale get() = Locale.forLanguageTag(support.languageTag)

        private const val TAG = "AudioFinder"
        private const val USER_AGENT = "Screenlate (https://github.com/v1p3rrr/screenlate)"
        private const val LANGUAGE_POD_SEARCH = "https://www.japanesepod101.com/learningcenter/reference/dictionary_post"
        private const val COMMONS_API = "https://commons.wikimedia.org/w/api.php"
        private const val COMMONS_LIMIT = 10
        private const val MAX_CLIP_BYTES = 10L * 1024 * 1024
        private const val MAX_LIST_BYTES = 1024L * 1024

        /** A source that has not answered by then is skipped, so a hanging one does not hold up the others. */
        private const val SOURCE_TIMEOUT_MS = 5_000L

        /** How long a found clip, or "none" for a word, is kept before the sources are asked again. */
        internal const val CACHE_MS = 60_000L

        /** Disk clip cache TTL and size cap for `cacheDir/audio` (leaves `cacheDir/audio/local/` untouched). */
        internal const val DISK_CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000L
        internal const val DISK_CACHE_MAX_BYTES = 50L * 1024 * 1024
        private const val DISK_PRUNE_INTERVAL_MS = 60L * 60 * 1000L

        /** Consecutive transient/network failures required before warning on Home. */
        internal const val FAILURE_THRESHOLD = 2

        /** Window in which consecutive transient failures accumulate toward [FAILURE_THRESHOLD]. */
        internal const val FAILURE_WINDOW_MS = 10 * 60_000L

        /** How long an active Home audio warning remains visible without a new failure or recovery. */
        internal const val FAILURE_EXPIRY_MS = 10 * 60_000L

        /** JapanesePod101 answers unknown words with this "not available" clip (the same check as Yomitan). */
        private const val JPOD_PLACEHOLDER_SHA256 = "ae6398b5a27bc8c0a771df6c907ade794be15518174773c58c7c7ddd17098906"
    }
}
