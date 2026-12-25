package com.vpr.screenlate.core.anki

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.ichi2.anki.FlashCardsContract
import com.ichi2.anki.api.AddContentApi
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class AnkiAvailability { NOT_INSTALLED, NO_PERMISSION, READY }

data class AnkiDeck(val id: Long, val name: String)

data class AnkiModel(val id: Long, val name: String)

/** A note found by the duplicate check. */
data class ExistingNote(
    val id: Long,
    val modelId: Long,
    val fields: List<String>,
    val deckIds: Set<Long> = emptySet(),
)

/**
 * Access to AnkiDroid through its content provider API. All calls block on IPC and run on [Dispatchers.IO].
 *
 * Needs the `com.ichi2.anki.permission.READ_WRITE_DATABASE` runtime permission, which only an activity can request.
 */
@Singleton
class AnkiDroid @Inject constructor(@ApplicationContext private val context: Context) : AnkiBackend {
    private val api by lazy { AddContentApi(context) }
    private val audioTransfer by lazy { AnkiAudioTransfer(mediaDirectoryPath(context)) }

    override fun availability(): AnkiAvailability = when {
        AddContentApi.getAnkiDroidPackageName(context) == null -> AnkiAvailability.NOT_INSTALLED
        ContextCompat.checkSelfPermission(context, PERMISSION) != PackageManager.PERMISSION_GRANTED ->
            AnkiAvailability.NO_PERMISSION
        else -> AnkiAvailability.READY
    }

    // Queries return empty results instead of throwing: AnkiDroid's provider throws for ids that no longer exist,
    // e.g. after the user switched collections or deleted a note type.

    override suspend fun decks(): List<AnkiDeck> = query {
        val decks = api.deckList.orEmpty().map { (id, name) -> AnkiDeck(id, name) }
        withDefaultDeck(decks).sortedBy { it.name.lowercase() }
    }

    override suspend fun models(): List<AnkiModel> = query {
        api.modelList.orEmpty().map { (id, name) -> AnkiModel(id, name) }.sortedBy { it.name.lowercase() }
    }

    override suspend fun fields(modelId: Long): List<String> = query { api.getFieldList(modelId)?.toList().orEmpty() }

    override suspend fun addNote(modelId: Long, deckId: Long, fields: List<String>, tags: Set<String>): Long? =
        io { api.addNote(modelId, deckId, fields.toTypedArray(), tags) }

    override suspend fun updateNote(noteId: Long, fields: List<String>, tags: Set<String>): Boolean = io {
        api.updateNoteFields(noteId, fields.toTypedArray()) && api.updateNoteTags(noteId, tags)
    }

    /**
     * Notes whose first field equals [firstField] (AnkiDroid compares the field checksum, so HTML must match
     * exactly), limited to [modelIds] and to the decks of [scope] relative to [deckId].
     */
    override suspend fun findDuplicates(
        firstField: String,
        modelIds: List<Long>,
        scope: DuplicateScope,
        deckId: Long,
    ): List<ExistingNote> = findDuplicatesOrNull(firstField, modelIds, scope, deckId).orEmpty()

    override suspend fun findDuplicatesOrNull(
        firstField: String,
        modelIds: List<Long>,
        scope: DuplicateScope,
        deckId: Long,
    ): List<ExistingNote>? = queryOrNull {
        val candidates = mutableListOf<ExistingNote>()
        for (modelId in modelIds) {
            val found = api.findDuplicateNotes(modelId, firstField) ?: return@queryOrNull null
            for (note in found) {
                val decks = noteDecksOrNull(note.id) ?: return@queryOrNull null
                candidates += ExistingNote(note.id, modelId, note.fields.toList(), decks)
            }
        }
        if (candidates.isEmpty() || scope == DuplicateScope.COLLECTION) return@queryOrNull candidates
        val decks = scopeDecksOrNull(scope, deckId) ?: return@queryOrNull null
        candidates.filter { note -> note.deckIds.any { it in decks } }
    }

    /**
     * Copies [file] into AnkiDroid's media folder. Returns the markup AnkiDroid produced for it
     * (`<img src="…">` or `[sound:…]`), or null on failure.
     */
    override suspend fun addMedia(file: File, preferredName: String, kind: MediaKind): String? =
        if (kind == MediaKind.AUDIO) {
            audioTransfer.copy(file) { sendMedia(it, preferredName, kind) }
        } else {
            io { sendMedia(file, preferredName, kind) }
        }

    private fun sendMedia(file: File, preferredName: String, kind: MediaKind): String? {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}$AUTHORITY_SUFFIX", file)
        val ankiPackage = AddContentApi.getAnkiDroidPackageName(context) ?: return null
        context.grantUriPermission(ankiPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            api.addMediaFromUri(uri, preferredName, kind.mimeType)
        } finally {
            context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Opens AnkiDroid's card browser on these notes through its `anki://x-callback-url/browser` link; older
     * AnkiDroid versions without the link just open. Returns false when AnkiDroid cannot be opened at all.
     */
    fun browseNotes(noteIds: List<Long>): Boolean {
        val packageName = AddContentApi.getAnkiDroidPackageName(context) ?: return false
        val uri = Uri.Builder()
            .scheme("anki")
            .authority("x-callback-url")
            .path("browser")
            .appendQueryParameter("search", "nid:" + noteIds.joinToString(","))
            .build()
        val browse = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(browse) }.isSuccess) return true
        val launch = context.packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return false
        return runCatching { context.startActivity(launch) }.isSuccess
    }

    /** Null when the provider could not confirm whether the note exists. */
    suspend fun noteExists(noteId: Long): Boolean? = io {
        val uri = Uri.withAppendedPath(FlashCardsContract.Note.CONTENT_URI, noteId.toString())
        runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.BaseColumns._ID), null, null, null)
                ?.use { it.moveToFirst() }
        }.getOrNull()
    }

    /** Directory for files handed to [addMedia]; shared with AnkiDroid through a FileProvider. */
    fun mediaDirectory(): File = mediaDirectory(context)

    private fun scopeDecksOrNull(scope: DuplicateScope, deckId: Long): Set<Long>? {
        if (scope == DuplicateScope.DECK) return setOf(deckId)
        val decks = api.deckList?.takeIf { it.isNotEmpty() } ?: return null
        val root = decks[deckId]?.substringBefore(DECK_SEPARATOR) ?: return setOf(deckId)
        return decks.filterValues { it == root || it.startsWith(root + DECK_SEPARATOR) }.keys
    }

    private fun noteDecksOrNull(noteId: Long): Set<Long>? {
        val uri = Uri.withAppendedPath(FlashCardsContract.Note.CONTENT_URI, "$noteId/cards")
        val cursor = context.contentResolver.query(uri, arrayOf(FlashCardsContract.Card.DECK_ID), null, null, null)
            ?: return null
        return cursor.use {
            buildSet {
                val column = it.getColumnIndex(FlashCardsContract.Card.DECK_ID)
                while (it.moveToNext()) add(it.getLong(column))
            }
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun <T> query(block: () -> List<T>): List<T> = queryOrNull(block).orEmpty()

    private suspend fun <T> queryOrNull(block: () -> List<T>?): List<T>? = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: RuntimeException) {
            // The message may quote the query, e.g. the first field of a duplicate check.
            Log.w(TAG, "AnkiDroid query failed", e.redacted())
            null
        }
    }

    enum class MediaKind(val mimeType: String) { IMAGE("image"), AUDIO("audio") }

    companion object {
        const val PERMISSION = AddContentApi.READ_WRITE_PERMISSION
        private const val TAG = "AnkiDroid"
        const val AUTHORITY_SUFFIX = ".anki.media"
        private const val MEDIA_DIR = "anki-media"
        private const val DECK_SEPARATOR = "::"

        /** Private staging path covered by FileProvider paths without performing disk I/O. */
        fun mediaDirectoryPath(context: Context): File = File(context.cacheDir, MEDIA_DIR)

        /** Private staging covered by FileProvider paths; call on an IO dispatcher. */
        fun mediaDirectory(context: Context): File = mediaDirectoryPath(context).apply { mkdirs() }
    }
}

/**
 * [decks] with Anki's default deck. Anki never deletes it (removing it only resets its name), but AnkiDroid leaves it out
 * of the deck list, and answers nothing when asked for it by id, while it is empty and other decks exist; notes can
 * still be added to it. Its real name is unknown then, so it is listed as "Default". An empty list (AnkiDroid did not
 * answer) stays empty.
 */
internal fun withDefaultDeck(decks: List<AnkiDeck>): List<AnkiDeck> {
    if (decks.isEmpty() || decks.any { it.id == AddContentApi.DEFAULT_DECK_ID }) return decks
    return decks + AnkiDeck(AddContentApi.DEFAULT_DECK_ID, DEFAULT_DECK_NAME)
}

private const val DEFAULT_DECK_NAME = "Default"
