package com.vpr.screenlate.overlay.install

import android.content.Context
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.hasCode
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.ocr.OcrEngines
import com.vpr.screenlate.core.ocr.model.DeviceOcr
import com.vpr.screenlate.core.ocr.model.InstalledOcrModel
import com.vpr.screenlate.core.ocr.model.OcrModelStore
import com.vpr.screenlate.dictionary.api.catalog.Catalog
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.imports.BundledDictionaries
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.imports.DictionaryImportWorker.Companion.SOURCE_BUNDLED
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.isFor
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.settings.OverlaySettings
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.settings.TextSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Readiness and remaining installations for one language, including optional downloads and failed tasks. */
data class InstallationStatus(
    val language: Language,
    val missing: Set<CatalogCategory>,
    val deviceReady: Boolean,
    val requiresDevice: Boolean,
    val tasks: List<ImportTask>,
    val failures: Int,
    val offlineMode: Boolean = false,
) {
    val dictionaryReady: Boolean get() = missing.none { it != CatalogCategory.OCR_MODEL }
    val scanReady: Boolean get() = missing.isEmpty() && (!requiresDevice || deviceReady)

    /** Only an on-device model keeps a scan from starting, with nothing downloading or failed. */
    val needsDeviceModel: Boolean
        get() = missing.isEmpty() && requiresDevice && !deviceReady && failures == 0 && tasks.isEmpty()

    internal fun messageRes(scanning: Boolean = false): Int = when {
        (if (scanning) scanReady else dictionaryReady) -> R.string.installation_ready
        failures > 0 -> R.string.installation_failed
        tasks.isNotEmpty() -> R.string.installation_running
        scanning && needsDeviceModel -> noDeviceOcrMessageRes(offlineMode)
        else -> R.string.installation_missing
    }

    fun message(context: Context, scanning: Boolean = false): String = context.getString(messageRes(scanning))
}

internal fun noDeviceOcrMessageRes(offlineMode: Boolean): Int =
    if (offlineMode) R.string.overlay_error_no_device_ocr_offline else R.string.overlay_error_no_device_ocr

/** Shared by Home, Search and the overlay; reading readiness never starts downloads or recognition. */
@Singleton
class LanguageInstallation @Inject constructor(
    private val repository: DictionaryRepository,
    private val imports: DictionaryImports,
    private val catalog: DictionaryCatalog,
    private val bundled: BundledDictionaries,
    private val models: OcrModelStore,
    private val device: DeviceOcr,
    private val settings: OverlaySettingsRepository,
    private val appSettings: AppSettingsRepository,
) {
    /**
     * What [language] still needs, updated as dictionaries, imports, models and settings change.
     *
     * @param imageSource the text comes from an image, such as a photo, whatever the overlay's text source: a missing
     *   recognition model counts then even when the overlay reads app text only.
     * @param engines the recognition engines to check in place of the overlay's setting, such as a photo's; on-device
     *   only requires the language's device model.
     */
    fun observe(language: Language, imageSource: Boolean = false, engines: OcrEngines? = null): Flow<InstallationStatus> =
        observeAll(listOf(language), imageSource = imageSource, engines = engines)
            .map { it.getValue(language) }
            .distinctUntilChanged()

    /**
     * Observes readiness for all [languages] in a single shared subscription, reading missing dictionary files and
     * the local catalog once per update instead of once per language.
     */
    fun observeAll(
        languages: List<Language>,
        imageSource: Boolean = false,
        engines: OcrEngines? = null,
    ): Flow<Map<Language, InstallationStatus>> {
        if (languages.isEmpty()) return flowOf(emptyMap())
        val unique = languages.distinct()
        val ocrConfig = combine(
            settings.settings.map { it.textSource to (engines ?: it.ocrEngines) }.distinctUntilChanged(),
            appSettings.offlineMode,
        ) { (textSource, ocrEngines), offline ->
            Triple(textSource, ocrEngines, offline)
        }.distinctUntilChanged()
        return combine(
            combine(repository.dictionaries, repository.registryChanges, repository.integrityChanges) { all, _, _ ->
                val missing = repository.cachedMissingFiles().mapTo(hashSetOf()) { it.id }
                all.filterNot { it.id in missing }
            },
            imports.tasks,
            flow { emit(catalog.localCatalog()) }.flowOn(Dispatchers.IO),
            flow {
                models.ensureInitialized()
                emitAll(models.models)
            },
            ocrConfig,
        ) { dictionaries, tasks, catalog, models, (textSource, ocrEngines, offline) ->
            val effectiveSettings = OverlaySettings(textSource = textSource, ocrEngines = ocrEngines)
            unique.associateWith { language ->
                installationStatus(
                    language,
                    dictionaries,
                    tasks,
                    catalog,
                    models,
                    bundled.language,
                    device.reads(language),
                    effectiveSettings,
                    imageSource,
                    offlineMode = offline,
                )
            }
        }.distinctUntilChanged()
    }

    suspend fun current(language: Language): InstallationStatus = observe(language).first()
}

internal fun installationStatus(
    language: Language,
    dictionaries: List<DictionaryEntity>,
    tasks: List<ImportTask>,
    catalog: Catalog,
    models: List<InstalledOcrModel>,
    bundledLanguage: Language,
    deviceReady: Boolean,
    settings: OverlaySettings,
    imageSource: Boolean = false,
    offlineMode: Boolean = false,
): InstallationStatus {
    val requiresImage = imageSource || settings.textSource != TextSource.APP_TEXT_ONLY
    val own = dictionaries.filter { it.isFor(language) }
    val enabled = own.filter { it.enabled }
    val entries = catalog.entries.filter { it.isFor(language) }
    val missing = catalog.mandatory(language).filterTo(linkedSetOf()) { category ->
        when (category) {
            CatalogCategory.MAIN -> enabled.none { it.termCount > 0 }
            // Any version counts: an installed model keeps working until a newer one replaces it. A model that others
            // require (a text detector shared with other languages) reads nothing alone.
            CatalogCategory.OCR_MODEL -> {
                val required = entries.flatMapTo(hashSetOf()) { it.requires }
                entries.filter { it.isModel && it.model !in required }.none { entry -> models.any { it.id == entry.model } } &&
                    requiresImage
            }
            // Word forms also come with the whole dictionary they are cut from.
            else -> entries.filter { it.category == category }
                .none { entry -> enabled.any { entry.matches(it) || entry.isCutFrom(it) } }
        }
    }
    val names = entries.mapTo(hashSetOf()) { it.title }.apply { own.forEach { add(it.title) } }
    val relevant = tasks.filter { task ->
        if (task.language != null) language.hasCode(task.language)
        else task.name in names || task.titles.any { it in names } || (language == bundledLanguage && (task.source == SOURCE_BUNDLED || task.paused))
    }
    // A retry supersedes the older failed task of the same entry. Completed failures otherwise remain visible.
    val latest = relevant.groupBy { it.catalogEntry ?: it.name }.values.map { it.last() }
    val effectiveEngines = settings.effectiveOcrEngines(offlineMode)
    return InstallationStatus(
        language, missing, deviceReady,
        requiresImage && effectiveEngines == OcrEngines.DEVICE,
        relevant.filterNot { it.finished }, latest.count { it.state == ImportTask.State.FAILED },
        offlineMode,
    )
}
