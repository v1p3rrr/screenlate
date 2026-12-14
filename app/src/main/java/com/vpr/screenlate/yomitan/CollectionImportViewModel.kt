package com.vpr.screenlate.yomitan

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.backup.DetectedFileKind
import com.vpr.screenlate.backup.FileFormatSniffer
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.dictionary.api.imports.CollectionDictionary
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.dictionaryKey
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @property installed a dictionary with this title, or the same one in another revision, is installed here.
 */
data class CollectionItem(val dictionary: CollectionDictionary, val installed: Boolean, val checked: Boolean)

sealed interface CollectionState {
    data object Idle : CollectionState

    data object Scanning : CollectionState

    data class NotCollection(val uri: Uri, val detectedKind: DetectedFileKind) : CollectionState

    /** Queuing the import failed, e.g. the file could not be copied. */
    data object Failed : CollectionState

    /** @property importing the file is being queued (copied first when the app cannot keep access to it). */
    data class Listed(val uri: Uri, val items: List<CollectionItem>, val importing: Boolean = false) : CollectionState

    data class Queued(val count: Int) : CollectionState
}

internal val CollectionState.isImporting: Boolean
    get() = this is CollectionState.Listed && importing

/** A Yomitan dictionary collection export shown as a checklist; only checked dictionaries are imported. */
@HiltViewModel
class CollectionImportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val imports: DictionaryImports,
    private val repository: DictionaryRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow<CollectionState>(CollectionState.Idle)
    val state: StateFlow<CollectionState> = mutableState
    private var scanJob: Job? = null

    fun load(uri: Uri): Boolean {
        if (mutableState.value.isImporting) return false
        scanJob?.cancel()
        mutableState.value = CollectionState.Scanning
        scanJob = viewModelScope.launch {
            val listed = try {
                imports.scanCollection(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (listed.isNullOrEmpty()) {
                val kind = withContext(Dispatchers.IO) { FileFormatSniffer.sniff(context, uri) }
                mutableState.value = CollectionState.NotCollection(uri, kind)
                return@launch
            }
            val installed = repository.getAll()
            val titles = installed.map { it.title }.toSet()
            val keys = installed.map { dictionaryKey(it.title) }.toSet()
            mutableState.value = CollectionState.Listed(
                uri,
                listed.map { dictionary ->
                    val present = dictionary.title in titles || dictionaryKey(dictionary.title) in keys
                    CollectionItem(dictionary, installed = present, checked = !present)
                },
            )
        }
        return true
    }

    fun toggle(title: String) {
        val listed = mutableState.value as? CollectionState.Listed ?: return
        mutableState.value = listed.copy(
            items = listed.items.map { if (it.dictionary.title == title) it.copy(checked = !it.checked) else it },
        )
    }

    fun import() {
        val listed = mutableState.value as? CollectionState.Listed ?: return
        val titles = listed.items.filter { it.checked }.map { it.dictionary.title }.toSet()
        // A second tap while a large file is copied would queue the whole collection again.
        if (titles.isEmpty() || listed.importing) return
        mutableState.value = listed.copy(importing = true)
        viewModelScope.launch {
            mutableState.value = try {
                imports.importCollection(listed.uri, titles)
                CollectionState.Queued(titles.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Queuing the collection import failed", e.redacted())
                CollectionState.Failed
            }
        }
    }

    fun reset() {
        scanJob?.cancel()
        mutableState.value = CollectionState.Idle
    }
}

private const val TAG = "CollectionImport"
