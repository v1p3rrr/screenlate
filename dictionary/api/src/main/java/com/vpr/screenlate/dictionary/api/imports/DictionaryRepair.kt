package com.vpr.screenlate.dictionary.api.imports

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.IntegrityScanSummary
import javax.inject.Inject
import javax.inject.Singleton

/** Restores dictionaries whose files are gone or damaged while their registry entries remain. */
@Singleton
class DictionaryRepair @Inject constructor(
    private val repository: DictionaryRepository,
    private val bundled: BundledDictionaries,
    private val imports: DictionaryImports,
) {
    /**
     * Queues bundled dictionaries with missing files for reinstallation from the APK (they keep their position and
     * enabled state). Returns the other dictionaries with missing files: those need the user to download or import
     * them again, including dictionaries an earlier version bundled and this APK no longer ships.
     */
    suspend fun repair(): List<DictionaryEntity> = repairBundled(repository.missingFiles())

    /**
     * Reinstalls any bundled entries in [damaged] shipped by this APK, returning the remaining damaged entries that
     * need catalog re-download or manual re-import.
     */
    suspend fun repairBundled(damaged: List<DictionaryEntity>): List<DictionaryEntity> {
        val bundledTitles = damaged.filter { it.bundled }.map { it.title }.toSet()
        if (bundledTitles.isEmpty()) return damaged
        val assets = bundled.all().associateWith { bundled.titleOf(it) }.filterValues { it in bundledTitles }
        if (assets.isNotEmpty()) {
            Log.i(TAG, "Reinstalling ${assets.size} bundled dictionaries with missing or damaged files")
            bundled.markForRepair(assets.keys)
            imports.installBundled()
        }
        return damaged.filterNot { it.bundled && it.title in assets.values }
    }

    /** Whether any entry in [dictionary] can be repaired directly from the APK bundle in this app version. */
    suspend fun isRepairableFromBundle(dictionary: DictionaryEntity): Boolean =
        dictionary.bundled && bundled.all().any { bundled.titleOf(it) == dictionary.title }

    suspend fun verifyIntegrity(): IntegrityScanSummary = repository.verifyIntegrity()

    private companion object {
        const val TAG = "DictionaryRepair"
    }
}
