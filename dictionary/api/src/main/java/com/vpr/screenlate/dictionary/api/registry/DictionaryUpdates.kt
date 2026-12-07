package com.vpr.screenlate.dictionary.api.registry

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.DownloadSourcePreference
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.catalog.outdatedCopies
import com.vpr.screenlate.dictionary.api.imports.DownloadRouteKind
import com.vpr.screenlate.dictionary.api.imports.RevisionOrder
import com.vpr.screenlate.dictionary.api.imports.RouteViolationException
import com.vpr.screenlate.dictionary.api.imports.ScreenlateRoutePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A newer revision of an installed dictionary, found through its Yomitan `indexUrl`, or the current build of a catalog
 * entry for an old copy that cannot update itself.
 */
data class DictionaryUpdate(
    val dictionary: DictionaryEntity,
    val revision: String,
    val downloadUrl: String,
    val entry: CatalogEntry? = null,
    val route: DownloadRouteKind = DownloadRouteKind.ORIGINAL,
    val indexUrl: String? = null,
    val expectedSha256: String? = null,
    val expectedSize: Long? = null,
)

/**
 * Checks installed dictionaries for updates via their `indexUrl` or pinned catalog revisions.
 */
@Singleton
class DictionaryUpdates @Inject constructor(
    private val repository: DictionaryRepository,
    private val httpClient: OkHttpClient,
    private val catalog: DictionaryCatalog,
    private val appSettings: AppSettingsRepository,
) {
    /**
     * Updates for every updatable dictionary and outdated copies the catalog knows ([outdatedCopies]), fetching the
     * latest catalog first unless [entries] is already supplied; entries whose index cannot be read are skipped.
     */
    suspend fun check(entries: List<CatalogEntry>? = null): List<DictionaryUpdate> {
        if (appSettings.offlineMode.first()) return emptyList()
        val preference = appSettings.downloadSource.first()
        val dictionaries = repository.getAll()
        val catalogEntries = entries ?: withContext(Dispatchers.IO) { catalog.entries().last() }
        return RoutedUpdateChecker.checkAll(dictionaries, catalogEntries, httpClient, preference)
    }

    private companion object {
        const val TAG = "DictionaryUpdates"
    }
}

/** Pure routed update checker testable with plain OkHttp / MockWebServer. */
internal object RoutedUpdateChecker {
    private const val TAG = "DictionaryUpdates"
    private val json = Json { ignoreUnknownKeys = true }

    private class CheckOutcome(val update: DictionaryUpdate?)

    suspend fun checkAll(
        dictionaries: List<DictionaryEntity>,
        catalogEntries: List<CatalogEntry>,
        httpClient: OkHttpClient,
        preference: DownloadSourcePreference,
    ): List<DictionaryUpdate> = coroutineScope {
        val updatable = dictionaries.filter { it.updatesItself }
        val outdated = outdatedCopies(catalogEntries, dictionaries)
        val updates = updatable.map { dictionary ->
            val entry = catalogEntries.firstOrNull { it.matches(dictionary) }
            async { checkRouted(dictionary, entry, outdated = false, httpClient = httpClient, preference = preference) }
        }
        val replacements = outdated.map { (dictionary, entry) ->
            async { checkRouted(dictionary, entry, outdated = true, httpClient = httpClient, preference = preference) }
        }
        (updates + replacements)
            .awaitAll()
            .filterNotNull()
            .also { Log.i(TAG, "Checked ${updatable.size} dictionaries and ${outdated.size} old copies, ${it.size} updates") }
    }

    private suspend fun checkRouted(
        dictionary: DictionaryEntity,
        entry: CatalogEntry?,
        outdated: Boolean,
        httpClient: OkHttpClient,
        preference: DownloadSourcePreference,
    ): DictionaryUpdate? {
        if (outdated && entry != null && entry.isPinnedBuild) {
            return checkPinnedBuild(dictionary, entry, httpClient, preference)
        }
        if (preference == DownloadSourcePreference.SCREENLATE_FIRST && entry?.hasMirror == true) {
            return checkMirror(dictionary, entry, outdated, httpClient)?.update
        }
        val original = checkOriginal(dictionary, entry, outdated, httpClient)
        if (original != null) return original.update
        if (preference == DownloadSourcePreference.ORIGINAL_FIRST && entry?.hasMirror == true) {
            return checkMirror(dictionary, entry, outdated, httpClient)?.update
        }
        return null
    }

    private suspend fun checkPinnedBuild(
        dictionary: DictionaryEntity,
        entry: CatalogEntry,
        httpClient: OkHttpClient,
        preference: DownloadSourcePreference,
    ): DictionaryUpdate? {
        if (preference == DownloadSourcePreference.SCREENLATE_FIRST && entry.hasMirror) {
            val mirrorIndexUrl = entry.mirrorIndexUrl
            if (!mirrorIndexUrl.isNullOrBlank()) {
                return checkIndex(
                    dictionary = dictionary,
                    entry = entry,
                    route = DownloadRouteKind.MIRROR,
                    indexUrl = mirrorIndexUrl,
                    fallbackDownloadUrl = entry.mirrorUrl,
                    outdated = false,
                    opaqueAssumedNewer = true,
                    strictMirrorHost = true,
                    pinnedSha256 = entry.mirrorSha256,
                    pinnedSize = entry.mirrorSize.takeIf { it > 0 },
                    httpClient = httpClient,
                )?.update
            }
            val mirrorUrl = entry.mirrorUrl ?: return null
            val mirrorRev = entry.mirrorRevision ?: entry.revision!!
            if (!RevisionOrder.isNewer(dictionary.revision, mirrorRev, opaqueAssumedNewer = true)) return null
            val mirrorMatchesOrigin = entry.mirrorRevision == null || entry.mirrorRevision == entry.revision
            val mirrorSha = entry.mirrorSha256 ?: entry.sha256?.takeIf { mirrorMatchesOrigin }
            val mirrorSize = entry.mirrorSize.takeIf { it > 0 }
                ?: entry.downloadSize.takeIf { mirrorMatchesOrigin && it > 0 && mirrorSha != null }
            return DictionaryUpdate(
                dictionary = dictionary,
                revision = mirrorRev,
                downloadUrl = mirrorUrl,
                entry = entry,
                route = DownloadRouteKind.MIRROR,
                expectedSha256 = mirrorSha,
                expectedSize = mirrorSize,
            )
        }
        return DictionaryUpdate(
            dictionary = dictionary,
            revision = requireNotNull(entry.revision),
            downloadUrl = entry.downloadUrl,
            entry = entry,
            route = DownloadRouteKind.ORIGINAL,
            expectedSha256 = entry.sha256,
            expectedSize = entry.downloadSize.takeIf { it > 0 },
        )
    }

    private suspend fun checkOriginal(
        dictionary: DictionaryEntity,
        entry: CatalogEntry?,
        outdated: Boolean,
        httpClient: OkHttpClient,
    ): CheckOutcome? = checkIndex(
        dictionary = dictionary,
        entry = entry,
        route = DownloadRouteKind.ORIGINAL,
        indexUrl = entry?.indexUrl?.takeIf { outdated } ?: dictionary.indexUrl.orEmpty(),
        fallbackDownloadUrl = entry?.downloadUrl ?: dictionary.downloadUrl,
        outdated = outdated,
        opaqueAssumedNewer = true,
        strictMirrorHost = false,
        pinnedSha256 = null,
        pinnedSize = null,
        httpClient = httpClient,
    )

    private suspend fun checkMirror(
        dictionary: DictionaryEntity,
        entry: CatalogEntry,
        outdated: Boolean,
        httpClient: OkHttpClient,
    ): CheckOutcome? {
        val mirrorIndexUrl = entry.mirrorIndexUrl
        if (!mirrorIndexUrl.isNullOrBlank()) {
            return checkIndex(
                dictionary = dictionary,
                entry = entry,
                route = DownloadRouteKind.MIRROR,
                indexUrl = mirrorIndexUrl,
                fallbackDownloadUrl = entry.mirrorUrl,
                outdated = outdated,
                opaqueAssumedNewer = outdated,
                strictMirrorHost = true,
                pinnedSha256 = entry.mirrorSha256,
                pinnedSize = entry.mirrorSize.takeIf { it > 0 },
                httpClient = httpClient,
            )
        }
        if (!outdated) return CheckOutcome(null)
        val mirrorUrl = entry.mirrorUrl ?: return null
        val rev = entry.mirrorRevision ?: entry.version.orEmpty()
        val sha = entry.mirrorSha256 ?: entry.sha256
        return CheckOutcome(
            DictionaryUpdate(
                dictionary = dictionary,
                revision = rev,
                downloadUrl = mirrorUrl,
                entry = entry,
                route = DownloadRouteKind.MIRROR,
                expectedSha256 = sha,
                expectedSize = entry.mirrorSize.takeIf { it > 0 } ?: entry.downloadSize.takeIf { it > 0 && sha != null },
            ),
        )
    }

    private suspend fun checkIndex(
        dictionary: DictionaryEntity,
        entry: CatalogEntry?,
        route: DownloadRouteKind,
        indexUrl: String,
        fallbackDownloadUrl: String?,
        outdated: Boolean,
        opaqueAssumedNewer: Boolean,
        strictMirrorHost: Boolean,
        pinnedSha256: String?,
        pinnedSize: Long?,
        httpClient: OkHttpClient,
    ): CheckOutcome? = withContext(Dispatchers.IO) {
        if (indexUrl.isBlank()) return@withContext null
        runCatching {
            val client = if (strictMirrorHost) ScreenlateRoutePolicy.strictClient(httpClient, indexUrl) else httpClient
            val index = IndexMoves.follow(
                url = indexUrl,
                validateMove = { moved ->
                    if (strictMirrorHost && !ScreenlateRoutePolicy.isAllowedMirrorUrl(moved, indexUrl)) {
                        throw RouteViolationException("Mirror index move leaves allowed hosts")
                    }
                },
            ) { url -> fetch(dictionary, client, url) } ?: return@runCatching null
            val downloadUrl = index.downloadUrl ?: fallbackDownloadUrl ?: return@runCatching null
            if (strictMirrorHost && !ScreenlateRoutePolicy.isAllowedMirrorUrl(downloadUrl, indexUrl)) {
                throw RouteViolationException("Mirror downloadUrl leaves allowed hosts")
            }
            if (index.revision.isBlank()) return@runCatching null
            val isUpdate = outdated || RevisionOrder.isNewer(dictionary.revision, index.revision, opaqueAssumedNewer)
            if (!isUpdate) return@runCatching CheckOutcome(null)
            val samePinnedMirrorRev = entry?.mirrorRevision != null && index.revision == entry.mirrorRevision
            val expectedSha = pinnedSha256?.takeIf { entry?.mirrorRevision == null || samePinnedMirrorRev }
            val expectedLen = pinnedSize?.takeIf { entry?.mirrorRevision == null || samePinnedMirrorRev }
            Log.i(TAG, "Update for ${dictionary.title}: ${dictionary.revision} → ${index.revision} ($route)")
            CheckOutcome(
                DictionaryUpdate(
                    dictionary = dictionary,
                    revision = index.revision,
                    downloadUrl = downloadUrl,
                    entry = entry,
                    route = route,
                    indexUrl = indexUrl,
                    expectedSha256 = expectedSha,
                    expectedSize = expectedLen,
                ),
            )
        }.onFailure { Log.i(TAG, "Update check for ${dictionary.title} failed: ${it.message}") }.getOrNull()
    }

    private fun fetch(dictionary: DictionaryEntity, client: OkHttpClient, url: String): RemoteIndex? =
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) {
                Log.i(TAG, "Update check for ${dictionary.title} failed: HTTP ${response.code}")
                return@use null
            }
            json.decodeFromString<RemoteIndex>(response.body.string())
        }
}

/** Whether the dictionary can be checked for updates through its own Yomitan `indexUrl`. */
val DictionaryEntity.updatesItself: Boolean
    get() = isUpdatable && !indexUrl.isNullOrBlank()

/** The fields of a remote Yomitan index an update check reads. */
@Serializable
internal data class RemoteIndex(val revision: String = "", val downloadUrl: String? = null, val indexUrl: String? = null)

/**
 * A dictionary that moved keeps its old index online with the new address in `indexUrl` (Wiktionary moved from
 * kty-* to wty-* that way); its revision there is frozen, so the check follows the new address once.
 */
internal object IndexMoves {
    fun follow(url: String, fetch: (String) -> RemoteIndex?): RemoteIndex? = follow(url, {}, fetch)

    fun follow(
        url: String,
        validateMove: (String) -> Unit,
        fetch: (String) -> RemoteIndex?,
    ): RemoteIndex? {
        val first = fetch(url) ?: return null
        val moved = first.indexUrl?.takeIf { it.isNotBlank() && it != url } ?: return first
        validateMove(moved)
        return try {
            fetch(moved) ?: first
        } catch (e: RouteViolationException) {
            throw e
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            first
        }
    }
}
