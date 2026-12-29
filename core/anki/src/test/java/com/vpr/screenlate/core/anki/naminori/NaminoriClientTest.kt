package com.vpr.screenlate.core.anki.naminori

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NaminoriClientTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var secrets: InMemoryNaminoriSecretStore
    private var offline = false
    private lateinit var client: NaminoriClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        secrets = InMemoryNaminoriSecretStore("nmn_test_secret_token")
        offline = false
        client = NaminoriClient(
            baseOkHttpClient = OkHttpClient(),
            secretStore = secrets,
            isOffline = { offline },
            baseUrl = server.url("").toString().trimEnd('/'),
        )
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test
    fun `getMe and getDecks parse sanitized data and attach Bearer header`() = runBlocking<Unit> {
        server.enqueue(jsonResponse("""{"name":"\u202ETaro\u202C","vocabLearned":42}"""))
        server.enqueue(
            jsonResponse(
                """{"decks":[{"id":"123e4567-e89b-12d3-a456-426614174000","name":"Core","path":"Japanese::Core","isDefault":true}]}""",
            ),
        )

        val me = client.getMe() as NaminoriResult.Success
        assertThat(me.value).isEqualTo(NaminoriAccount(name = "Taro", vocabLearned = 42))
        val meReq = server.takeRequest()
        assertThat(meReq.url.encodedPath).isEqualTo("/api/v1/me")
        assertThat(meReq.headers["Authorization"]).isEqualTo("Bearer nmn_test_secret_token")

        val decks = client.getDecks() as NaminoriResult.Success
        assertThat(decks.value).containsExactly(
            NaminoriDeck(
                id = "123e4567-e89b-12d3-a456-426614174000",
                name = "Core",
                path = "Japanese::Core",
                isDefault = true,
            ),
        )
    }

    @Test
    fun `offline mode blocks every request before touching socket`() = runBlocking<Unit> {
        offline = true
        assertThat(client.getMe()).isEqualTo(NaminoriResult.Failure(NaminoriError.Offline))
        assertThat(client.getDecks()).isEqualTo(NaminoriResult.Failure(NaminoriError.Offline))
        assertThat(client.checkStatus(listOf(NaminoriWordQuery("猫", "ねこ")))).isEqualTo(NaminoriResult.Failure(NaminoriError.Offline))
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `checkStatus batches homographs and parses elsewhere`() = runBlocking<Unit> {
        val key1 = "橋\u0000はし"
        val key2 = "猫\u0000ねこ"
        server.enqueue(
            jsonResponse(
                """
                {
                  "statuses": {
                    "橋\u0000はし": { "card": true, "cardId": "c1", "deck": { "id": "d1", "name": "Mining" }, "state": "review", "suspended": false },
                    "猫\u0000ねこ": { "card": false, "suspended": false, "deck": null, "elsewhere": { "deckName": "Other" } }
                  }
                }
                """.trimIndent(),
            ),
        )

        val result = client.checkStatus(
            listOf(NaminoriWordQuery("橋", "はし"), NaminoriWordQuery("猫", "ねこ")),
            deckId = "d1",
        ) as NaminoriResult.Success

        assertThat(result.value[key1]).isEqualTo(
            NaminoriWordStatus(card = true, cardId = "c1", deckName = "Mining", state = "review"),
        )
        assertThat(result.value[key2]).isEqualTo(
            NaminoriWordStatus(card = false, elsewhereName = "Other"),
        )
        val req = server.takeRequest()
        assertThat(req.url.encodedPath).isEqualTo("/api/v1/vocab/status")
        assertThat(req.body?.utf8()).contains(""""deckId":"d1"""")
    }

    @Test
    fun `uploadMedia sends Idempotency-Key and validates returned path and errors`() = runBlocking<Unit> {
        val file = folder.newFile("clip.ogg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        server.enqueue(jsonResponse("""{"ok":true,"url":"/api/media/clip_1.mp3"}"""))
        val ok = client.uploadMedia(file, "audio/ogg", "idem-123")
        assertThat(ok).isEqualTo(NaminoriResult.Success("/api/media/clip_1.mp3"))
        val req = server.takeRequest()
        assertThat(req.headers["Idempotency-Key"]).isEqualTo("idem-123")

        // Reject traversal path from server
        server.enqueue(jsonResponse("""{"ok":true,"url":"/api/media/../etc/passwd"}"""))
        assertThat(client.uploadMedia(file, "audio/ogg", "idem-124"))
            .isEqualTo(NaminoriResult.Failure(NaminoriError.BadResponse))

        // 422 silent audio
        server.enqueue(jsonResponse("""{"error":"silent audio"}""", 422))
        assertThat(client.uploadMedia(file, "audio/ogg", "idem-125"))
            .isEqualTo(NaminoriResult.Failure(NaminoriError.SilentAudio))

        // 413 and 507
        server.enqueue(MockResponse.Builder().code(413).build())
        assertThat(client.uploadMedia(file, "audio/ogg", "idem-126"))
            .isEqualTo(NaminoriResult.Failure(NaminoriError.PayloadTooLarge))

        server.enqueue(MockResponse.Builder().code(507).build())
        assertThat(client.uploadMedia(file, "audio/ogg", "idem-127"))
            .isEqualTo(NaminoriResult.Failure(NaminoriError.QuotaExceeded))
    }

    @Test
    fun `mineWord sends required text strings and addTags and classifies 401 404 429 and redirects`() = runBlocking<Unit> {
        server.enqueue(
            jsonResponse(
                """{"ok":true,"status":"exists","cardId":"c-99","deckId":"d-1","deckName":"JP","context":"scene","selectionKept":true}""",
            ),
        )
        val mined = client.mineWord(
            NaminoriMineRequest(
                jp = "猫",
                kana = "ねこ",
                ru = "кошка",
                written = null,
                deckId = "d-1",
                text = NaminoriMineText(sourceTitle = "Book", snippet = "猫がいる"),
            ),
        ) as NaminoriResult.Success
        assertThat(mined.value).isEqualTo(
            NaminoriMineResponse(status = "exists", cardId = "c-99", deckId = "d-1", deckName = "JP", contextAdded = true),
        )
        val mineBody = server.takeRequest().body?.utf8().orEmpty()
        assertThat(mineBody).contains(""""kind":"manga"""")
        assertThat(mineBody).contains("\"sourceUrl\":\"\"")
        assertThat(mineBody).contains(""""sourceTitle":"Book"""")
        assertThat(mineBody).contains(""""snippet":"猫がいる"""")

        server.enqueue(
            jsonResponse(
                """{"ok":true,"status":"exists","cardId":"c-99","deckId":"d-1","deckName":"JP","context":"none"}""",
            ),
        )
        val noCtx = client.mineWord(
            NaminoriMineRequest(jp = "猫", kana = "ねこ", ru = "кошка", text = NaminoriMineText(image = "/api/media/a.webp")),
        ) as NaminoriResult.Success
        assertThat(noCtx.value.contextAdded).isFalse()
        val mediaOnlyBody = server.takeRequest().body?.utf8().orEmpty()
        assertThat(mediaOnlyBody).contains("\"sourceUrl\":\"\"")
        assertThat(mediaOnlyBody).contains("\"sourceTitle\":\"\"")
        assertThat(mediaOnlyBody).contains("\"snippet\":\"\"")
        assertThat(mediaOnlyBody).contains(""""image":"/api/media/a.webp"""")

        server.enqueue(
            jsonResponse(
                """{"ok":true,"status":"exists","cardId":"c-99","deckId":"d-1","deckName":"JP","context":false}""",
            ),
        )
        val boolCtx = client.mineWord(
            NaminoriMineRequest(jp = "猫", kana = "ねこ", ru = "кошка"),
        ) as NaminoriResult.Success
        assertThat(boolCtx.value.contextAdded).isFalse()
        server.takeRequest()

        server.enqueue(jsonResponse("""{"ok":true}"""))
        assertThat(client.addTags("c-99", listOf("anime", "core"))).isEqualTo(NaminoriResult.Success(Unit))
        val tagBody = server.takeRequest().body?.utf8().orEmpty()
        assertThat(tagBody).contains(""""action":"addTags"""")

        server.enqueue(MockResponse.Builder().code(401).build())
        assertThat(client.getMe()).isEqualTo(NaminoriResult.Failure(NaminoriError.Unauthorized))

        server.enqueue(MockResponse.Builder().code(404).build())
        assertThat(client.checkStatus(listOf(NaminoriWordQuery("猫", "ねこ")), "missing"))
            .isEqualTo(NaminoriResult.Failure(NaminoriError.DeckNotFound))

        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "45").build())
        assertThat(client.getMe()).isEqualTo(NaminoriResult.Failure(NaminoriError.RateLimited(45)))

        // Redirects must not be followed
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://evil.example/steal").build())
        assertThat(client.getMe()).isEqualTo(NaminoriResult.Failure(NaminoriError.BadResponse))
        assertThat(server.requestCount).isEqualTo(8)
    }

    @Test
    fun `rejects responses exceeding 2 MiB`() = runBlocking<Unit> {
        val oversized = Buffer().write(ByteArray(2 * 1024 * 1024 + 64) { 'a'.code.toByte() })
        server.enqueue(MockResponse.Builder().code(200).body(oversized).build())
        assertThat(client.getMe()).isEqualTo(NaminoriResult.Failure(NaminoriError.BadResponse))
    }

    @Test
    fun `cancelling coroutine rethrows CancellationException instead of returning NetworkError`() = runBlocking<Unit> {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"ok":true,"name":"slow"}""")
                .bodyDelay(5, java.util.concurrent.TimeUnit.SECONDS)
                .build(),
        )
        var returned: NaminoriResult<*>? = null
        var caughtCancel = false
        val job = launch(Dispatchers.IO) {
            try {
                returned = client.getMe()
            } catch (e: CancellationException) {
                caughtCancel = true
                throw e
            }
        }
        delay(150)
        job.cancel()
        job.join()
        assertThat(caughtCancel).isTrue()
        assertThat(returned).isNull()
    }

    @Test
    fun `summarizeSafeErrorBody keeps only schema metadata and drops free-form text and secrets`() {
        val raw = """
            {
              "error": "invalid_body",
              "code": "VALIDATION_ERROR",
              "issues": [
                {"path": ["text", "kind"], "code": "invalid_enum_value", "received": "nmn_secret_123", "message": "bad 猫 value"},
                {"path": ["ru"], "code": "too_big", "maximum": 1000, "message": "перевод слишком длинный"}
              ]
            }
        """.trimIndent()
        val summary = NaminoriClient.summarizeSafeErrorBody(raw)
        assertThat(summary).contains("error=invalid_body")
        assertThat(summary).contains("code=validation_error")
        assertThat(summary).contains("path=text.kind code=invalid_enum_value")
        assertThat(summary).contains("path=ru code=too_big maximum=1000")
        assertThat(summary).doesNotContain("nmn_secret_123")
        assertThat(summary).doesNotContain("猫")
        assertThat(summary).doesNotContain("перевод")
        assertThat(NaminoriClient.summarizeSafeErrorBody("not json 猫")).isEmpty()

        val naminoriZod = """
            {
              "ok": false,
              "error": "bad input",
              "message": "Сервер не понял запрос",
              "details": {
                "text": ["Invalid input: expected string from MyMangaApp"],
                "ru": ["Too big: expected string to have <=1500 characters"]
              }
            }
        """.trimIndent()
        val zodSummary = NaminoriClient.summarizeSafeErrorBody(naminoriZod)
        assertThat(zodSummary).contains("error=bad input")
        assertThat(zodSummary).contains("details={text:1,ru:1}")
        assertThat(zodSummary).doesNotContain("MyMangaApp")
        assertThat(zodSummary).doesNotContain("Сервер")
    }
}
