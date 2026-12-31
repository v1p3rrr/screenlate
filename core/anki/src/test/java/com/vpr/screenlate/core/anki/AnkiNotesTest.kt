package com.vpr.screenlate.core.anki

import com.vpr.screenlate.core.common.Language
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.audio.AudioClip
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.AnkiSettings
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import java.io.File
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnkiNotesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeAnki : AnkiBackend {
        var availability = AnkiAvailability.READY
        val decks = mutableListOf(AnkiDeck(DECK, "Mining"))
        val models = mutableMapOf(MODEL to listOf("Word", "Meaning", "Sentence", "Picture"))
        val existing = mutableListOf<ExistingNote>()
        val added = mutableListOf<Pair<List<String>, Set<String>>>()
        val addDeckIds = mutableListOf<Long>()
        val updated = mutableListOf<Pair<Long, List<String>>>()
        val media = mutableListOf<Pair<String, AnkiDroid.MediaKind>>()
        var fieldQueries = 0
        var duplicateQuery: Triple<String, List<Long>, DuplicateScope>? = null
        var failDuplicateCheck = false
        var failedDuplicateKey: String? = null
        var decksOverride: (() -> List<AnkiDeck>)? = null
        var refuseNotes = false
        var cancelNotes = false
        var refuseMedia = false
        var refuseMediaFile: String? = null
        val mediaAttempts = mutableListOf<String>()
        var afterMedia: suspend () -> Unit = {}
        var afterNote: suspend () -> Unit = {}

        override fun availability() = availability

        override suspend fun decks() = decksOverride?.invoke() ?: decks.toList()

        override suspend fun models() = models.keys.map { AnkiModel(it, "Model $it") }

        override suspend fun fields(modelId: Long): List<String> {
            fieldQueries++
            return models[modelId].orEmpty()
        }

        override suspend fun addNote(modelId: Long, deckId: Long, fields: List<String>, tags: Set<String>): Long? {
            if (refuseNotes) return null
            if (cancelNotes) throw CancellationException("scan closed")
            added += fields to tags
            addDeckIds += deckId
            afterNote()
            return 100L + added.size
        }

        override suspend fun updateNote(noteId: Long, fields: List<String>, tags: Set<String>): Boolean {
            updated += noteId to fields
            return true
        }

        override suspend fun findDuplicates(
            firstField: String,
            modelIds: List<Long>,
            scope: DuplicateScope,
            deckId: Long,
        ): List<ExistingNote> {
            duplicateQuery = Triple(firstField, modelIds, scope)
            val target = decks.firstOrNull { it.id == deckId }?.name?.substringBefore("::")
            val deckIds = when (scope) {
                DuplicateScope.COLLECTION -> null
                DuplicateScope.DECK -> setOf(deckId)
                DuplicateScope.DECK_ROOT -> decks.filter { it.name == target || it.name.startsWith("$target::") }
                    .map(AnkiDeck::id).toSet()
            }
            return existing.filter {
                it.fields.firstOrNull() == firstField && it.modelId in modelIds &&
                    (deckIds == null || it.deckIds.any(deckIds::contains))
            }
        }

        override suspend fun findDuplicatesOrNull(
            firstField: String,
            modelIds: List<Long>,
            scope: DuplicateScope,
            deckId: Long,
        ): List<ExistingNote>? =
            if (failDuplicateCheck || firstField == failedDuplicateKey) null else findDuplicates(firstField, modelIds, scope, deckId)

        override suspend fun addMedia(file: File, preferredName: String, kind: AnkiDroid.MediaKind): String? {
            mediaAttempts += file.name
            if (refuseMedia || file.name == refuseMediaFile) return null
            media += preferredName to kind
            afterMedia()
            return if (kind == AnkiDroid.MediaKind.IMAGE) "<img src=\"${file.name}\">" else "[sound:${file.name}]"
        }
    }

    private val anki = FakeAnki()
    private lateinit var settings: AnkiSettingsRepository
    private lateinit var notes: AnkiNotes

    @Before
    fun setUp() {
        settings = AnkiSettingsRepository(MemoryDataStore())
        notes = AnkiNotes(anki, settings)
    }

    private fun configure(transform: (AnkiSettings) -> AnkiSettings = { it }) = runBlocking {
        settings.update(Language.JAPANESE) {
            transform(
                it.copy(
                    deckId = DECK,
                    modelId = MODEL,
                    fields = mapOf(
                        "Word" to "{expression}",
                        "Meaning" to "{glossary}",
                        "Sentence" to "{sentence}",
                        "Picture" to "{screenshot}",
                    ),
                    tags = "screenlate, mined",
                ),
            )
        }
    }

    private val request = NoteRequest(mapOf("expression" to "猫", "glossary" to "cat"))

    @Test
    fun `a pending screenshot default cannot change the active replacement profile`() = runBlocking<Unit> {
        configure()
        val language = Language.JAPANESE
        val original = checkNotNull(settings.currentLanguageSettings(language).activeProfile)
        val other = original.copy(id = "other", name = "Other")
        val frozen = notes.freezeTarget(language)
        settings.updateLanguageSettings(language) {
            it.copy(profiles = it.profiles + other, activeProfileId = other.id)
        }

        assertThat(notes.setScreenshotByDefault(frozen, true)).isFalse()
        assertThat(settings.currentLanguageSettings(language).profiles.none { it.screenshotByDefault }).isTrue()
        assertThat(notes.setScreenshotByDefault(notes.freezeTarget(language), true)).isTrue()
        assertThat(settings.currentLanguageSettings(language).profiles.filter { it.screenshotByDefault }.map { it.id })
            .containsExactly(other.id)
    }

    @Test
    fun `last saved note is shared across languages and follows an update`() = runBlocking {
        configure()
        assertThat(settings.lastSavedNoteId()).isNull()
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Added(101L))
        val japanese = settings.current(Language.JAPANESE)
        settings.update(Language.ENGLISH) {
            japanese.copy(
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                duplicateCheck = true,
                overwriteModes = mapOf("Meaning" to OverwriteMode.OVERWRITE),
            )
        }
        anki.existing += ExistingNote(42L, MODEL, listOf("猫", "old meaning", "", ""), setOf(DECK))
        assertThat(notes.add(Language.ENGLISH, request)).isEqualTo(AddResult.Updated(42L))
        assertThat(notes.lastSavedNoteId()).isEqualTo(42L)
        settings.forgetSavedNote(101L)
        assertThat(settings.lastSavedNoteId()).isEqualTo(42L)
    }

    @Test
    fun `cancelling after the add starts still remembers the created note`() = runBlocking {
        configure()
        val inserted = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        anki.afterNote = {
            inserted.complete(Unit)
            finish.await()
        }
        val add = launch { notes.add(Language.JAPANESE, request) }
        inserted.await()
        add.cancel()
        finish.complete(Unit)
        add.join()
        assertThat(settings.lastSavedNoteId()).isEqualTo(101L)
    }

    @Test
    fun `recording requires a usable marker in the requested language and active note type`() = runBlocking {
        configure { it.copy(fields = it.fields + ("Sentence" to "{sentence}<br>{sentence-audio}")) }
        val japanese = settings.current(Language.JAPANESE)
        settings.update(Language.ENGLISH) {
            japanese.copy(fields = japanese.fields + ("Sentence" to "{sentence}<br>{audio}"))
        }
        assertThat(notes.sentenceAudioStartStatus(Language.JAPANESE)).isEqualTo(SentenceAudioStartStatus.Ready)
        assertThat(notes.sentenceAudioStartStatus(Language.ENGLISH)).isEqualTo(SentenceAudioStartStatus.NotConfigured)

        settings.update(Language.JAPANESE) { it.copy(modelId = Long.MAX_VALUE) }
        assertThat(notes.sentenceAudioStartStatus(Language.JAPANESE))
            .isEqualTo(SentenceAudioStartStatus.Broken(AnkiProblem.MODEL_MISSING))
    }

    @Test
    fun `cachedUsesMarker returns null when no snapshot is available`() = runBlocking {
        configure { it.copy(fields = it.fields + ("Sentence" to "{sentence}<br>{sentence-audio}")) }
        assertThat(notes.cachedUsesMarker(Language.JAPANESE, FieldTemplate.SENTENCE_AUDIO)).isNull()
    }

    @Test
    fun `omitting sentence audio preserves a mixed field and reports its preservation`() = runBlocking {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE,
            fields = it.fields + ("Sentence" to "{sentence}<br>{sentence-audio}"),
            overwriteModes = mapOf("Meaning" to OverwriteMode.OVERWRITE, "Sentence" to OverwriteMode.OVERWRITE)) }
        val original = "old sentence<br>[sound:kept.opus]"
        anki.existing += ExistingNote(42, MODEL, listOf("猫", "old meaning", original, ""), setOf(DECK))
        val prepared = notes.prepare(notes.freezeTarget(Language.JAPANESE), request.copy(
            values = request.values + ("sentence" to "new sentence"), sentenceAudio = SentenceAudioAttachment.Omitted))
            as NotePreparationResult.Ready
        assertThat(prepared.note.keepsSentenceAudioFields).isTrue()
        assertThat(notes.write(prepared.note)).isEqualTo(AddResult.Updated(42))
        assertThat(anki.updated.single().second[1]).isEqualTo("cat")
        assertThat(anki.updated.single().second[2]).isEqualTo(original)
    }

    @Test
    fun `external field changes reject preparation before media and deck removal rejects submission`() = runBlocking {
        configure()
        notes.duplicateCheckMarkers(Language.JAPANESE)
        val target = notes.freezeTarget(Language.JAPANESE)
        val fields = anki.models.getValue(MODEL)
        anki.models[MODEL] = fields - "Sentence"
        assertThat(notes.prepare(target, request.copy(screenshot = folder.newFile("obsolete.webp"))))
            .isEqualTo(NotePreparationResult.Stopped(AddResult.NotConfigured))
        assertThat(anki.media).isEmpty()
        anki.models[MODEL] = fields
        val ready = notes.prepare(target, request) as NotePreparationResult.Ready
        anki.decks.clear()
        anki.decks += AnkiDeck(99, "Other")
        assertThat(notes.write(ready.note) { error("Missing target cannot be mutated") }).isEqualTo(AddResult.NotConfigured)
        assertThat(anki.added).isEmpty()
    }

    @Test
    fun `a pending preparation rejects superseded fields and cannot repeat an uncertain write`() = runBlocking {
        configure()
        val preparation = notes.preparation(notes.freezeTarget(Language.JAPANESE), request)
        val old = preparation.prepare() as NotePreparationResult.Ready
        val latest = preparation.prepare() as NotePreparationResult.Ready
        assertThat(notes.write(old.note)).isEqualTo(AddResult.Rejected)
        assertThat(anki.added).isEmpty()
        anki.afterNote = { throw java.io.IOException("Provider acknowledgement lost") }
        assertThat(notes.write(latest.note)).isInstanceOf(AddResult.Failed::class.java)
        assertThat(anki.added).hasSize(1)
        assertThat(notes.write(latest.note)).isEqualTo(AddResult.Rejected)
        assertThat(preparation.prepare()).isEqualTo(NotePreparationResult.Stopped(AddResult.Rejected))
        assertThat(anki.added).hasSize(1)
    }

    @Test
    fun `retrying sentence transfer reuses successful screenshot and pronunciation without writing early`() = runBlocking {
        configure { it.copy(fields = it.fields + ("Meaning" to "{audio}") + ("Sentence" to "{sentence-audio}")) }
        val target = notes.freezeTarget(Language.JAPANESE)
        val sentence = folder.newFile("retry.opus")
        val preparation = notes.preparation(target, request.copy(screenshot = folder.newFile("kept.webp"),
            audio = AudioClip(folder.newFile("word.mp3"), "", "mp3")))
        anki.refuseMediaFile = sentence.name
        assertThat(preparation.prepare(SentenceAudioAttachment.Attached(sentence)))
            .isEqualTo(NotePreparationResult.MediaFailed(NoteMediaRole.SENTENCE))
        assertThat(anki.added).isEmpty()
        anki.refuseMediaFile = null
        val ready = preparation.prepare(SentenceAudioAttachment.Attached(sentence)) as NotePreparationResult.Ready
        assertThat(anki.mediaAttempts).containsExactly("kept.webp", "word.mp3", "retry.opus", "retry.opus").inOrder()
        assertThat(anki.added).isEmpty()
        assertThat(notes.write(ready.note)).isEqualTo(AddResult.Added(101))
        assertThat(anki.added.single().first).containsExactly("猫", "[sound:word.mp3]", "[sound:retry.opus]", "<img src=\"kept.webp\">").inOrder()
    }

    @Test
    fun `prepared media does not write a note and a prepared note can be submitted only once`() = runBlocking {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        val result = notes.prepare(target, request.copy(screenshot = folder.newFile("prepared.webp")))
            as NotePreparationResult.Ready
        assertThat(anki.media).hasSize(1)
        assertThat(anki.added).isEmpty()
        assertThat(anki.updated).isEmpty()
        var writes = 0
        assertThat(notes.write(result.note) { writes++ }).isEqualTo(AddResult.Added(101))
        assertThat(notes.write(result.note) { writes++ }).isEqualTo(AddResult.Rejected)
        assertThat(writes).isEqualTo(1)
        assertThat(anki.added).hasSize(1)
        assertThat(anki.media).hasSize(1)
    }

    @Test
    fun `write boundary occurs after media preparation and is absent when media fails`() = runBlocking {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        val events = mutableListOf<String>()
        anki.afterMedia = { events += "media" }
        val result = notes.add(target, request.copy(screenshot = folder.newFile("capture.webp")), onWriteAttempt = {
            assertThat(anki.added).isEmpty()
            events += "write"
        })
        assertThat(result).isInstanceOf(AddResult.Added::class.java)
        assertThat(events).containsExactly("media", "write").inOrder()
        anki.refuseMedia = true
        // Sentence audio is required, unlike an optional screenshot.
        settings.update(Language.JAPANESE) { it.copy(fields = it.fields + ("Sentence" to "{sentence-audio}")) }
        val required = notes.freezeTarget(Language.JAPANESE)
        val audio = folder.newFile("sentence.opus")
        notes.add(required, request.copy(sentenceAudio = SentenceAudioAttachment.Attached(audio)),
            onWriteAttempt = { error("No note mutation may follow failed required media") })
        assertThat(anki.added).hasSize(1)
    }

    @Test
    fun `overwrite also announces the write boundary before touching the existing note`() = runBlocking {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE) }
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "", ""), setOf(DECK))
        var announced = false
        val result = notes.add(notes.freezeTarget(Language.JAPANESE), request, onWriteAttempt = {
            assertThat(anki.updated).isEmpty()
            announced = true
        })
        assertThat(result).isEqualTo(AddResult.Updated(7))
        assertThat(announced).isTrue()
        assertThat(anki.updated).hasSize(1)
    }

    @Test
    fun `a second prepared note cannot write while the first provider response is pending`() = runBlocking {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        fun preparedRequest(word: String) = request.copy(values = request.values + ("expression" to word))
        val first = notes.preparation(target, preparedRequest("first")).prepare() as NotePreparationResult.Ready
        val second = notes.preparation(target, preparedRequest("second")).prepare() as NotePreparationResult.Ready
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        anki.afterNote = { entered.complete(Unit); release.await() }
        val writing = async { notes.write(first.note) }
        try {
            entered.await()
            assertThat(notes.isWriting).isTrue()
            assertThat(notes.write(second.note)).isEqualTo(AddResult.WriteInProgress)
            assertThat(anki.added).hasSize(1)
        } finally {
            release.complete(Unit)
        }
        assertThat(writing.await()).isInstanceOf(AddResult.Added::class.java)
        assertThat(notes.isWriting).isFalse()
        assertThat(notes.write(second.note)).isInstanceOf(AddResult.Added::class.java)
    }

    @Test
    fun `a write deadline allows a manual retry and accepts the old response separately`() = runTest {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        val first = notes.preparation(target, request).prepare() as NotePreparationResult.Ready
        val reply = CompletableDeferred<Unit>()
        val late = CompletableDeferred<AddResult>()
        anki.afterNote = { if (anki.added.size == 1) reply.await() }
        try {
            assertThat(notes.write(first.note, deadline = NoteWriteDeadline(10_000) { late.complete(it) }))
                .isEqualTo(AddResult.Unconfirmed)
            assertThat(notes.isWriting).isFalse()
            assertThat(anki.added).hasSize(1)
            assertThat(notes.write(first.note)).isEqualTo(AddResult.Rejected)
            val retry = notes.preparation(target, request).prepare() as NotePreparationResult.Ready
            assertThat(notes.write(retry.note)).isInstanceOf(AddResult.Added::class.java)
            assertThat(anki.added).hasSize(2)
            assertThat(late.isCompleted).isFalse()
        } finally {
            reply.complete(Unit)
        }
        assertThat(late.await()).isInstanceOf(AddResult.Added::class.java)
    }

    @Test
    fun `an unconfigured Russian profile cannot write to the configured Japanese deck`() = runBlocking {
        configure()
        assertThat(notes.add(Language.RUSSIAN, request.copy(values = mapOf("expression" to "слово"))))
            .isEqualTo(AddResult.NotConfigured)
        assertThat(anki.added).isEmpty()
    }

    @Test
    fun `frozen target rejects changed export settings before copying media`() = runBlocking {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        settings.update(Language.JAPANESE) { it.copy(tags = "changed") }
        val result = notes.add(target, request.copy(screenshot = folder.newFile("capture.webp")))
        assertThat(result).isEqualTo(AddResult.ConfigurationChanged)
        assertThat(anki.media).isEmpty()
        assertThat(anki.added).isEmpty()
    }

    @Test
    fun `changed destination during media copy cannot mutate a note`() = runBlocking {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        anki.afterMedia = { settings.update(Language.JAPANESE) { it.copy(deckId = DECK + 1) } }
        assertThat(notes.add(target, request.copy(screenshot = folder.newFile("capture.webp"))))
            .isEqualTo(AddResult.ConfigurationChanged)
        assertThat(anki.added).isEmpty()
        assertThat(anki.updated).isEmpty()
    }

    @Test
    fun `default screenshot and remembered templates do not invalidate a frozen target`() = runBlocking {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        settings.update(Language.JAPANESE) { it.copy(screenshotByDefault = !it.screenshotByDefault,
            deckName = "Renamed", savedTemplates = emptyMap()) }
        assertThat(notes.add(target, request)).isInstanceOf(AddResult.Added::class.java)
        assertThat(anki.added).hasSize(1)
    }

    @Test
    fun `status reports what broke`() = runBlocking<Unit> {
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.NotConfigured)
        configure()
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Ready)

        anki.availability = AnkiAvailability.NO_PERMISSION
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Broken(AnkiProblem.NO_PERMISSION))
        anki.availability = AnkiAvailability.NOT_INSTALLED
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Broken(AnkiProblem.NOT_INSTALLED))
        anki.availability = AnkiAvailability.READY

        anki.decks.clear()
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.NoAnswer)
        anki.decks += AnkiDeck(99, "Other")
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Broken(AnkiProblem.DECK_MISSING))
        anki.decks += AnkiDeck(DECK, "Mining")

        anki.models[MODEL] = listOf("Word", "Meaning")
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Broken(AnkiProblem.FIELDS_CHANGED))
        anki.models.remove(MODEL)
        anki.models[7L] = listOf("Front")
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Broken(AnkiProblem.MODEL_MISSING))
        assertThat(notes.ready(Language.JAPANESE)).isFalse()
    }

    @Test
    fun `transient empty fields and models or decks are not misclassified as missing or unconfigured`() = runBlocking<Unit> {
        configure()
        val target = notes.freezeTarget(Language.JAPANESE)
        val ready = notes.prepare(target, request) as NotePreparationResult.Ready

        anki.models.clear()
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.NoAnswer)
        val prepNoModels = notes.prepare(target, request)
        assertThat(prepNoModels).isInstanceOf(NotePreparationResult.Stopped::class.java)
        assertThat((prepNoModels as NotePreparationResult.Stopped).result).isInstanceOf(AddResult.Failed::class.java)
        assertThat(notes.write(ready.note)).isInstanceOf(AddResult.Failed::class.java)

        anki.models[MODEL] = listOf("Word", "Meaning", "Sentence", "Picture")
        val ready2 = notes.prepare(target, request) as NotePreparationResult.Ready
        anki.decks.clear()
        val prepNoDecks = notes.prepare(target, request)
        assertThat(prepNoDecks).isInstanceOf(NotePreparationResult.Stopped::class.java)
        assertThat((prepNoDecks as NotePreparationResult.Stopped).result).isInstanceOf(AddResult.Failed::class.java)
        assertThat(notes.write(ready2.note)).isInstanceOf(AddResult.Failed::class.java)
    }

    @Test
    fun `the connection check stops at a missing AnkiDroid or access`() = runBlocking<Unit> {
        configure()
        anki.availability = AnkiAvailability.NOT_INSTALLED
        assertThat(notes.check(Language.JAPANESE)).isEqualTo(AnkiCheck(installed = CheckOutcome.FAILED))
        anki.availability = AnkiAvailability.NO_PERMISSION
        assertThat(notes.check(Language.JAPANESE)).isEqualTo(AnkiCheck(installed = CheckOutcome.PASSED, access = CheckOutcome.FAILED))
    }

    @Test
    fun `the connection check names the deck and note type`() = runBlocking<Unit> {
        configure { it.copy(deckName = "Old name", modelName = "Old model") }
        val check = notes.check(Language.JAPANESE)
        assertThat(check).isEqualTo(
            AnkiCheck(
                installed = CheckOutcome.PASSED,
                access = CheckOutcome.PASSED,
                deck = CheckOutcome.PASSED,
                model = CheckOutcome.PASSED,
                fields = CheckOutcome.PASSED,
                deckName = "Mining",
                modelName = "Model $MODEL",
            ),
        )
    }

    @Test
    fun `the connection check lists the fields that differ`() = runBlocking<Unit> {
        configure()
        anki.models[MODEL] = listOf("Word", "Meaning", "Sentence", "Notes")
        val check = notes.check(Language.JAPANESE)
        assertThat(check.fields).isEqualTo(CheckOutcome.FAILED)
        assertThat(check.missingFields).containsExactly("Picture")
        assertThat(check.newFields).containsExactly("Notes")
    }

    @Test
    fun `the connection check reports a missing deck and note type`() = runBlocking<Unit> {
        configure { it.copy(deckName = "Mining", modelName = "Lapis") }
        anki.decks.clear()
        anki.decks += AnkiDeck(99, "Other")
        anki.models.remove(MODEL)
        anki.models[7L] = listOf("Front")
        val check = notes.check(Language.JAPANESE)
        assertThat(check.deck).isEqualTo(CheckOutcome.FAILED)
        assertThat(check.deckName).isEqualTo("Mining")
        assertThat(check.model).isEqualTo(CheckOutcome.FAILED)
        assertThat(check.modelName).isEqualTo("Lapis")
        assertThat(check.fields).isEqualTo(CheckOutcome.NOT_CHECKED)
        assertThat(check.missingFields).isEmpty()
    }

    @Test
    fun `the connection check tells an empty answer and an empty setup apart`() = runBlocking<Unit> {
        assertThat(notes.check(Language.JAPANESE).deck).isEqualTo(CheckOutcome.NOT_CHOSEN)
        assertThat(notes.check(Language.JAPANESE).model).isEqualTo(CheckOutcome.NOT_CHOSEN)
        configure()
        anki.decks.clear()
        anki.models.clear()
        val check = notes.check(Language.JAPANESE)
        assertThat(check.deck).isEqualTo(CheckOutcome.NO_ANSWER)
        assertThat(check.model).isEqualTo(CheckOutcome.NO_ANSWER)
    }

    @Test
    fun `adds a note with rendered fields and tags`() = runBlocking<Unit> {
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.NotConfigured)
        configure()
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Added(101))
        val (fields, tags) = anki.added.single()
        // Known markers without a value stay empty; the screenshot is only copied when there is one.
        assertThat(fields).containsExactly("猫", "cat", "", "").inOrder()
        assertThat(tags).containsExactly("screenlate", "mined")
        assertThat(anki.media).isEmpty()
    }

    @Test
    fun `media is copied only for used markers`() = runBlocking<Unit> {
        configure()
        val screenshot = folder.newFile("shot.png")
        val audio = AudioClip(folder.newFile("clip.mp3"), "https://example.org/a.mp3", "mp3")
        notes.add(Language.JAPANESE, request.copy(screenshot = screenshot, audio = audio))
        assertThat(anki.added.single().first[3]).isEqualTo("<img src=\"shot.png\">")
        assertThat(anki.media.map { it.second }).containsExactly(AnkiDroid.MediaKind.IMAGE)
    }

    @Test
    fun `unavailable anki and refused notes are reported`() = runBlocking<Unit> {
        configure()
        anki.availability = AnkiAvailability.NO_PERMISSION
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Unavailable(AnkiAvailability.NO_PERMISSION))
        anki.availability = AnkiAvailability.READY
        anki.refuseNotes = true
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Rejected)
    }

    @Test
    fun `a cancelled add is not reported as a failure`() {
        configure()
        anki.cancelNotes = true
        assertThrows(CancellationException::class.java) { runBlocking { notes.add(Language.JAPANESE, request) } }
    }

    @Test
    fun `a value this version does not know keeps the other settings`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        store.edit {
            it[stringPreferencesKey("anki_settings")] =
                """{"deckId":5,"modelId":6,"fields":{"Word":"{expression}"},"duplicateScope":"SOME_NEW_SCOPE",""" +
                """"overwriteModes":{"Word":"SOME_NEW_MODE"},"savedTemplates":{"Old":{"overwriteModes":{"A":"APPEND"}}}}"""
        }
        val loaded = AnkiSettingsRepository(store).current(Language.JAPANESE)
        assertThat(loaded.deckId).isEqualTo(5L)
        assertThat(loaded.fields).containsExactly("Word", "{expression}")
        assertThat(loaded.duplicateScope).isEqualTo(DuplicateScope.COLLECTION)
        assertThat(loaded.screenshotByDefault).isFalse()
        assertThat(loaded.overwriteModes).containsExactly("Word", OverwriteMode.COALESCE)
        assertThat(loaded.savedTemplates.getValue("Old").overwriteModes).containsExactly("A", OverwriteMode.APPEND)
    }

    @Test
    fun `screenshot by default setting persists`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        val repo = AnkiSettingsRepository(store)
        repo.update(Language.JAPANESE) { it.copy(screenshotByDefault = true) }
        val loaded = repo.current(Language.JAPANESE)
        assertThat(loaded.screenshotByDefault).isTrue()
    }

    @Test
    fun `duplicates are prevented unless forced`() = runBlocking<Unit> {
        configure()
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "", ""), setOf(DECK))
        anki.existing += ExistingNote(8, MODEL, listOf("猫", "other", "", ""), setOf(99))
        assertThat(notes.duplicateIds(Language.JAPANESE, request.values)).containsExactly(7L)
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Duplicate(listOf(7L)))
        assertThat(anki.added).isEmpty()
        assertThat(notes.add(Language.JAPANESE, request, force = true)).isEqualTo(AddResult.Added(101))
    }

    @Test
    fun `new behavior adds another note`() = runBlocking<Unit> {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.NEW) }
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "", ""), setOf(99))
        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, listOf(7L)))
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Added(101))
    }

    @Test
    fun `prevent allows a cross-deck add only when current deck only is enabled`() = runBlocking<Unit> {
        configure()
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "", ""), setOf(99))
        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, listOf(7L)))
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Added(101))
        assertThat(anki.addDeckIds).containsExactly(DECK)
        configure { it.copy(duplicateScopeDeckOnly = false) }
        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, listOf(7L)))
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Duplicate(listOf(7L)))
    }

    @Test
    fun `root scope treats sibling decks as target decks for prevent and overwrite`() = runBlocking<Unit> {
        anki.decks.clear()
        anki.decks += listOf(AnkiDeck(DECK, "Root::A"), AnkiDeck(99, "Root::B"), AnkiDeck(98, "Elsewhere"))
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "", ""), setOf(99))
        anki.existing += ExistingNote(8, MODEL, listOf("猫", "old", "", ""), setOf(98))
        configure { it.copy(duplicateScope = DuplicateScope.DECK_ROOT) }
        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, listOf(7L)))
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Duplicate(listOf(7L)))
        configure { it.copy(duplicateScope = DuplicateScope.DECK_ROOT, duplicateBehavior = DuplicateBehavior.OVERWRITE) }
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Updated(7))
    }

    @Test
    fun `pronunciation export color is off by default and persists per language`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        val repository = AnkiSettingsRepository(store)
        assertThat(repository.current(Language.JAPANESE).pronunciationColorsInAnki).isFalse()
        repository.update(Language.JAPANESE) { it.copy(pronunciationColorsInAnki = true) }
        val restored = AnkiSettingsRepository(store)
        assertThat(restored.current(Language.JAPANESE).pronunciationColorsInAnki).isTrue()
        assertThat(restored.current(Language.CHINESE).pronunciationColorsInAnki).isFalse()
    }

    @Test
    fun `different pronunciation markup still finds the existing duplicate in the target deck`() = runBlocking<Unit> {
        configure { it.copy(fields = it.fields + ("Word" to "{reading}")) }
        val plain = "mā"
        val colored = "<span style=\"color:#e53935\">mā</span>"
        anki.existing += ExistingNote(7, MODEL, listOf(plain, "original", "", ""), setOf(DECK))
        anki.existing += ExistingNote(8, MODEL, listOf(colored, "other deck", "", ""), setOf(99))
        val values = mapOf("reading" to colored)
        val alternate = mapOf("reading" to plain)
        assertThat(notes.duplicateLookup(Language.JAPANESE, values, alternate))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, listOf(7L)))
        assertThat(notes.add(Language.JAPANESE, NoteRequest(values, alternatePronunciation = alternate)))
            .isEqualTo(AddResult.Duplicate(listOf(7L)))
        anki.existing.removeAt(0)
        assertThat(notes.duplicateLookup(Language.JAPANESE, alternate, values))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, listOf(8L)))
    }

    @Test
    fun `overwrite merges fields by their modes`() = runBlocking<Unit> {
        configure {
            it.copy(
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                overwriteModes = mapOf("Meaning" to OverwriteMode.APPEND, "Sentence" to OverwriteMode.OVERWRITE),
            )
        }
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "a sentence", "<img src=\"x.png\">"), setOf(DECK))
        assertThat(notes.add(Language.JAPANESE, request)).isEqualTo(AddResult.Updated(7))
        // Word and Picture use the default COALESCE: the existing values stay.
        assertThat(anki.updated.single().second).containsExactly("猫", "old<br>cat", "", "<img src=\"x.png\">").inOrder()
    }

    @Test
    fun `failed picture transfer is reported and preserves the previous picture on overwrite`() = runBlocking {
        configure {
            it.copy(
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                overwriteModes = mapOf("Picture" to OverwriteMode.OVERWRITE),
            )
        }
        val oldPicture = "<img src=\"old.png\">"
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "", oldPicture), setOf(DECK))
        anki.refuseMedia = true
        val target = notes.freezeTarget(Language.JAPANESE)
        val ready = notes.preparation(target, request.copy(screenshot = folder.newFile("selected.webp"))).prepare()
            as NotePreparationResult.Ready
        assertThat(ready.note.screenshotTransferFailed).isTrue()
        assertThat(notes.write(ready.note)).isEqualTo(AddResult.Updated(7))
        assertThat(anki.updated.single().second.last()).isEqualTo(oldPicture)
    }

    @Test
    fun `failed pronunciation transfer is reported and preserves previous audio on overwrite`() = runBlocking {
        configure {
            it.copy(
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                fields = it.fields + ("Picture" to "{audio}"),
                overwriteModes = mapOf("Picture" to OverwriteMode.OVERWRITE),
            )
        }
        val oldAudio = "[sound:old.mp3]"
        anki.existing += ExistingNote(7, MODEL, listOf("猫", "old", "", oldAudio), setOf(DECK))
        anki.refuseMedia = true
        val audio = AudioClip(folder.newFile("selected.mp3"), "", "mp3")
        val target = notes.freezeTarget(Language.JAPANESE)
        val ready = notes.preparation(target, request.copy(audio = audio)).prepare() as NotePreparationResult.Ready
        assertThat(ready.note.pronunciationTransferFailed).isTrue()
        assertThat(notes.write(ready.note)).isEqualTo(AddResult.Updated(7))
        assertThat(anki.updated.single().second.last()).isEqualTo(oldAudio)
    }

    @Test
    fun `overwrite with append modes merges context fields and preserves vocabulary fields`() = runBlocking<Unit> {
        configure {
            it.copy(
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                overwriteModes = mapOf("Sentence" to OverwriteMode.APPEND, "Picture" to OverwriteMode.APPEND),
            )
        }
        val screenshot = folder.newFile("shot2.png")
        anki.existing += ExistingNote(8, MODEL, listOf("猫", "definition 1", "Sentence 1.", "<img src=\"shot1.png\">"), setOf(DECK))
        val appendRequest = NoteRequest(
            mapOf("expression" to "猫", "glossary" to "definition 2", "sentence" to "Sentence 2."),
            screenshot = screenshot,
        )
        assertThat(notes.add(Language.JAPANESE, appendRequest)).isEqualTo(AddResult.Updated(8))
        // Vocabulary fields (Word, Meaning) preserve existing; context fields (Sentence, Picture) append.
        assertThat(anki.updated.single().second).containsExactly(
            "猫",
            "definition 1",
            "Sentence 1.<br>Sentence 2.",
            "<img src=\"shot1.png\"><img src=\"shot2.png\">",
        ).inOrder()
    }

    @Test
    fun `duplicate in another deck creates a new note in target deck when deck-only is enabled`() = runBlocking<Unit> {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE, duplicateScopeDeckOnly = true) }
        val otherDeck = 99L
        anki.existing += ExistingNote(15, MODEL, listOf("猫", "other def", "other sentence", ""), setOf(otherDeck))
        // duplicateIds must match add(): foreign-deck duplicate is not an updatable target in OVERWRITE+deck-only mode.
        assertThat(notes.duplicateIds(Language.JAPANESE, request.values)).isEmpty()
        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, listOf(15L)))
        assertThat(notes.shouldSkipSentenceAudioForDuplicate(Language.JAPANESE, request.values)).isFalse()
        val result = notes.add(Language.JAPANESE, request)
        assertThat(result).isEqualTo(AddResult.Added(101))
        assertThat(anki.updated).isEmpty()
        assertThat(anki.added).hasSize(1)
    }

    @Test
    fun `duplicate with unknown deck creates new note in target deck when deck-only is enabled`() = runBlocking<Unit> {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE, duplicateScopeDeckOnly = true) }
        anki.existing += ExistingNote(16, MODEL, listOf("猫", "unknown def", "unknown sentence", "")) // empty deckIds
        val result = notes.add(Language.JAPANESE, request)
        assertThat(result).isEqualTo(AddResult.Added(101))
        assertThat(anki.updated).isEmpty()
        assertThat(anki.added).hasSize(1)
    }

    @Test
    fun `duplicate in another deck is updated when deck-only is disabled`() = runBlocking<Unit> {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE, duplicateScopeDeckOnly = false) }
        val otherDeck = 99L
        anki.existing += ExistingNote(15, MODEL, listOf("猫", "other def", "other sentence", ""), setOf(otherDeck))
        val result = notes.add(Language.JAPANESE, request)
        assertThat(result).isEqualTo(AddResult.Updated(15))
        assertThat(anki.updated).hasSize(1)
    }

    @Test
    fun `prioritizes duplicate in target deck and picks newest note`() = runBlocking<Unit> {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE) }
        val otherDeck = 99L
        anki.existing += ExistingNote(10, MODEL, listOf("猫", "old other", "", ""), setOf(otherDeck))
        anki.existing += ExistingNote(20, MODEL, listOf("猫", "first in deck", "", ""), setOf(DECK))
        anki.existing += ExistingNote(30, MODEL, listOf("猫", "newest in deck", "", ""), setOf(DECK))

        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values))
            .isEqualTo(DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, listOf(30L)))
        val result = notes.add(Language.JAPANESE, request)
        assertThat(result).isEqualTo(AddResult.Updated(30))
        assertThat(anki.updated.single().first).isEqualTo(30L)
    }

    @Test
    fun `duplicate search follows the settings`() = runBlocking<Unit> {
        configure { it.copy(duplicateAllModels = true, duplicateScope = DuplicateScope.DECK_ROOT) }
        anki.models[2L] = listOf("Front")
        notes.duplicateIds(Language.JAPANESE, request.values)
        assertThat(anki.duplicateQuery).isEqualTo(Triple("猫", listOf(MODEL, 2L), DuplicateScope.DECK_ROOT))

        anki.duplicateQuery = null
        notes.duplicateIds(Language.JAPANESE, mapOf("glossary" to "cat"))
        assertThat(anki.duplicateQuery).isNull()

        configure { it.copy(duplicateCheck = false) }
        notes.duplicateIds(Language.JAPANESE, request.values)
        assertThat(anki.duplicateQuery).isNull()
    }

    @Test
    fun `note type fields are cached until invalidated`() = runBlocking<Unit> {
        configure()
        notes.add(Language.JAPANESE, request)
        notes.add(Language.JAPANESE, request)
        val queries = anki.fieldQueries
        notes.duplicateCheckMarkers(Language.JAPANESE)
        assertThat(anki.fieldQueries).isEqualTo(queries)
        notes.invalidate()
        assertThat(notes.duplicateCheckMarkers(Language.JAPANESE)).containsExactly("expression")
        assertThat(anki.fieldQueries).isEqualTo(queries + 1)
        assertThat(notes.usedMarkers(Language.JAPANESE)).containsExactly("expression", "glossary", "sentence", "screenshot")
    }

    @Test
    fun `sentence audio adds media and populates sentence-audio marker`() = runBlocking<Unit> {
        val audioFile = folder.newFile("phrase.opus")
        anki.models[MODEL] = listOf("Word", "Meaning", "Sentence", "Picture", "SentenceAudio")
        configure {
            it.copy(
                fields = it.fields + ("SentenceAudio" to "{sentence-audio}"),
            )
        }
        val result = notes.add(
            Language.JAPANESE,
            request.copy(sentenceAudio = SentenceAudioAttachment.Attached(audioFile)),
        )
        assertThat(result).isEqualTo(AddResult.Added(101))
        assertThat(anki.media).contains(Pair("screenlate_phrase", AnkiDroid.MediaKind.AUDIO))
        val addedFields = anki.added.single().first
        assertThat(addedFields.last()).isEqualTo("[sound:phrase.opus]")
    }

    @Test
    fun `updating note without sentence audio preserves existing sentence audio field`() = runBlocking<Unit> {
        anki.models[MODEL] = listOf("Word", "Meaning", "Sentence", "Picture", "SentenceAudio")
        configure {
            it.copy(
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                overwriteModes = mapOf("Meaning" to OverwriteMode.OVERWRITE, "SentenceAudio" to OverwriteMode.OVERWRITE),
                fields = it.fields + ("SentenceAudio" to "{sentence-audio}"),
            )
        }
        anki.existing += ExistingNote(
            id = 42L,
            modelId = MODEL,
            fields = listOf("猫", "old meaning", "", "", "[sound:existing_recorded.opus]"),
            deckIds = setOf(DECK),
        )
        val result = notes.add(Language.JAPANESE, request.copy(sentenceAudio = SentenceAudioAttachment.Omitted))
        assertThat(result).isEqualTo(AddResult.Updated(42L))
        val updatedFields = anki.updated.single().second
        assertThat(updatedFields[1]).isEqualTo("cat")
        assertThat(updatedFields[4]).isEqualTo("[sound:existing_recorded.opus]")
    }

    @Test
    fun `sentence audio media export failure prevents note creation`() = runBlocking<Unit> {
        anki.models[MODEL] = listOf("Word", "Meaning", "Sentence", "Picture", "SentenceAudio")
        configure {
            it.copy(fields = it.fields + ("SentenceAudio" to "{sentence-audio}"))
        }
        anki.refuseMedia = true
        val tempAudio = folder.newFile("sample.opus")
        val result = notes.add(Language.JAPANESE, request.copy(sentenceAudio = SentenceAudioAttachment.Attached(tempAudio)))
        assertThat(result).isInstanceOf(AddResult.Failed::class.java)
        assertThat(anki.added).isEmpty()
    }

    private companion object {
        const val DECK = 1L
        const val MODEL = 1L
    }

    @Test
    fun `shouldSkipSentenceAudioForDuplicate returns true when all audio fields have keep mode with existing content`() = runBlocking {
        anki.models[MODEL] = listOf("Word", "Meaning", "Sentence", "Picture", "SentenceAudio")
        configure {
            it.copy(
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                overwriteModes = mapOf("Meaning" to OverwriteMode.OVERWRITE, "SentenceAudio" to OverwriteMode.SKIP),
                fields = it.fields + ("SentenceAudio" to "{sentence-audio}"),
            )
        }
        anki.existing += ExistingNote(
            id = 42L,
            modelId = MODEL,
            fields = listOf("猫", "old meaning", "", "", "[sound:existing.opus]"),
            deckIds = setOf(DECK),
        )
        val shouldSkip = notes.shouldSkipSentenceAudioForDuplicate(Language.JAPANESE, mapOf("expression" to "猫"))
        assertThat(shouldSkip).isTrue()
    }

    @Test
    fun `duplicate editor warning follows the overwrite rule even for empty and whitespace-only fields`() = runBlocking {
        anki.models[MODEL] = listOf("Word", "Meaning", "Sentence", "Picture", "SentenceAudio")
        configure {
            it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE,
                overwriteModes = mapOf("SentenceAudio" to OverwriteMode.SKIP),
                fields = it.fields + ("SentenceAudio" to "{sentence-audio}"))
        }
        val duplicate = ExistingNote(42L, MODEL, listOf("猫", "", "", "", ""), setOf(DECK))
        anki.existing += duplicate
        assertThat(notes.shouldSkipSentenceAudioForDuplicate(Language.JAPANESE, request.values)).isTrue()

        settings.update(Language.JAPANESE) { it.copy(overwriteModes = mapOf("SentenceAudio" to OverwriteMode.COALESCE)) }
        assertThat(notes.shouldSkipSentenceAudioForDuplicate(Language.JAPANESE, request.values)).isFalse()
        anki.existing[0] = duplicate.copy(fields = duplicate.fields.dropLast(1) + " ")
        assertThat(notes.shouldSkipSentenceAudioForDuplicate(Language.JAPANESE, request.values)).isTrue()
    }

    @Test
    fun `each language adds with its own settings`() = runBlocking {
        assertThat(notes.status(Language.ENGLISH)).isEqualTo(AnkiStatus.NotConfigured)
        configure()
        assertThat(notes.add(Language.ENGLISH, request)).isEqualTo(AddResult.NotConfigured)
        val japanese = settings.current(Language.JAPANESE)
        settings.update(Language.ENGLISH) { japanese.copy(tags = "english") }
        assertThat(notes.add(Language.ENGLISH, request)).isEqualTo(AddResult.Added(101))
        assertThat(anki.added.single().second).containsExactly("english")
        assertThat(settings.current(Language.JAPANESE).tags).isEqualTo("screenlate, mined")
    }

    @Test
    fun `empty mixed sentence-audio field is updated normally when recording is off and does not report preservation`() = runBlocking {
        configure { it.copy(duplicateBehavior = DuplicateBehavior.OVERWRITE,
            fields = it.fields + ("Sentence" to "{sentence}<br>{sentence-audio}"),
            overwriteModes = mapOf("Meaning" to OverwriteMode.OVERWRITE, "Sentence" to OverwriteMode.OVERWRITE)) }
        anki.existing += ExistingNote(42, MODEL, listOf("猫", "old meaning", "", ""), setOf(DECK))
        val prepared = notes.prepare(notes.freezeTarget(Language.JAPANESE), request.copy(
            values = request.values + ("sentence" to "new sentence"), sentenceAudio = SentenceAudioAttachment.None))
            as NotePreparationResult.Ready
        assertThat(prepared.note.keepsSentenceAudioFields).isFalse()
        assertThat(notes.write(prepared.note)).isEqualTo(AddResult.Updated(42))
        assertThat(anki.updated.single().second[2]).isEqualTo("new sentence<br>")
    }

    @Test
    fun `duplicateLookup returns CHECK_FAILED when backend duplicate query fails`() = runBlocking {
        configure()
        anki.failDuplicateCheck = true
        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values)).isEqualTo(DuplicateLookup.FAILED)
    }

    @Test
    fun `an incomplete duplicate check stops a protected write even after finding a match`() = runBlocking {
        val input = request.copy(alternatePronunciation = mapOf("expression" to "alternate"))
        anki.existing += ExistingNote(42, MODEL, listOf("猫", "old"), setOf(DECK))
        anki.failedDuplicateKey = "alternate"

        for (behavior in listOf(DuplicateBehavior.PREVENT, DuplicateBehavior.OVERWRITE)) {
            configure { it.copy(duplicateCheck = true, duplicateBehavior = behavior) }
            assertThat(notes.add(Language.JAPANESE, input)).isEqualTo(AddResult.DuplicateCheckFailed)
        }
        assertThat(anki.added).isEmpty()
        assertThat(anki.updated).isEmpty()
        assertThat(notes.add(Language.JAPANESE, input, force = true)).isEqualTo(AddResult.Added(101))

        configure { it.copy(duplicateBehavior = DuplicateBehavior.NEW) }
        assertThat(notes.add(Language.JAPANESE, input)).isEqualTo(AddResult.Added(102))
    }

    @Test
    fun `deck root overwrite duplicate lookup fails when decks query transiently returns empty`() = runBlocking {
        val siblingDeck = DECK + 1
        anki.decks.clear()
        anki.decks += AnkiDeck(DECK, "Mining::SubA")
        anki.decks += AnkiDeck(siblingDeck, "Mining::SubB")
        configure {
            it.copy(
                duplicateCheck = true,
                duplicateScope = DuplicateScope.DECK_ROOT,
                duplicateBehavior = DuplicateBehavior.OVERWRITE,
                fields = it.fields + ("Sentence" to "{sentence-audio}"),
            )
        }
        anki.existing += ExistingNote(42, MODEL, listOf("猫", "old", "[sound:a.ogg]"), setOf(siblingDeck))
        anki.decksOverride = { emptyList() }

        assertThat(notes.duplicateLookup(Language.JAPANESE, request.values)).isEqualTo(DuplicateLookup.FAILED)
        assertThat(notes.shouldSkipSentenceAudioForDuplicate(Language.JAPANESE, request.values)).isFalse()
    }
}
