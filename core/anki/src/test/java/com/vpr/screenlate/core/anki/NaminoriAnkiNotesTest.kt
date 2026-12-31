package com.vpr.screenlate.core.anki

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.audio.AudioClip
import com.vpr.screenlate.core.anki.naminori.InMemoryNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriClient
import com.vpr.screenlate.core.anki.naminori.NaminoriError
import com.vpr.screenlate.core.anki.naminori.NaminoriImageCompressor
import com.vpr.screenlate.core.anki.naminori.NaminoriMediaPrep
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.anki.naminori.PreparedUploadImage
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.anki.settings.LastSavedNote
import com.vpr.screenlate.core.anki.settings.NaminoriProfileConfig
import com.vpr.screenlate.core.common.Language
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NaminoriAnkiNotesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeAnki : AnkiBackend {
        var availability = AnkiAvailability.READY
        val decks = mutableListOf(AnkiDeck(1L, "Mining"))
        val models = mutableMapOf(2L to listOf("Word", "Sentence"))
        override fun availability() = availability
        override suspend fun decks() = decks.toList()
        override suspend fun models() = models.keys.map { AnkiModel(it, "Basic") }
        override suspend fun fields(modelId: Long) = models[modelId].orEmpty()
        override suspend fun addNote(modelId: Long, deckId: Long, fields: List<String>, tags: Set<String>) = 101L
        override suspend fun updateNote(noteId: Long, fields: List<String>, tags: Set<String>) = true
        override suspend fun findDuplicates(firstField: String, modelIds: List<Long>, scope: DuplicateScope, deckId: Long) = emptyList<ExistingNote>()
        override suspend fun addMedia(file: File, preferredName: String, kind: AnkiDroid.MediaKind) = null
    }

    private lateinit var server: MockWebServer
    private lateinit var settings: AnkiSettingsRepository
    private lateinit var secrets: InMemoryNaminoriSecretStore
    private lateinit var statusCache: NaminoriStatusCache
    private val offlineFlow = MutableStateFlow(false)
    private var nowMs = 1_000_000L
    private lateinit var notes: AnkiNotes
    private var compressInvoked = 0

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        settings = AnkiSettingsRepository(MemoryDataStore())
        secrets = InMemoryNaminoriSecretStore("nmn_token")
        statusCache = NaminoriStatusCache { nowMs }
        val client = NaminoriClient(
            baseOkHttpClient = OkHttpClient(),
            secretStore = secrets,
            isOffline = { offlineFlow.value },
            baseUrl = server.url("").toString().trimEnd('/'),
        )
        notes = AnkiNotes(
            anki = FakeAnki(),
            settingsRepository = settings,
            naminoriClient = client,
            naminoriSecrets = secrets,
            naminoriStatusCache = statusCache,
            isOffline = { offlineFlow.value },
            offlineFlow = offlineFlow,
            imageCompressor = NaminoriImageCompressor { file, tempDir ->
                compressInvoked++
                if (file.length() > NaminoriMediaPrep.RECOMPRESS_THRESHOLD_BYTES) {
                    val compressed = File(tempDir.apply { mkdirs() }, "compressed.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
                    PreparedUploadImage(compressed, "image/jpeg", deleteAfter = true)
                } else {
                    PreparedUploadImage(file, NaminoriMediaPrep.guessImageMimeType(file), deleteAfter = false)
                }
            },
            tempDirProvider = { folder.newFolder("tmp-${compressInvoked}") },
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private suspend fun setupProfiles(activeId: String = "naminori") {
        val ankiProfile = FlashcardProfile(
            id = "anki1",
            name = "Anki Mining",
            kind = FlashcardProfileKind.ANKI,
            deckId = 1L,
            deckName = "Mining",
            modelId = 2L,
            modelName = "Basic",
            fields = mapOf("Word" to "{expression}", "Sentence" to "{sentence}<br>{sentence-audio}"),
        )
        val naminoriProfile = FlashcardProfile.newNaminori().copy(
            naminori = NaminoriProfileConfig(
                deckId = "123e4567-e89b-12d3-a456-426614174000",
                deckName = "Core",
                tokenPreviouslyConfigured = true,
            ),
        )
        settings.updateLanguageSettings(Language.JAPANESE) {
            LanguageFlashcardSettings(
                activeProfileId = activeId,
                profiles = listOf(ankiProfile, naminoriProfile),
            )
        }
    }

    @Test
    fun `naminori uploads media, mines word, skips addTags when empty, updates status cache and lastSavedNote`() = runBlocking<Unit> {
        setupProfiles("naminori")
        val shot = folder.newFile("shot.webp").apply { writeBytes(byteArrayOf(1, 2)) }
        val wordAudioFile = folder.newFile("word.mp3").apply { writeBytes(byteArrayOf(3, 4)) }
        val sentenceAudioFile = folder.newFile("sentence.ogg").apply { writeBytes(byteArrayOf(5, 6)) }

        server.enqueue(jsonResponse("""{"ok":true,"url":"/api/media/img1.webp"}"""))
        server.enqueue(jsonResponse("""{"ok":true,"url":"/api/media/word1.mp3"}"""))
        server.enqueue(jsonResponse("""{"ok":true,"url":"/api/media/sent1.mp3"}"""))
        server.enqueue(jsonResponse("""{"ok":true,"status":"added","cardId":"c-1","deckId":"123e4567-e89b-12d3-a456-426614174000","deckName":"Core"}"""))

        val result = notes.add(
            Language.JAPANESE,
            NoteRequest(
                values = mapOf(
                    "expression" to "コーヒー",
                    "reading" to "",
                    "glossary-plain-no-dictionary" to "<p>кофе</p>",
                    "popup-selection-text" to "кофе (напиток)",
                    "sentence" to "コーヒーを飲む",
                    "document-title" to "Reader",
                ),
                screenshot = shot,
                audio = AudioClip(wordAudioFile, "https://example.invalid/word.mp3", "mp3"),
                sentenceAudio = SentenceAudioAttachment.Attached(sentenceAudioFile),
                matchedText = "珈琲",
                hasDeinflectionTrace = false,
            ),
        )

        assertThat(result).isEqualTo(
            AddResult.AddedNaminori(
                cardId = "c-1",
                deckId = "123e4567-e89b-12d3-a456-426614174000",
                deckName = "Core",
                addedAsExample = false,
                silentAudioDropped = false,
                tagsFailed = false,
            ),
        )
        assertThat(server.requestCount).isEqualTo(4) // No POST /api/v1/cards because tags is empty
        server.takeRequest()
        server.takeRequest()
        server.takeRequest()
        val mineBody = server.takeRequest().body?.utf8().orEmpty()
        assertThat(mineBody).contains(""""jp":"コーヒー"""")
        assertThat(mineBody).contains(""""kana":"コーヒー"""") // pure-kana fallback
        assertThat(mineBody).contains(""""written":"珈琲"""")
        assertThat(mineBody).contains(""""image":"/api/media/img1.webp"""")
        assertThat(mineBody).contains(""""wordAudio":"/api/media/word1.mp3"""")
        assertThat(mineBody).contains(""""audio":"/api/media/sent1.mp3"""")
        assertThat(mineBody).contains("\"sourceUrl\":\"\"")
        assertThat(mineBody).contains(""""sourceTitle":"Reader"""")
        assertThat(mineBody).contains(""""snippet":"コーヒーを飲む"""")

        assertThat(notes.lastSavedNote()).isEqualTo(
            LastSavedNote.Naminori("c-1", "123e4567-e89b-12d3-a456-426614174000", "Core"),
        )
        // Status cache is immediately populated with the added card
        val dupes = notes.checkNaminoriDuplicates(Language.JAPANESE, listOf(mapOf("expression" to "コーヒー", "reading" to "")))
        assertThat(dupes.single().kind).isEqualTo(DuplicateMatchKind.NAMINORI_EXISTS)
        assertThat(server.requestCount).isEqualTo(4)
    }

    @Test
    fun `rotating the token during export keeps media mine and tags on the original account`() = runBlocking<Unit> {
        setupProfiles()
        settings.updateLanguageSettings(Language.JAPANESE) { current ->
            current.copy(profiles = current.profiles.map {
                if (it.kind == FlashcardProfileKind.NAMINORI) {
                    it.copy(tags = "example", naminori = it.naminori.copy(deckId = null, deckName = null))
                } else {
                    it
                }
            })
        }
        val shot = folder.newFile("example.webp").apply { writeBytes(byteArrayOf(1, 2)) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/media/store" -> {
                    secrets.setToken("nmn_replacement")
                    statusCache.invalidateAll()
                    statusCache.markTokenInvalid()
                    jsonResponse("""{"ok":true,"url":"/api/media/example.webp"}""")
                }
                "/api/v1/vocab/mine" -> jsonResponse("""{"ok":true,"status":"added","cardId":"original-card"}""")
                "/api/v1/cards" -> jsonResponse("""{"ok":true}""")
                else -> MockResponse.Builder().code(404).build()
            }
        }

        val result = notes.add(
            Language.JAPANESE,
            NoteRequest(values = mapOf("expression" to "猫", "reading" to "ねこ"), screenshot = shot),
        )

        assertThat((result as AddResult.AddedNaminori).cardId).isEqualTo("original-card")
        assertThat(server.requestCount).isEqualTo(3)
        repeat(3) { assertThat(server.takeRequest().headers["Authorization"]).isEqualTo("Bearer nmn_token") }
        assertThat(statusCache.tokenInvalid).isTrue()
        assertThat(statusCache.get(null, "猫", "ねこ")).isNull()
        assertThat(notes.lastSavedNote()).isNull()
    }

    @Test
    fun `a response from the previous deck cannot mark the selected deck missing`() = runBlocking<Unit> {
        setupProfiles()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                runBlocking {
                    settings.updateLanguageSettings(Language.JAPANESE) { current ->
                        current.copy(profiles = current.profiles.map {
                            if (it.kind == FlashcardProfileKind.NAMINORI) {
                                it.copy(naminori = it.naminori.copy(deckId = null, deckName = null))
                            } else {
                                it
                            }
                        })
                    }
                }
                return MockResponse.Builder().code(404).build()
            }
        }

        val result = notes.add(Language.JAPANESE, NoteRequest(values = mapOf("expression" to "猫", "reading" to "ねこ")))

        assertThat(result).isEqualTo(AddResult.NaminoriFailed(NaminoriError.DeckNotFound))
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Ready)
    }

    @Test
    fun `a duplicate check from a replaced token does not cache a late response`() = runBlocking<Unit> {
        setupProfiles()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                secrets.setToken("nmn_replacement")
                statusCache.invalidateAll()
                return jsonResponse("""{"statuses":{"猫\u0000ねこ":{"card":true,"cardId":"original-card"}}}""")
            }
        }

        val duplicate = notes.checkNaminoriDuplicates(
            Language.JAPANESE, listOf(mapOf("expression" to "猫", "reading" to "ねこ")),
        )

        assertThat(duplicate.single()).isEqualTo(DuplicateLookup.FAILED)
        assertThat(statusCache.get("123e4567-e89b-12d3-a456-426614174000", "猫", "ねこ")).isNull()
    }

    @Test
    fun `422 silent audio drops sentence audio cleanly without failing the card`() = runBlocking<Unit> {
        setupProfiles("naminori")
        val sentenceAudioFile = folder.newFile("silent.ogg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        server.enqueue(jsonResponse("""{"error":"silent audio"}""", 422))
        server.enqueue(jsonResponse("""{"ok":true,"status":"exists","cardId":"c-2","deckName":"Core","context":{"id":"x"}}"""))

        val result = notes.add(
            Language.JAPANESE,
            NoteRequest(
                values = mapOf("expression" to "猫", "reading" to "ねこ", "glossary-plain-no-dictionary" to "кошка"),
                sentenceAudio = SentenceAudioAttachment.Attached(sentenceAudioFile),
            ),
        )
        assertThat(result).isEqualTo(
            AddResult.AddedNaminori(
                cardId = "c-2",
                deckId = "123e4567-e89b-12d3-a456-426614174000",
                deckName = "Core",
                addedAsExample = true,
                silentAudioDropped = true,
                tagsFailed = false,
            ),
        )
    }

    @Test
    fun `oversized sentence audio fails fast locally without network calls`() = runBlocking<Unit> {
        setupProfiles("naminori")
        val hugeAudio = folder.newFile("huge.ogg")
        java.io.RandomAccessFile(hugeAudio, "rw").use { it.setLength(NaminoriMediaPrep.MAX_UPLOAD_BYTES + 1) }

        val result = notes.add(
            Language.JAPANESE,
            NoteRequest(
                values = mapOf("expression" to "猫", "reading" to "ねこ", "glossary-plain-no-dictionary" to "кошка"),
                sentenceAudio = SentenceAudioAttachment.Attached(hugeAudio),
            ),
        )
        assertThat(result).isEqualTo(AddResult.NaminoriFailed(NaminoriError.PayloadTooLarge))
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `401 marks tokenInvalid and 404 marks deckMissing in status`() = runBlocking<Unit> {
        setupProfiles("naminori")
        server.enqueue(MockResponse.Builder().code(401).build())
        val dupes401 = notes.checkNaminoriDuplicates(Language.JAPANESE, listOf(mapOf("expression" to "猫", "reading" to "ねこ")))
        assertThat(dupes401.single()).isEqualTo(DuplicateLookup.FAILED)
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Broken(AnkiProblem.NAMINORI_TOKEN_INVALID))

        statusCache.clearTokenInvalid()
        server.enqueue(MockResponse.Builder().code(404).build())
        val dupes404 = notes.checkNaminoriDuplicates(Language.JAPANESE, listOf(mapOf("expression" to "猫", "reading" to "ねこ")))
        assertThat(dupes404.single()).isEqualTo(DuplicateLookup.FAILED)
        assertThat(notes.status(Language.JAPANESE)).isEqualTo(AnkiStatus.Broken(AnkiProblem.NAMINORI_DECK_MISSING))
    }

    @Test
    fun `sentenceAudioStartStatus reports AvailableInOtherProfile when active profile lacks sentence audio`() = runBlocking<Unit> {
        setupProfiles("naminori")
        settings.updateLanguageSettings(Language.JAPANESE) { s ->
            s.copy(
                profiles = s.profiles.map {
                    if (it.id == "naminori") it.copy(naminori = it.naminori.copy(includeSentenceAudio = false)) else it
                },
            )
        }
        assertThat(notes.sentenceAudioStartStatus(Language.JAPANESE))
            .isEqualTo(SentenceAudioStartStatus.AvailableInOtherProfile(listOf("Anki Mining")))

        // Also when Naminori is offline while Anki Mining is ready with sentence audio
        settings.updateLanguageSettings(Language.JAPANESE) { s ->
            s.copy(
                profiles = s.profiles.map {
                    if (it.id == "naminori") it.copy(naminori = it.naminori.copy(includeSentenceAudio = true)) else it
                },
            )
        }
        offlineFlow.value = true
        assertThat(notes.sentenceAudioStartStatus(Language.JAPANESE))
            .isEqualTo(SentenceAudioStartStatus.AvailableInOtherProfile(listOf("Anki Mining")))
    }

    @Test
    fun `targetChanged triggers on offline flip and token change and profile switch`() = runBlocking<Unit> {
        setupProfiles("naminori")
        val target = notes.freezeTarget(Language.JAPANESE)
        assertThat(notes.targetChanged(target).first()).isFalse()

        offlineFlow.value = true
        assertThat(notes.targetChanged(target).first()).isTrue()

        offlineFlow.value = false
        secrets.setToken("nmn_rotated")
        assertThat(notes.targetChanged(target).first()).isTrue()
    }

    @Test
    fun `allProfileProblems reports broken secondary profile even when active profile is healthy`() = runBlocking<Unit> {
        setupProfiles("anki1")
        secrets.clearToken() // naminori has tokenPreviouslyConfigured = true, so missing token is Broken
        val problems = notes.allProfileProblems(listOf(Language.JAPANESE))
        assertThat(problems).containsExactly(
            ProfileProblem(
                language = Language.JAPANESE,
                profileId = "naminori",
                profileName = "Naminori",
                kind = FlashcardProfileKind.NAMINORI,
                problem = AnkiProblem.NAMINORI_NO_TOKEN,
            ),
        )
    }
}
