package com.vpr.screenlate.audio

import android.content.Context
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollection
import com.vpr.screenlate.core.anki.audio.OfflineAudioRelease
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class CatalogAudioPack(
    val id: String,
    val name: String,
    val language: Language,
    val revision: Long,
    val bytes: Long,
    val sha256: String,
    val commit: String,
    val file: String,
) {
    val archiveUrl get() = "$HOST/$commit/audio/$file"
    val creditsUrl get() = "$HOST/$commit/audio/$file.NOTICE.txt"

    internal val release: OfflineAudioRelease get() = OfflineAudioRelease(id, revision, commit, file, sha256)

    internal fun valid(): Boolean = id.matches(SLUG) && revision > 0 && bytes in 1..MAX_PACK_SIZE &&
        commit.matches(COMMIT) && sha256.matches(SHA256) && file.matches(FILE) && name.length in 1..100

    internal companion object {
        fun installed(pack: OfflineAudioCollection): CatalogAudioPack? = pack.release?.let { release ->
            CatalogAudioPack(release.id, pack.name, pack.language, release.revision, pack.bytes, release.sha256, release.commit, release.file)
                .takeIf(CatalogAudioPack::valid)
        }

        const val HOST = "https://huggingface.co/datasets/vprlol/screenlate-dictionaries/resolve"
        private const val MAX_PACK_SIZE = 8L * 1024 * 1024 * 1024
        private val SLUG = Regex("[a-z0-9][a-z0-9-]{0,62}")
        private val COMMIT = Regex("[a-f0-9]{40}")
        private val SHA256 = Regex("[a-f0-9]{64}")
        private val FILE = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,125}\\.db")
    }
}

@Singleton
class OfflineAudioCatalog @Inject constructor(
    @ApplicationContext private val context: Context,
    private val httpClient: OkHttpClient,
    private val settings: AppSettingsRepository,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheFile = File(context.noBackupFilesDir, "offline-audio-catalog.json")
    private val _packs = MutableStateFlow<List<CatalogAudioPack>>(emptyList())
    val packs = _packs.asStateFlow()
    private var loaded = false

    suspend fun loadBundled() = withContext(Dispatchers.IO) {
        synchronized(this@OfflineAudioCatalog) {
            if (loaded) return@synchronized
            val bundled = context.assets.open("offline-audio-catalog.json").bufferedReader().use { parse(it.readText()) }
            val cached = runCatching {
                if (cacheFile.isFile) parse(cacheFile.readText()) else emptyList()
            }.getOrDefault(emptyList())
            val bundledById = bundled.associateBy { it.id }
            val validCached = cached.filter { it.id !in bundledById || bundledById[it.id]?.language == it.language }
            _packs.value = merge(bundled, validCached)
            loaded = true
        }
    }

    suspend fun update() = withContext(Dispatchers.IO) {
        loadBundled()
        if (settings.offlineMode.first()) throw IOException("Offline mode")
        val request = Request.Builder().url("${CatalogAudioPack.HOST}/main/audio/catalog.json").build()
        val remote = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Audio catalog unavailable")
            val source = response.body.source()
            if (source.request(MAX_CATALOG_SIZE + 1)) throw IOException("Audio catalog too large")
            parse(source.readUtf8())
        }
        synchronized(this@OfflineAudioCatalog) {
            val current = _packs.value.associateBy { it.id }
            if (remote.any { it.id in current && current[it.id]?.language != it.language }) {
                throw IOException("An audio collection changed language")
            }
            val merged = merge(_packs.value, remote)
            _packs.value = merged
            runCatching {
                val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                tmp.writeText(json.encodeToString(merged))
                if (!tmp.renameTo(cacheFile)) {
                    cacheFile.delete()
                    if (!tmp.renameTo(cacheFile)) tmp.delete()
                }
            }
        }
    }

    private fun merge(base: List<CatalogAudioPack>, incoming: List<CatalogAudioPack>): List<CatalogAudioPack> =
        (base + incoming).groupBy { it.id }.values.map { versions -> versions.maxBy { it.revision } }

    private fun parse(text: String): List<CatalogAudioPack> {
        val entries = json.decodeFromString<List<CatalogAudioPack>>(text)
        if (entries.map { it.id }.distinct().size != entries.size || entries.any { !it.valid() }) {
            throw IOException("Invalid audio catalog")
        }
        return entries
    }

    private companion object {
        const val MAX_CATALOG_SIZE = 256L * 1024
    }
}
