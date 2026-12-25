package com.vpr.screenlate.core.anki.audio

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.media.MediaExtractor
import android.media.MediaFormat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.Normalizer
import java.util.Locale

/** An indexed Local Audio Android export, also used as the payload of hosted collections. */
internal class OfflineAudioDatabase(file: File) : AutoCloseable {
    private val database = SQLiteDatabase.openDatabase(
        file.path,
        null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
    )

    data class Match(val rowId: Long, val source: String, val label: String, val rank: Int)

    fun validate(probe: (ByteArray) -> Boolean, runQuickCheck: Boolean = true) {
        requireTable("entries", setOf("id", "expression", "reading", "file", "source", "speaker", "display"))
        requireTable("android", setOf("id", "file", "source", "data"))
        requireIndex("entries", listOf("expression"))
        requireIndex("android", listOf("file", "source"))
        if (runQuickCheck) {
            database.rawQuery("PRAGMA quick_check(1)", null).use {
                if (!it.moveToFirst() || it.getString(0) != "ok") invalid()
            }
        }
        val ids = database.rawQuery(
            """
            SELECT DISTINCT a.id FROM entries AS e CROSS JOIN android AS a
            ON a.file = e.file AND a.source = e.source
            WHERE typeof(a.data) = 'blob' AND length(a.data) BETWEEN 1 AND $MAX_CLIP_BYTES
            LIMIT $VALIDATION_CLIPS
            """.trimIndent(),
            null,
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }
        if (ids.none { id -> bytes(id)?.let(probe) == true }) invalid()
    }

    fun validateRelease(language: Language, revision: Long) {
        requireTable("pack", setOf("language", "revision"))
        requireTable("attribution", setOf("file", "author", "title", "url", "license", "changes"))
        database.rawQuery("SELECT language, revision FROM pack LIMIT 2", null).use {
            if (!it.moveToFirst() || it.getString(0) != language.code || it.getLong(1) != revision || it.moveToNext()) {
                invalid()
            }
        }
        database.rawQuery(
            "SELECT 1 FROM android AS a WHERE NOT EXISTS (SELECT 1 FROM attribution AS t WHERE a.file = t.file) LIMIT 1",
            null,
        ).use { if (it.moveToFirst()) invalid() }
    }

    private fun requireTable(table: String, requiredColumns: Set<String>) {
        database.rawQuery("SELECT sql FROM sqlite_master WHERE name = ? AND type = 'table'", arrayOf(table)).use {
            if (!it.moveToFirst() || !it.getString(0).startsWith("CREATE TABLE ", ignoreCase = true)) invalid()
        }
        val columns = database.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1)
                    if (name == "id" && (cursor.getInt(5) != 1 || !cursor.getString(2).equals("integer", true))) {
                        invalid()
                    }
                    add(name)
                }
            }
        }
        if (!columns.containsAll(requiredColumns)) invalid()
    }

    private fun requireIndex(table: String, prefix: List<String>) {
        val indexes = database.rawQuery("PRAGMA index_list($table)", null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    if (cursor.getInt(4) == 0) add(cursor.getString(1))
                }
            }
        }
        if (indexes.none { index ->
                val quoted = index.replace("'", "''")
                val columns = database.rawQuery("PRAGMA index_info('$quoted')", null).use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(2)) }
                }
                columns.take(prefix.size) == prefix
            }
        ) invalid()
    }

    fun matches(
        term: String,
        reading: String,
        language: Language,
        preferredSubSources: List<String> = emptyList(),
        subSourceFilter: String? = null,
    ): List<Match> {
        val terms = lookupTerms(term, language)
        if (terms.isEmpty()) return emptyList()
        val exact = if (reading.isEmpty()) {
            select(terms, "1", emptyList(), rank = 0, MAX_RESULTS, preferredSubSources, subSourceFilter)
        } else {
            val variants = language.support.offlineAudioReadingVariants(reading).flatMap(::canonicalForms).distinct()
            val placeholders = variants.joinToString { "?" }
            select(terms, "e.reading IN ($placeholders)", variants, rank = 0, MAX_RESULTS, preferredSubSources, subSourceFilter)
        }
        if (reading.isEmpty() || exact.size == MAX_RESULTS) return exact
        val fallback = select(
            terms,
            "e.reading IS NULL OR e.reading = ''",
            emptyList(),
            rank = 1,
            limit = MAX_RESULTS - exact.size,
            preferredSubSources = preferredSubSources,
            subSourceFilter = subSourceFilter,
        )
        return (exact + fallback).distinctBy { it.rowId }
    }

    private fun lookupTerms(term: String, language: Language): List<String> {
        val locale = Locale.forLanguageTag(language.code)
        val marks = language.support.recordingMarks
        val stripped = if (marks.isEmpty()) {
            term
        } else {
            Normalizer.normalize(term, Normalizer.Form.NFD).filterNot { it in marks }
        }
        return listOf(term, term.lowercase(locale), stripped, stripped.lowercase(locale))
            .filter(String::isNotBlank)
            .flatMap(::canonicalForms)
            .distinct()
    }

    private fun canonicalForms(text: String): List<String> = listOf(
        text, Normalizer.normalize(text, Normalizer.Form.NFC), Normalizer.normalize(text, Normalizer.Form.NFD),
    ).distinct()

    private fun select(
        terms: List<String>,
        condition: String,
        args: List<String>,
        rank: Int,
        limit: Int,
        preferredSubSources: List<String>,
        subSourceFilter: String? = null,
    ): List<Match> {
        val filter = subSourceFilter?.takeIf(String::isNotBlank)
        if (filter != null) {
            return database.rawQuery(
                """
                SELECT a.id, substr(e.source, 1, 120), substr(coalesce(nullif(e.speaker, ''), e.display, ''), 1, 120)
                FROM entries AS e CROSS JOIN android AS a ON a.file = e.file AND a.source = e.source
                WHERE e.expression IN (${terms.joinToString { "?" }}) AND ($condition)
                  AND trim(substr(e.source, 1, 120)) = ?
                  AND typeof(a.data) = 'blob' AND length(a.data) BETWEEN 1 AND $MAX_CLIP_BYTES
                GROUP BY a.id
                ORDER BY min(e.id), a.id
                LIMIT $limit
                """.trimIndent(),
                (terms + args + filter).toTypedArray(),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(Match(cursor.getLong(0), cursor.getString(1), cursor.getString(2), rank))
                    }
                }
            }
        }
        val orderedSources = (preferredSubSources + OfflineAudioOrdering.DEFAULT_SUB_SOURCES)
            .filter(String::isNotBlank)
            .distinct()
            .take(MAX_SQL_SUB_SOURCES)
        val orderCase = buildString {
            append("CASE substr(e.source, 1, 120)")
            orderedSources.indices.forEach { idx -> append(" WHEN ? THEN $idx") }
            append(" ELSE ${orderedSources.size} END")
        }
        return database.rawQuery(
            """
            SELECT a.id, substr(e.source, 1, 120), substr(coalesce(nullif(e.speaker, ''), e.display, ''), 1, 120)
            FROM entries AS e CROSS JOIN android AS a ON a.file = e.file AND a.source = e.source
            WHERE e.expression IN (${terms.joinToString { "?" }}) AND ($condition)
              AND typeof(a.data) = 'blob' AND length(a.data) BETWEEN 1 AND $MAX_CLIP_BYTES
            GROUP BY a.id
            ORDER BY $orderCase, substr(e.source, 1, 120), min(e.id), a.id
            LIMIT $limit
            """.trimIndent(),
            (terms + args + orderedSources).toTypedArray(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(Match(cursor.getLong(0), cursor.getString(1), cursor.getString(2), rank))
                }
            }
        }
    }

    fun bytes(rowId: Long): ByteArray? = database.rawQuery(
        "SELECT data FROM android WHERE id = ? AND typeof(data) = 'blob' AND length(data) BETWEEN 1 AND $MAX_CLIP_BYTES",
        arrayOf(rowId.toString()),
    ).use { if (it.moveToFirst()) it.getBlob(0) else null }

    fun distinctSources(): List<String> = database.rawQuery(
        "SELECT DISTINCT substr(source, 1, 120) FROM entries WHERE source IS NOT NULL AND source != ''",
        null,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val value = cursor.getString(0)?.trim()
                if (!value.isNullOrEmpty()) add(value)
            }
        }
    }.distinct().sortedWith(compareBy<String>(OfflineAudioOrdering::defaultSubSourcePriority).thenBy { it })

    override fun close() = database.close()

    private fun invalid(): Nothing = throw InvalidOfflineAudioException()

    private companion object {
        const val MAX_RESULTS = 32
        const val VALIDATION_CLIPS = 32
        const val MAX_SQL_SUB_SOURCES = 256
        // Keep a selected recording, including the row overhead, within a legacy Android CursorWindow.
        const val MAX_CLIP_BYTES = 1_048_576
    }
}

class InvalidOfflineAudioException(cause: Throwable? = null) : IOException("Invalid offline audio pack", cause)

internal fun validateOfflineAudio(
    file: File,
    language: Language,
    release: OfflineAudioRelease?,
    runQuickCheck: Boolean = true,
    probe: (ByteArray) -> Boolean,
) {
    try {
        OfflineAudioDatabase(file).use { database ->
            database.validate(probe, runQuickCheck = runQuickCheck)
            release?.let { database.validateRelease(language, it.revision) }
        }
    } catch (e: SQLiteException) {
        throw InvalidOfflineAudioException(e)
    }
}

internal fun readOfflineAudioSources(file: File): List<String> = try {
    OfflineAudioDatabase(file).use { it.distinctSources() }
} catch (_: SQLiteException) {
    emptyList()
} catch (_: RuntimeException) {
    emptyList()
}

internal fun playableAudioFile(file: File): Boolean {
    val extractor = MediaExtractor()
    try {
        FileInputStream(file).use { extractor.setDataSource(it.fd) }
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return false
        extractor.selectTrack(track)
        return extractor.readSampleData(ByteBuffer.allocateDirect(file.length().toInt()), 0) > 0
    } catch (_: IOException) {
        return false
    } catch (_: RuntimeException) {
        return false
    } finally {
        extractor.release()
    }
}
