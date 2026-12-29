package com.vpr.screenlate.core.anki.audio

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.MemoryDataStore
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.ArabicSupport
import com.vpr.screenlate.core.common.network.NetworkModule
import com.vpr.screenlate.core.common.network.OfflineModeException
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import java.net.ServerSocket
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit

class AudioFinderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()

    /** Requests as the app sent them, before being redirected to the test server. */
    private val requests = Collections.synchronizedList(mutableListOf<okhttp3.Request>())

    /** Every request fails as without a network. */
    @Volatile private var offline = false

    /** Answers by path; everything else is a 404. */
    private val routes = Collections.synchronizedMap(mutableMapOf<String, () -> MockResponse>())

    /** The index of each request on its connection, as the server saw it. */
    private val exchangeIndexes = Collections.synchronizedList(mutableListOf<Int>())

    /** The finder's clock for tests that create a finder with it. */
    @Volatile private var now = 0L

    private lateinit var client: OkHttpClient
    private lateinit var settings: AudioSettingsRepository
    private lateinit var finder: AudioFinder

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                exchangeIndexes += request.exchangeIndex
                return routes[request.url.encodedPath]?.invoke() ?: MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        // Every host goes to the test server, so the fixed hosts of the built-in sources are covered too.
        client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                if (offline) throw java.net.UnknownHostException(original.url.host)
                requests += original
                val url = original.url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
                chain.proceed(original.newBuilder().url(url).build())
            }
            .build()
        settings = AudioSettingsRepository(MemoryDataStore())
        finder = AudioFinder(folder.newFolder("audio"), client, settings)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun audio(bytes: ByteArray = byteArrayOf(1, 2, 3), type: String = "audio/mpeg", delayMs: Long = 0) =
        MockResponse.Builder().code(200).addHeader("Content-Type", type).body(Buffer().write(bytes))
            .headersDelay(delayMs, TimeUnit.MILLISECONDS)
            .build()

    private fun text(body: String, type: String = "text/html") =
        MockResponse.Builder().code(200).addHeader("Content-Type", type).body(body).build()

    private companion object {
        /** مُدَرِّس with the shadda before the kasra, as some dictionaries write it, and in NFC, kasra first. */
        const val MUDARRIS_SHADDA_FIRST = "\u0645\u064F\u062F\u064E\u0631\u0651\u0650\u0633"
        const val MUDARRIS_NFC = "\u0645\u064F\u062F\u064E\u0631\u0650\u0651\u0633"
    }

    private fun sources(vararg sources: AudioSource) = runBlocking { settings.update(Language.JAPANESE) { it.copy(sources = sources.toList()) } }

    private fun find(term: String = "猫", reading: String = "ねこ") = runBlocking { finder.find(term, reading, Language.JAPANESE) }

    @Test
    fun `changing the region order selects new audio without waiting for the cache to expire`() = runBlocking<Unit> {
        finder = AudioFinder(folder.newFolder("regions"), client, settings, clock = { now })
        settings.update(Language.ENGLISH) { it.copy(sources = listOf(AudioSource(AudioSourceType.WIKTIONARY))) }
        routes["/w/api.php"] = {
            if (requests.last().url.queryParameter("list") == "search") {
                text("""{"query":{"search":[{"title":"File:En-us-water.ogg"},{"title":"File:En-uk-water.ogg"}]}}""", "application/json")
            } else {
                text("""{"query":{"pages":{"1":{"title":"File:En-us-water.ogg","imageinfo":[{"url":"https://upload.example/us.ogg"}]},"2":{"title":"File:En-uk-water.ogg","imageinfo":[{"url":"https://upload.example/uk.ogg"}]}}}}""", "application/json")
            }
        }
        routes["/us.ogg"] = { audio(byteArrayOf(1), "audio/ogg") }
        routes["/uk.ogg"] = { audio(byteArrayOf(2), "audio/ogg") }

        val us = finder.find("water", "", Language.ENGLISH)!!
        assertThat(us.file.readBytes()).isEqualTo(byteArrayOf(1))
        val before = requests.size
        assertThat(finder.find("water", "", Language.ENGLISH)).isSameInstanceAs(us)
        assertThat(requests).hasSize(before)

        settings.update(Language.ENGLISH) { it.copy(regions = listOf("uk", "us", "other")) }
        val uk = finder.find("water", "", Language.ENGLISH)!!
        assertThat(uk.url).isEqualTo("https://upload.example/uk.ogg")
        assertThat(uk.file.readBytes()).isEqualTo(byteArrayOf(2))
        assertThat(now).isEqualTo(0L)
        assertThat(finder.pronunciation("water", "", Language.ENGLISH)).isEqualTo(Pronunciation.Clip(uk))
    }

    @Test
    fun `url template downloads the clip`() {
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}&reading={reading}"))
        routes["/word"] = { audio(byteArrayOf(7, 8)) }
        val clip = find()!!
        assertThat(clip.extension).isEqualTo("mp3")
        assertThat(clip.file.readBytes()).isEqualTo(byteArrayOf(7, 8))
        val request = requests.single()
        assertThat(request.url.queryParameter("term")).isEqualTo("猫")
        assertThat(request.url.queryParameter("reading")).isEqualTo("ねこ")
        assertThat(request.header("User-Agent")).startsWith("Screenlate")
    }

    @Test
    fun `a clip is saved after the system cleared the cache directory`() {
        val directory = folder.newFolder("cleared")
        finder = AudioFinder(directory, client, settings)
        directory.deleteRecursively()
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}"))
        routes["/word"] = { audio(byteArrayOf(7, 8)) }
        assertThat(find()!!.file.readBytes()).isEqualTo(byteArrayOf(7, 8))
    }

    @Test
    fun `a missing clip is remembered, a server error is not`() {
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}"))
        assertThat(find()).isNull()
        assertThat(find()).isNull()
        assertThat(requests).hasSize(1)
        assertThat(finder.recentFailures()).isEmpty()

        routes["/word"] = { MockResponse.Builder().code(503).build() }
        assertThat(find("犬", "いぬ")).isNull()
        assertThat(find("犬", "いぬ")).isNull()
        assertThat(requests).hasSize(3)
        assertThat(finder.recentFailures().single().error).isEqualTo(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 503"))
        finder.clearFailures()
        assertThat(finder.recentFailures()).isEmpty()
    }

    @Test
    fun `a clip remembered as missing is asked again after the sources changed`() {
        sources(AudioSource(AudioSourceType.URL, "https://first.example/word?term={term}"))
        assertThat(find()).isNull()
        sources(AudioSource(AudioSourceType.URL, "https://second.example/clip?term={term}"))
        routes["/clip"] = { audio() }
        assertThat(find()?.url).startsWith("https://second.example/clip")
    }

    @Test
    fun `no audio found without a network is asked again later`() {
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}"))
        routes["/word"] = { audio() }
        offline = true
        assertThat(find()).isNull()
        assertThat(finder.recentFailures()).isEmpty()
        offline = false
        assertThat(find()).isNotNull()
    }

    @Test
    fun `url templates take the language`() {
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}&lang={language}"))
        routes["/word"] = { audio() }
        find()
        assertThat(requests.single().url.queryParameter("lang")).isEqualTo("ja")
    }

    @Test
    fun `a clip larger than any word recording is not read`() {
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/stream?term={term}"))
        routes["/stream"] = { audio(ByteArray(10 * 1024 * 1024 + 1)) }
        assertThat(find()).isNull()
    }

    @Test
    fun `the extension comes from the content type or the url's file name`() {
        assertThat(AudioFinder.extensionFor("audio/webm", "https://a.example/x")).isEqualTo("webm")
        assertThat(AudioFinder.extensionFor("application/octet-stream", "https://a.example/clip.OGG?x=1")).isEqualTo("ogg")
        // A dot in the host or a folder is not an extension.
        assertThat(AudioFinder.extensionFor("", "https://audio.example.com/word?term=a.b")).isEqualTo("mp3")
        assertThat(AudioFinder.extensionFor("", "https://audio.example.com")).isEqualTo("mp3")
        assertThat(AudioFinder.extensionFor("", "https://a.example/v1.2/word")).isEqualTo("mp3")
    }

    @Test
    fun `pages instead of audio are not clips`() {
        sources(
            AudioSource(AudioSourceType.URL, "https://first.example/page?term={term}"),
            AudioSource(AudioSourceType.URL, "https://second.example/clip.ogg?term={term}"),
        )
        routes["/page"] = { text("<html>not found</html>") }
        routes["/clip.ogg"] = { audio(type = "application/octet-stream") }
        val clip = find()!!
        assertThat(clip.url).startsWith("https://second.example/clip.ogg")
        assertThat(clip.extension).isEqualTo("ogg")
    }

    @Test
    fun `custom json lists named clips with resolved urls`() = runBlocking<Unit> {
        val source = AudioSource(AudioSourceType.CUSTOM_JSON, "https://local.example/list?term={term}")
        routes["/list"] = {
            text("""{"type": "audioSourceList", "audioSources": [{"name": "Speaker A", "url": "/a.mp3"}, {"url": "https://cdn.example/b.opus"}]}""", "application/json")
        }
        val candidates = finder.candidates("猫", "ねこ", Language.JAPANESE, listOf(source))
        assertThat(candidates.map { it.url }).containsExactly("https://local.example/a.mp3", "https://cdn.example/b.opus").inOrder()
        assertThat(candidates.map { it.name }).containsExactly("Speaker A", "").inOrder()
        assertThat(candidates.map { it.id }).containsExactly("0:0", "0:1").inOrder()

        routes["/a.mp3"] = { audio() }
        assertThat(finder.download(candidates[0], "猫", "ねこ")).isNotNull()
    }

    @Test
    fun `custom json files named by a local address come from the list's host`() = runBlocking<Unit> {
        val list = """{"audioSources": [{"url": "http://0.0.0.0:5050/a.opus"}, {"url": "http://localhost:5050/b.opus"}, {"url": "https://cdn.example/c.opus"}]}"""
        routes["/list"] = { text(list, "application/json") }
        val remote = AudioSource(AudioSourceType.CUSTOM_JSON, "https://audio.example:8443/list?term={term}")
        assertThat(finder.candidates("猫", "ねこ", Language.JAPANESE, listOf(remote)).map { it.url }).containsExactly(
            "https://audio.example:8443/a.opus",
            "https://audio.example:8443/b.opus",
            "https://cdn.example/c.opus",
        ).inOrder()

        val local = AudioSource(AudioSourceType.CUSTOM_JSON, "http://127.0.0.1:5050/list?term={term}")
        assertThat(finder.candidates("猫", "ねこ", Language.JAPANESE, listOf(local)).map { it.url }).containsExactly(
            "http://0.0.0.0:5050/a.opus",
            "http://localhost:5050/b.opus",
            "https://cdn.example/c.opus",
        ).inOrder()
    }

    @Test
    fun `custom json that is not a source list is reported as such`() = runBlocking<Unit> {
        val source = AudioSource(AudioSourceType.CUSTOM_JSON, "https://audio.example/list?term={term}")
        routes["/list"] = { text("<html>login</html>") }
        val error = finder.test(source, "猫", "ねこ", Language.JAPANESE).exceptionOrNull()!!
        assertThat(AudioError.of(error).kind).isEqualTo(AudioError.Kind.NOT_A_LIST)
        routes["/list"] = { text("""["a.mp3"]""", "application/json") }
        assertThat(finder.recentFailures()).isNotEmpty()
        assertThat(finder.test(source, "猫", "ねこ", Language.JAPANESE).exceptionOrNull()).isNotNull()
        assertThat(finder.recentFailures().single().error.kind).isEqualTo(AudioError.Kind.NOT_A_LIST)
    }

    @Test
    fun `japanesepod101 asks by kana and kanji`() {
        sources(AudioSource(AudioSourceType.JAPANESE_POD_101))
        routes["/dictionary/japanese/audiomp3.php"] = { audio() }
        assertThat(find()).isNotNull()
        val url = requests.single().url
        assertThat(url.host).isEqualTo("assets.languagepod101.com")
        assertThat(url.queryParameter("kana")).isEqualTo("ねこ")
        assertThat(url.queryParameter("kanji")).isEqualTo("猫")
    }

    @Test
    fun `uzbek lingua libre titles retain both spellings of the turned comma`() = runBlocking<Unit> {
        var term = "bagʻishlamoq"
        var title = "File:LL-Q9264 (uzb)-Mirishkorlik-bag‘ishlamoq.wav"
        routes["/w/api.php"] = {
            val search = requests.last().url.queryParameter("srsearch")
            if (search != null) {
                // These queries use the common subset of Lucene and Kotlin regular expressions.
                val expression = search.substringAfter("intitle:/").substringBeforeLast('/')
                val found = if (Regex(expression).matches(title.removePrefix("File:")))
                    """{"title":"$title"}""" else ""
                text("""{"query":{"search":[$found]}}""", "application/json")
            } else {
                text("""{"query":{"pages":{"1":{"title":"$title","imageinfo":[{"url":"https://upload.example/uz.wav"}]}}}}""",
                    "application/json")
            }
        }
        val source = listOf(AudioSource(AudioSourceType.LINGUA_LIBRE))
        assertThat(finder.candidates(term, "", Language.UZBEK, source).single().name).isEqualTo("Mirishkorlik")
        term = "boʻlmoq"
        title = "File:LL-Q9264 (uzb)-Mirishkorlik-boʻlmoq.wav"
        assertThat(finder.candidates(term, "", Language.UZBEK, source).single().name).isEqualTo("Mirishkorlik")
        assertThat(requests.count { it.url.queryParameter("list") == "search" }).isEqualTo(2)
    }

    @Test
    fun `lingua libre recordings come from commons with speakers`() = runBlocking<Unit> {
        val title = "File:LL-Q5287 (jpn)-Speaker1-猫.wav"
        routes["/w/api.php"] = {
            val url = requests.last().url
            if (url.queryParameter("list") == "search") {
                text("""{"query": {"search": [{"title": "$title"}]}}""", "application/json")
            } else {
                text("""{"query": {"pages": {"1": {"title": "$title", "imageinfo": [{"url": "https://upload.example/cat.wav"}]}}}}""", "application/json")
            }
        }
        val candidates = finder.candidates("猫", "ねこ", Language.JAPANESE, listOf(AudioSource(AudioSourceType.LINGUA_LIBRE)))
        assertThat(candidates.single().url).isEqualTo("https://upload.example/cat.wav")
        assertThat(candidates.single().name).isEqualTo("Speaker1")
        assertThat(requests.first().url.queryParameter("srsearch")).contains("LL-Q5287 \\([a-z]{3}\\)")
    }

    @Test
    fun `croatian wiktionary recordings come before serbian ones in cyrillic, titles holding the term inside are dropped`() = runBlocking<Unit> {
        val croatian = "File:Hr-kuća.ogg"
        val serbian = "File:Sr-кућа.flac"
        val russian = "File:LL-Q7737 (rus)-Speaker-кућа.wav"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val search = request.url.queryParameter("srsearch")
                if (search != null) {
                    val titles = if ("[Hh]r" in search) listOf(croatian) else listOf(serbian, russian)
                    val found = titles.joinToString(",") { """{"title": "$it"}""" }
                    return text("""{"query": {"search": [$found]}}""", "application/json")
                }
                val pages = listOf(croatian, serbian, russian).mapIndexed { index, title ->
                    """"$index": {"title": "$title", "imageinfo": [{"url": "https://upload.example/$index"}]}"""
                }.joinToString(",")
                return text("""{"query": {"pages": {$pages}}}""", "application/json")
            }
        }
        val candidates = finder.candidates("kuća", "", Language.CROATIAN, listOf(AudioSource(AudioSourceType.WIKTIONARY)))
        assertThat(candidates.map { it.url }).containsExactly("https://upload.example/0", "https://upload.example/1").inOrder()
    }

    @Test
    fun `serbian lingua libre recordings are searched in latin letters`() = runBlocking<Unit> {
        val title = "File:LL-Q9299 (srp)-Speaker-voda.wav"
        routes["/w/api.php"] = {
            val url = requests.last().url
            if (url.queryParameter("list") == "search") {
                text("""{"query": {"search": [{"title": "$title"}]}}""", "application/json")
            } else {
                text("""{"query": {"pages": {"1": {"title": "$title", "imageinfo": [{"url": "https://upload.example/voda.wav"}]}}}}""", "application/json")
            }
        }
        val candidates = finder.candidates("вода", "", Language.SERBIAN, listOf(AudioSource(AudioSourceType.LINGUA_LIBRE)))
        assertThat(candidates.single().name).isEqualTo("Speaker")
        assertThat(requests.first().url.queryParameter("srsearch")).isEqualTo(AudioPages.linguaLibreSearch("voda", listOf("Q9299")))
    }

    @Test
    fun `recordings titled with a capital are found by the case rules of the language`() = runBlocking<Unit> {
        val wiktionary = "File:Tr-İyi.ogg"
        val linguaLibre = "File:LL-Q256 (tur)-Konuşmacı-İyi.wav"
        routes["/w/api.php"] = {
            val url = requests.last().url
            if (url.queryParameter("list") == "search") {
                val title = if ("LL-" in url.queryParameter("srsearch").orEmpty()) linguaLibre else wiktionary
                text("""{"query": {"search": [{"title": "$title"}]}}""", "application/json")
            } else {
                val title = url.queryParameter("titles")
                text("""{"query": {"pages": {"1": {"title": "$title", "imageinfo": [{"url": "https://upload.example/iyi"}]}}}}""", "application/json")
            }
        }
        val sources = listOf(AudioSource(AudioSourceType.WIKTIONARY))
        assertThat(finder.candidates("iyi", "", Language.TURKISH, sources).single().url).isEqualTo("https://upload.example/iyi")
        assertThat(requests.first().url.queryParameter("srsearch"))
            .isEqualTo(AudioPages.wiktionarySearch("iyi", "tr", locale = Locale.forLanguageTag("tr")))
        assertThat(requests.first().url.queryParameter("srsearch")).contains("-[iİ]yi[0-9]*")

        requests.clear()
        val found = finder.candidates("iyi", "", Language.TURKISH, listOf(AudioSource(AudioSourceType.LINGUA_LIBRE)))
        assertThat(found.single().name).isEqualTo("Konuşmacı")
        assertThat(requests.first().url.queryParameter("srsearch")).contains("""-[iİ]yi\.wav""")
    }

    @Test
    fun `chinese wiktionary recordings are searched by pinyin, text to speech reads the characters`() = runBlocking<Unit> {
        val title = "File:Zh-nǐhǎo.ogg"
        routes["/w/api.php"] = {
            val url = requests.last().url
            if (url.queryParameter("list") == "search") {
                text("""{"query": {"search": [{"title": "$title"}]}}""", "application/json")
            } else {
                text("""{"query": {"pages": {"1": {"title": "$title", "imageinfo": [{"url": "https://upload.example/nihao.ogg"}]}}}}""", "application/json")
            }
        }
        val candidates = finder.candidates("你好", "nǐ hǎo", Language.CHINESE, listOf(AudioSource(AudioSourceType.WIKTIONARY)))
        assertThat(candidates.single().url).isEqualTo("https://upload.example/nihao.ogg")
        assertThat(requests.first().url.queryParameter("srsearch")).isEqualTo(AudioPages.wiktionarySearch("nǐhǎo", "zh"))

        settings.update(Language.CHINESE) { it.copy(sources = listOf(AudioSource(AudioSourceType.TEXT_TO_SPEECH))) }
        assertThat(finder.pronunciation("你好", "nǐ hǎo", Language.CHINESE)).isEqualTo(Pronunciation.Speech("你好", Language.CHINESE))
    }

    /**
     * Commons answers searches holding a key of [titles] with its titles, and gives every title a file URL by its
     * index; the file holds that index.
     */
    private fun commons(titles: Map<String, List<String>>) {
        val all = titles.values.flatten().distinct()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val search = request.url.queryParameter("srsearch")
                if (search != null) {
                    val found = titles.entries.firstOrNull { it.key in search }?.value.orEmpty()
                    return text("""{"query": {"search": [${found.joinToString(",") { """{"title": "$it"}""" }}]}}""", "application/json")
                }
                if (request.url.queryParameter("titles") != null) {
                    val pages = all.mapIndexed { index, title ->
                        """"$index": {"title": "$title", "imageinfo": [{"url": "https://upload.example/$index"}]}"""
                    }.joinToString(",")
                    return text("""{"query": {"pages": {$pages}}}""", "application/json")
                }
                return audio(byteArrayOf(request.url.encodedPath.removePrefix("/").toByte()), "audio/ogg")
            }
        }
    }

    @Test
    fun `arabic recordings of the word come first from any source, then those of the vowelled reading, then the rest`() = runBlocking<Unit> {
        val wiktionary = listOf("File:Ar-كِتَابٌ.oga", "File:Ar-كتابة.ogg")
        val linguaLibre = listOf(
            "File:LL-Q13955 (ara)-Al-jahbaḏ-كِتَاب.wav",
            "File:LL-Q13955 (ara)-Zinou2go-كتاب.wav",
            "File:LL-Q55633582 (ajp)-Khalil.rantissi-كتاب.wav",
        )
        commons(mapOf("LL-" to linguaLibre, "[Aa]r" to wiktionary))
        val sources = listOf(
            AudioSource(AudioSourceType.WIKTIONARY),
            AudioSource(AudioSourceType.LINGUA_LIBRE),
            AudioSource(AudioSourceType.TEXT_TO_SPEECH),
        )
        val candidates = finder.candidates("كتاب", "كِتَاب", Language.ARABIC, sources)
        assertThat(candidates.map { it.name }).containsExactly("Zinou2go", "Al-jahbaḏ", "Ar-كِتَابٌ.oga", "").inOrder()
        assertThat(candidates.map { it.rank }).containsExactly(0, 1, 2, 0).inOrder()
        val linguaLibreSearch = requests.mapNotNull { it.url.queryParameter("srsearch") }.single { "LL-" in it }
        assertThat(linguaLibreSearch)
            .isEqualTo(AudioPages.linguaLibreSearch("كتاب", listOf("Q13955"), ArabicSupport.recordingMarks))

        settings.update(Language.ARABIC) { it.copy(sources = sources) }
        // Wiktionary is asked first, but Lingua Libre has the word itself.
        assertThat(finder.find("كتاب", "كِتَاب", Language.ARABIC)!!.url).isEqualTo("https://upload.example/1")
    }

    @Test
    fun `arabic readings are compared in NFC, as Commons stores titles`() = runBlocking<Unit> {
        commons(mapOf("[Aa]r" to listOf("File:Ar-$MUDARRIS_NFC.ogg")))
        val candidates = finder.candidates("مدرس", "$MUDARRIS_SHADDA_FIRST", Language.ARABIC, listOf(AudioSource(AudioSourceType.WIKTIONARY)))
        assertThat(candidates.single().rank).isEqualTo(1)
    }

    @Test
    fun `a clip of other marks is asked again when a source that might have the word failed`() = runBlocking<Unit> {
        commons(mapOf("[Aa]r" to listOf("File:Ar-كِتَابٌ.oga")))
        settings.update(Language.ARABIC) {
            it.copy(sources = listOf(AudioSource(AudioSourceType.WIKTIONARY), AudioSource(AudioSourceType.URL, "https://down.example/{term}")))
        }
        val dispatcher = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath.startsWith("/%D9")) MockResponse.Builder().code(503).build() else dispatcher.dispatch(request)
        }
        assertThat(finder.find("كتاب", "كِتَاب", Language.ARABIC)!!.url).isEqualTo("https://upload.example/0")
        val before = requests.size
        assertThat(finder.find("كتاب", "كِتَاب", Language.ARABIC)).isNotNull()
        assertThat(requests.size).isGreaterThan(before)
    }

    @Test
    fun `a commons error answer is a failure, asked again, not a missing recording`() = runBlocking<Unit> {
        settings.update(Language.ENGLISH) { it.copy(sources = listOf(AudioSource(AudioSourceType.WIKTIONARY))) }
        routes["/w/api.php"] = {
            text("""{"error": {"code": "cirrussearch-regex-too-busy-error", "info": "Too many regular expression searches currently running."}}""", "application/json")
        }
        assertThat(finder.find("water", "", Language.ENGLISH)).isNull()
        assertThat(finder.recentFailures()).isEmpty()
        assertThat(finder.find("water", "", Language.ENGLISH)).isNull()
        assertThat(finder.recentFailures().single().error)
            .isEqualTo(AudioError(AudioError.Kind.HTTP_STATUS, "cirrussearch-regex-too-busy-error"))
        assertThat(requests).hasSize(2)
    }

    @Test
    fun `testing a source reports its error and clears it on success`() = runBlocking<Unit> {
        val source = AudioSource(AudioSourceType.CUSTOM_JSON, "https://local.example/list?term={term}")
        routes["/list"] = { MockResponse.Builder().code(500).build() }
        assertThat(finder.test(source, "猫", "ねこ", Language.JAPANESE).isFailure).isTrue()
        assertThat(finder.recentFailures()).isEmpty()
        assertThat(finder.test(source, "猫", "ねこ", Language.JAPANESE).isFailure).isTrue()
        assertThat(finder.recentFailures().map { it.source }).containsExactly(source)

        routes["/list"] = { text("""{"audioSources": []}""", "application/json") }
        assertThat(finder.test(source, "猫", "ねこ", Language.JAPANESE).getOrThrow()).isEmpty()
        assertThat(finder.recentFailures()).isEmpty()
    }

    @Test
    fun `a source shared by languages fails for the language of the lookup`() = runBlocking<Unit> {
        val shared = AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}")
        listOf(Language.KOREAN, Language.VIETNAMESE, Language.ENGLISH).forEach { language ->
            settings.update(language) { it.copy(sources = listOf(shared)) }
        }
        routes["/word"] = { MockResponse.Builder().code(503).build() }
        assertThat(finder.find("nước", "", Language.VIETNAMESE)).isNull()
        assertThat(finder.find("cơm", "", Language.VIETNAMESE)).isNull()
        assertThat(finder.find("water", "", Language.ENGLISH)).isNull()
        assertThat(finder.find("fire", "", Language.ENGLISH)).isNull()
        assertThat(finder.recentFailures().map { it.language }).containsExactly(Language.VIETNAMESE, Language.ENGLISH)
        assertThat(finder.recentFailures().map { it.source }.distinct()).containsExactly(shared)

        // A success clears the failure of its own language only.
        routes["/word"] = { audio() }
        assertThat(finder.find("water", "", Language.ENGLISH)).isNotNull()
        assertThat(finder.recentFailures().map { it.language }).containsExactly(Language.VIETNAMESE)

        // A clip chosen from a list fails for the language of the lookup that listed it.
        val candidate = finder.candidates("nhà", "", Language.VIETNAMESE).single()
        assertThat(candidate.language).isEqualTo(Language.VIETNAMESE)
        finder.clearFailures()
        routes["/word"] = { MockResponse.Builder().code(500).build() }
        assertThat(finder.download(candidate, "nhà", "")).isNull()
        assertThat(finder.recentFailures()).isEmpty()
        assertThat(finder.download(candidate, "cây", "")).isNull()
        assertThat(finder.recentFailures().single().language).isEqualTo(Language.VIETNAMESE)
    }

    @Test
    fun `text to speech is played but never downloaded`() = runBlocking<Unit> {
        sources(AudioSource(AudioSourceType.TEXT_TO_SPEECH), AudioSource(AudioSourceType.URL, "https://audio.example/w?t={term}"))
        routes["/w"] = { audio() }
        assertThat(finder.pronunciation("猫", "ねこ", Language.JAPANESE)).isEqualTo(Pronunciation.Speech("ねこ", Language.JAPANESE))
        assertThat(finder.find("猫", "ねこ", Language.JAPANESE)).isNotNull()

        sources(AudioSource(AudioSourceType.URL, "https://audio.example/none?t={term}"), AudioSource(AudioSourceType.TEXT_TO_SPEECH))
        assertThat(finder.pronunciation("犬", "", Language.JAPANESE)).isEqualTo(Pronunciation.Speech("犬", Language.JAPANESE))
        val speech = finder.candidates("犬", "", Language.JAPANESE).single { it.isSpeech }
        assertThat(finder.download(speech, "犬", "")).isNull()
    }

    @Test
    fun `a source that does not answer in time is skipped`() {
        finder = AudioFinder(folder.newFolder("short"), client, settings, sourceTimeoutMs = 300)
        val slow = AudioSource(AudioSourceType.URL, "https://slow.example/slow?term={term}")
        sources(slow, AudioSource(AudioSourceType.URL, "https://fast.example/fast?term={term}"))
        routes["/slow"] = { audio(delayMs = 3_000) }
        routes["/fast"] = { audio() }
        val started = System.nanoTime()
        assertThat(find()?.url).startsWith("https://fast.example/fast")
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(2_000)
        assertThat(finder.recentFailures()).isEmpty()

        assertThat(find("犬", "いぬ")?.url).startsWith("https://fast.example/fast")
        val failure = finder.recentFailures().single()
        assertThat(failure.source).isEqualTo(slow)
        assertThat(failure.error.kind).isEqualTo(AudioError.Kind.TIMEOUT)
    }

    @Test
    fun `the highest source with a clip wins, also when a lower one answers first`() {
        sources(
            AudioSource(AudioSourceType.URL, "https://first.example/first?term={term}"),
            AudioSource(AudioSourceType.URL, "https://second.example/second?term={term}"),
        )
        routes["/first"] = { audio(delayMs = 300) }
        routes["/second"] = { audio() }
        assertThat(find()?.url).startsWith("https://first.example/first")
    }

    @Test
    fun `sources below the one with a clip are stopped`() {
        sources(
            AudioSource(AudioSourceType.URL, "https://first.example/first?term={term}"),
            AudioSource(AudioSourceType.URL, "https://second.example/hang?term={term}"),
        )
        // The first answers once the second's request is running.
        routes["/first"] = { audio(delayMs = 300) }
        routes["/hang"] = { audio(delayMs = 4_000) }
        val started = System.nanoTime()
        assertThat(find()?.url).startsWith("https://first.example/first")
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(2_000)
        assertThat(requests).hasSize(2)
        assertThat(finder.recentFailures()).isEmpty()
    }

    @Test
    fun `a downloaded clip plays again without a request for a minute`() = runBlocking<Unit> {
        finder = AudioFinder(folder.newFolder("clock"), client, settings, clock = { now })
        val source = AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}")
        routes["/word"] = { audio() }
        val candidate = finder.candidates("猫", "ねこ", Language.JAPANESE, listOf(source)).single()
        assertThat(finder.download(candidate, "猫", "ねこ")).isNotNull()
        now += AudioFinder.CACHE_MS - 1
        assertThat(finder.download(candidate, "猫", "ねこ")).isNotNull()
        assertThat(requests).hasSize(1)
        now += 1
        assertThat(finder.download(candidate, "猫", "ねこ")).isNotNull()
        assertThat(requests).hasSize(2)
    }

    @Test
    fun `a word's answer is asked again after a minute`() {
        finder = AudioFinder(folder.newFolder("clock"), client, settings, clock = { now })
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}"))
        assertThat(find()).isNull()
        now += AudioFinder.CACHE_MS - 1
        assertThat(find()).isNull()
        assertThat(requests).hasSize(1)
        now += 1
        routes["/word"] = { audio() }
        assertThat(find()).isNotNull()
        assertThat(requests).hasSize(2)
    }

    @Test
    fun `every request opens its own connection`() {
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}"))
        routes["/word"] = { audio() }
        find("猫", "ねこ")
        find("犬", "いぬ")
        find("鳥", "とり")
        assertThat(exchangeIndexes).containsExactly(0, 0, 0)
    }

    @Test
    fun `a url source answering with a source list says so`() = runBlocking<Unit> {
        val source = AudioSource(AudioSourceType.URL, "https://audio.example/?term={term}&reading={reading}")
        routes["/"] = {
            text("""{"type": "audioSourceList", "audioSources": [{"url": "https://audio.example/a.opus"}]}""", "application/json")
        }
        val error = finder.test(source, "猫", "ねこ", Language.JAPANESE).exceptionOrNull()!!
        assertThat(AudioError.of(error).kind).isEqualTo(AudioError.Kind.SOURCE_LIST)
        finder.clearFailures()
        sources(source)
        assertThat(find()).isNull()
        assertThat(finder.recentFailures().single().error.kind).isEqualTo(AudioError.Kind.SOURCE_LIST)
    }

    @Test
    fun `testing a url source downloads its clip, which then plays without another request`() = runBlocking<Unit> {
        val source = AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}")
        routes["/word"] = { audio() }
        val candidate = finder.test(source, "猫", "ねこ", Language.JAPANESE).getOrThrow().single()
        assertThat(finder.download(candidate, "猫", "ねこ")).isNotNull()
        assertThat(requests).hasSize(1)
        routes.remove("/word")
        assertThat(finder.test(source, "犬", "いぬ", Language.JAPANESE).getOrThrow()).isEmpty()
    }

    @Test
    fun `offline mode falls back immediately to text-to-speech without network requests`() = runBlocking<Unit> {
        var offline = true
        val offlineFinder = AudioFinder(folder.newFolder("offline"), client, settings, isOffline = { offline })
        routes["/a.mp3"] = { audio() }
        sources(AudioSource(AudioSourceType.URL, "https://remote.audio.org/a.mp3"))

        val pronunciation = offlineFinder.pronunciation("猫", "ねこ", Language.JAPANESE)
        assertThat(pronunciation).isEqualTo(Pronunciation.Speech("ねこ", Language.JAPANESE))
        assertThat(requests).isEmpty()
    }

    @Test
    fun `offline mode queries local loopback sources and plays their clips`() = runBlocking<Unit> {
        val offlineFinder = AudioFinder(folder.newFolder("offline_local"), client, settings, isOffline = { true })
        routes["/a.mp3"] = { audio() }
        sources(AudioSource(AudioSourceType.URL, server.url("/a.mp3").toString()))

        val pronunciation = offlineFinder.pronunciation("猫", "ねこ", Language.JAPANESE)
        assertThat(pronunciation).isInstanceOf(Pronunciation.Clip::class.java)
        assertThat(requests).isNotEmpty()
    }

    @Test
    fun `offline mode plays cached clip if present`() = runBlocking<Unit> {
        var offline = false
        val offlineFinder = AudioFinder(folder.newFolder("offline_cache"), client, settings, isOffline = { offline })
        routes["/a.mp3"] = { audio() }
        sources(AudioSource(AudioSourceType.URL, server.url("/a.mp3").toString()))

        val clip = offlineFinder.find("猫", "ねこ", Language.JAPANESE)
        assertThat(clip).isNotNull()
        assertThat(requests).isNotEmpty()
        requests.clear()

        offline = true
        val pronunciation = offlineFinder.pronunciation("猫", "ねこ", Language.JAPANESE)
        assertThat(pronunciation).isEqualTo(Pronunciation.Clip(clip!!))
        assertThat(requests).isEmpty()
    }

    @Test
    fun `offline mode finds clip from disk cache across restarts`() = runBlocking<Unit> {
        val cacheDir = folder.newFolder("restart_cache")
        routes["/a.mp3"] = { audio() }
        sources(AudioSource(AudioSourceType.URL, server.url("/a.mp3").toString()))

        val onlineFinder = AudioFinder(cacheDir, client, settings, isOffline = { false })
        val clip = onlineFinder.find("猫", "ねこ", Language.JAPANESE)
        assertThat(clip).isNotNull()
        assertThat(requests).isNotEmpty()
        requests.clear()

        val restartedOfflineFinder = AudioFinder(cacheDir, client, settings, isOffline = { true })
        val pronunciation = restartedOfflineFinder.pronunciation("猫", "ねこ", Language.JAPANESE)
        assertThat(pronunciation).isInstanceOf(Pronunciation.Clip::class.java)
        val retrieved = (pronunciation as Pronunciation.Clip).clip
        assertThat(retrieved.file.name).isEqualTo(clip!!.file.name)
        assertThat(requests).isEmpty()
    }

    @Test
    fun `offline mode returns cached clip for find and downloads cached candidate`() = runBlocking<Unit> {
        val cacheDir = folder.newFolder("note_offline_cache")
        routes["/a.mp3"] = { audio() }
        sources(AudioSource(AudioSourceType.URL, server.url("/a.mp3").toString()))

        val onlineFinder = AudioFinder(cacheDir, client, settings, isOffline = { false })
        val clip = onlineFinder.find("猫", "ねこ", Language.JAPANESE)
        assertThat(clip).isNotNull()
        requests.clear()

        val offlineFinder = AudioFinder(cacheDir, client, settings, isOffline = { true })
        val found = offlineFinder.find("猫", "ねこ", Language.JAPANESE)
        assertThat(found).isNotNull()
        assertThat(found!!.file.name).isEqualTo(clip!!.file.name)
        assertThat(requests).isEmpty()

        val candidates = offlineFinder.candidates("猫", "ねこ", Language.JAPANESE)
        assertThat(candidates).isNotEmpty()
        val downloaded = offlineFinder.download(candidates.first(), "猫", "ねこ")
        assertThat(downloaded).isNotNull()
        assertThat(downloaded!!.file.name).isEqualTo(clip.file.name)
        assertThat(requests).isEmpty()
    }

    @Test
    fun `offline mode find returns null without network requests when not cached`() = runBlocking<Unit> {
        val offlineFinder = AudioFinder(folder.newFolder("note_empty_offline"), client, settings, isOffline = { true })
        sources(AudioSource(AudioSourceType.URL, "https://remote.audio.org/a.mp3"))

        val found = offlineFinder.find("猫", "ねこ", Language.JAPANESE)
        assertThat(found).isNull()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `two transient failures within ten minutes activate the home warning, third extends it, and ten quiet minutes expire it`() {
        finder = AudioFinder(folder.newFolder("window"), client, settings, clock = { now })
        val source = AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}")
        sources(source)
        routes["/word"] = { MockResponse.Builder().code(503).build() }

        now = 1_000L
        assertThat(find("猫", "ねこ")).isNull()
        assertThat(finder.recentFailures()).isEmpty()

        now += AudioFinder.FAILURE_WINDOW_MS
        assertThat(find("犬", "いぬ")).isNull()
        assertThat(finder.recentFailures().single().source).isEqualTo(source)

        now += AudioFinder.FAILURE_EXPIRY_MS - 1_000L
        assertThat(finder.recentFailures()).hasSize(1)
        assertThat(find("鳥", "とり")).isNull()

        now += AudioFinder.FAILURE_EXPIRY_MS - 1L
        assertThat(finder.recentFailures()).hasSize(1)
        now += 1L
        assertThat(finder.recentFailures()).isEmpty()
    }

    @Test
    fun `transient failures more than ten minutes apart restart at one without warning`() {
        finder = AudioFinder(folder.newFolder("gap"), client, settings, clock = { now })
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}"))
        routes["/word"] = { MockResponse.Builder().code(503).build() }

        now = 1_000L
        assertThat(find("猫", "ねこ")).isNull()
        assertThat(finder.recentFailures()).isEmpty()

        now += AudioFinder.FAILURE_WINDOW_MS + 1L
        assertThat(find("犬", "いぬ")).isNull()
        assertThat(finder.recentFailures()).isEmpty()

        now += 1_000L
        assertThat(find("鳥", "とり")).isNull()
        assertThat(finder.recentFailures()).hasSize(1)
    }

    @Test
    fun `an intervening normal miss resets a single transient failure sequence`() {
        finder = AudioFinder(folder.newFolder("reset"), client, settings, clock = { now })
        sources(AudioSource(AudioSourceType.URL, "https://audio.example/word?term={term}"))

        routes["/word"] = { MockResponse.Builder().code(503).build() }
        assertThat(find("猫", "ねこ")).isNull()
        assertThat(finder.recentFailures()).isEmpty()

        routes.remove("/word")
        assertThat(find("犬", "いぬ")).isNull()

        routes["/word"] = { MockResponse.Builder().code(503).build() }
        assertThat(find("鳥", "とり")).isNull()
        assertThat(finder.recentFailures()).isEmpty()
    }

    @Test
    fun `client 4xx errors on a list warn immediately while http 429 takes two consecutive failures`() {
        finder = AudioFinder(folder.newFolder("config_4xx"), client, settings, clock = { now })
        val source = AudioSource(AudioSourceType.CUSTOM_JSON, "https://local.example/list?term={term}")
        sources(source)

        routes["/list"] = { MockResponse.Builder().code(404).build() }
        assertThat(find("猫", "ねこ")).isNull()
        assertThat(finder.recentFailures().single().error).isEqualTo(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 404"))
        now += AudioFinder.FAILURE_EXPIRY_MS
        assertThat(finder.recentFailures()).isEmpty()

        routes["/list"] = { MockResponse.Builder().code(429).build() }
        assertThat(find("犬", "いぬ")).isNull()
        assertThat(finder.recentFailures()).isEmpty()
        assertThat(find("鳥", "とり")).isNull()
        assertThat(finder.recentFailures().single().error).isEqualTo(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 429"))
    }

    @Test
    fun `custom json list success followed by clip download failure preserves prior failure count`() {
        finder = AudioFinder(folder.newFolder("json_clip"), client, settings, clock = { now })
        val source = AudioSource(AudioSourceType.CUSTOM_JSON, "https://local.example/list?term={term}")
        sources(source)
        routes["/list"] = { text("""{"audioSources":[{"url":"/clip.mp3"}]}""", "application/json") }
        routes["/clip.mp3"] = { MockResponse.Builder().code(503).build() }

        assertThat(find("猫", "ねこ")).isNull()
        assertThat(finder.recentFailures()).isEmpty()
        assertThat(find("犬", "いぬ")).isNull()
        assertThat(finder.recentFailures().single().error).isEqualTo(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 503"))
    }

    @Test
    fun `stopped loopback server warns after two refusals even in forced offline mode`() {
        val port = ServerSocket(0).use { it.localPort }
        val directClient = OkHttpClient()
        finder = AudioFinder(folder.newFolder("loopback"), directClient, settings, clock = { now }, isOffline = { true })
        val local = AudioSource(AudioSourceType.URL, "http://127.0.0.1:$port/word?term={term}")
        sources(local)

        assertThat(find("猫", "ねこ")).isNull()
        assertThat(finder.recentFailures()).isEmpty()
        assertThat(find("犬", "いぬ")).isNull()
        assertThat(finder.recentFailures().single().error.kind).isEqualTo(AudioError.Kind.REFUSED)
    }

    @Test
    fun `unknown host, offline mode exception, and rank zero cancellation leave failure counts untouched`() = runBlocking<Unit> {
        var forceOfflineException = false
        val routedClient = client.newBuilder()
            .addInterceptor { chain ->
                if (forceOfflineException) throw OfflineModeException()
                chain.proceed(chain.request())
            }
            .build()
        finder = AudioFinder(folder.newFolder("exclusions"), routedClient, settings, clock = { now })
        val first = AudioSource(AudioSourceType.URL, "https://first.example/first?term={term}")
        val second = AudioSource(AudioSourceType.URL, "https://second.example/second?term={term}")
        sources(first)

        routes["/first"] = { MockResponse.Builder().code(503).build() }
        assertThat(finder.find("猫", "ねこ", Language.JAPANESE)).isNull()
        assertThat(finder.recentFailures()).isEmpty()

        offline = true
        assertThat(finder.find("犬", "いぬ", Language.JAPANESE)).isNull()
        offline = false
        forceOfflineException = true
        assertThat(finder.find("鳥", "とり", Language.JAPANESE)).isNull()
        forceOfflineException = false
        assertThat(finder.recentFailures()).isEmpty()

        sources(second, first)
        routes["/second"] = { audio() }
        routes["/first"] = { audio(delayMs = 500) }
        assertThat(finder.find("魚", "さかな", Language.JAPANESE)?.url).startsWith("https://second.example/second")
        assertThat(finder.recentFailures()).isEmpty()

        sources(first)
        routes["/first"] = { MockResponse.Builder().code(503).build() }
        assertThat(finder.find("木", "き", Language.JAPANESE)).isNull()
        assertThat(finder.recentFailures().single().source).isEqualTo(first)
    }

    @Test
    fun `turning offline during a clip download leaves the source failure count unchanged`() = runBlocking<Unit> {
        val appSettings = AppSettingsRepository(MemoryDataStore())
        val responseStarted = CompletableDeferred<Unit>()
        val localClient = NetworkModule.provideOkHttpClient(appSettings).newBuilder()
            .addNetworkInterceptor { chain ->
                chain.proceed(chain.request()).also { if (it.isSuccessful) responseStarted.complete(Unit) }
            }
            .build()
        finder = AudioFinder(folder.newFolder("offline_interrupted_clip"), localClient, settings, sourceTimeoutMs = 10_000)
        val source = AudioSource(AudioSourceType.URL, server.url("/clip").toString())
        sources(source)
        val candidate = finder.findCandidates("two", "", Language.JAPANESE).candidates.single()

        routes["/clip"] = { MockResponse.Builder().code(503).build() }
        assertThat(finder.find("one", "", Language.JAPANESE)).isNull()
        assertThat(finder.recentFailures()).isEmpty()

        routes["/clip"] = {
            MockResponse.Builder().addHeader("Content-Type", "audio/mpeg").body("audio")
                .bodyDelay(5, TimeUnit.SECONDS).build()
        }
        val pending = async { finder.downloadClip(candidate, "two", "") }
        withTimeout(3_000) { responseStarted.await() }
        appSettings.setOfflineMode(true)
        val interrupted = withTimeout(3_000) { pending.await() }

        assertThat(interrupted.clip).isNull()
        assertThat(interrupted.failure?.error?.kind).isEqualTo(AudioError.Kind.OFFLINE_MODE)
        assertThat(finder.recentFailures()).isEmpty()

        appSettings.setOfflineMode(false)
        routes["/clip"] = { MockResponse.Builder().code(503).build() }
        assertThat(finder.find("three", "", Language.JAPANESE)).isNull()
        assertThat(finder.recentFailures().single().error).isEqualTo(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 503"))
    }

    @Test
    fun `detailed lookup outcomes report first failed source only when all sources errored`() = runBlocking<Unit> {
        val first = AudioSource(AudioSourceType.URL, "https://first.example/first?term={term}")
        val second = AudioSource(AudioSourceType.CUSTOM_JSON, "https://second.example/list?term={term}")
        sources(first, second)

        routes["/first"] = { MockResponse.Builder().code(503).build() }
        routes["/list"] = { text("<html>not json</html>") }
        val bothFailed = finder.resolvePronunciation("猫", "ねこ", Language.JAPANESE)
        assertThat(bothFailed.pronunciation).isNull()
        assertThat(bothFailed.failure).isEqualTo(AudioLookupFailure(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 503"), first.url))

        routes["/list"] = { text("""{"audioSources": []}""", "application/json") }
        val mixedMiss = finder.resolvePronunciation("犬", "いぬ", Language.JAPANESE)
        assertThat(mixedMiss.pronunciation).isNull()
        assertThat(mixedMiss.failure).isNull()

        routes["/list"] = { MockResponse.Builder().code(502).build() }
        offline = true
        val noNetwork = finder.resolvePronunciation("鳥", "とり", Language.JAPANESE)
        assertThat(noNetwork.pronunciation).isNull()
        assertThat(noNetwork.failure?.error?.kind).isEqualTo(AudioError.Kind.NOT_FOUND)
        offline = false

        val urlCandidate = finder.findCandidates("魚", "さかな", Language.JAPANESE, listOf(first)).candidates.single()
        routes["/first"] = { MockResponse.Builder().code(503).build() }
        assertThat(finder.downloadClip(urlCandidate, "魚", "さかな").failure)
            .isEqualTo(AudioLookupFailure(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 503"), first.url))
        routes.remove("/first")
        assertThat(finder.downloadClip(urlCandidate, "木", "き")).isEqualTo(ClipDownload(null, null))

        val offlineFinder = AudioFinder(folder.newFolder("offline_menu"), client, settings, isOffline = { true })
        val blockedMenu = offlineFinder.findCandidates("山", "やま", Language.JAPANESE, listOf(second))
        assertThat(blockedMenu.candidates).isEmpty()
        assertThat(blockedMenu.failure?.error?.kind).isEqualTo(AudioError.Kind.OFFLINE_MODE)
    }

    @Test
    fun `http 429 on clip download is treated as transient failure, not cached, and warns after two failures`() = runBlocking<Unit> {
        finder = AudioFinder(folder.newFolder("rate_limit_clip"), client, settings, clock = { now })
        val jsonSource = AudioSource(AudioSourceType.CUSTOM_JSON, "https://clip.example/list?term={term}")
        sources(jsonSource)
        routes["/list"] = { text("""{"audioSources":[{"url":"/clip429.mp3"}]}""", "application/json") }
        routes["/clip429.mp3"] = { MockResponse.Builder().code(429).build() }

        val firstOutcome = finder.resolvePronunciation("猫", "ねこ", Language.JAPANESE)
        assertThat(firstOutcome.pronunciation).isNull()
        assertThat(firstOutcome.failure).isEqualTo(
            AudioLookupFailure(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 429"), jsonSource.url),
        )
        assertThat(finder.recentFailures()).isEmpty()

        // 429 must not be cached in clipCache: switching to 200 immediately returns audio for the same word.
        routes["/clip429.mp3"] = { audio(byteArrayOf(7, 8, 9)) }
        val recovered = finder.find("猫", "ねこ", Language.JAPANESE)
        assertThat(recovered?.file?.readBytes()).isEqualTo(byteArrayOf(7, 8, 9))
        assertThat(finder.recentFailures()).isEmpty()

        // Two consecutive 429 clip failures on distinct words activate the Home warning, and downloadClip reports 429.
        routes["/clip429.mp3"] = { MockResponse.Builder().code(429).build() }
        val candidates = finder.findCandidates("犬", "いぬ", Language.JAPANESE, listOf(jsonSource)).candidates
        assertThat(finder.downloadClip(candidates.single(), "犬", "いぬ").failure)
            .isEqualTo(AudioLookupFailure(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 429"), jsonSource.url))
        assertThat(finder.recentFailures()).isEmpty()

        assertThat(finder.find("鳥", "とり", Language.JAPANESE)).isNull()
        assertThat(finder.recentFailures().single().error).isEqualTo(AudioError(AudioError.Kind.HTTP_STATUS, "HTTP 429"))
    }

    @Test
    fun `loopback custom json source works in forced offline mode and warns after two refusals when stopped`() = runBlocking<Unit> {
        val directClient = OkHttpClient()
        val offlineFinder = AudioFinder(folder.newFolder("offline_loopback_json"), directClient, settings, clock = { now }, isOffline = { true })
        val port = server.port
        val loopbackJson = AudioSource(AudioSourceType.CUSTOM_JSON, "http://127.0.0.1:$port/local_list?term={term}")
        sources(loopbackJson)
        routes["/local_list"] = {
            text("""{"audioSources":[{"url":"https://remote.example/far.mp3"},{"url":"/local.mp3"}]}""", "application/json")
        }
        routes["/local.mp3"] = { audio(byteArrayOf(5, 4, 3)) }

        val candidatesResult = offlineFinder.findCandidates("猫", "ねこ", Language.JAPANESE, listOf(loopbackJson))
        assertThat(candidatesResult.failure).isNull()
        assertThat(candidatesResult.candidates.map { it.url }).containsExactly(
            "https://remote.example/far.mp3",
            "http://127.0.0.1:$port/local.mp3",
        ).inOrder()
        // Non-loopback clip URL from local JSON stays blocked offline; loopback clip downloads cleanly.
        assertThat(offlineFinder.downloadClip(candidatesResult.candidates[0], "猫", "ねこ").clip).isNull()
        assertThat(offlineFinder.find("猫", "ねこ", Language.JAPANESE)?.file?.readBytes()).isEqualTo(byteArrayOf(5, 4, 3))
        val resolved = offlineFinder.resolvePronunciation("犬", "いぬ", Language.JAPANESE)
        assertThat((resolved.pronunciation as Pronunciation.Clip).clip.url).isEqualTo("http://127.0.0.1:$port/local.mp3")

        val closedPort = ServerSocket(0).use { it.localPort }
        val stoppedJson = AudioSource(AudioSourceType.CUSTOM_JSON, "http://127.0.0.1:$closedPort/local_list?term={term}")
        sources(stoppedJson)
        assertThat(offlineFinder.find("鳥", "とり", Language.JAPANESE)).isNull()
        assertThat(offlineFinder.recentFailures()).isEmpty()
        assertThat(offlineFinder.find("魚", "さかな", Language.JAPANESE)).isNull()
        assertThat(offlineFinder.recentFailures().single().error.kind).isEqualTo(AudioError.Kind.REFUSED)
    }

    @Test
    fun `offline downloadClip does not clear an active failure warning`() = runBlocking<Unit> {
        var offline = false
        val finder = AudioFinder(folder.newFolder("offline_keep_failure"), client, settings, clock = { now }, isOffline = { offline })
        val remote = AudioSource(AudioSourceType.CUSTOM_JSON, server.url("/list?term={term}").toString())
        sources(remote)
        routes["/list"] = { MockResponse.Builder().code(503).build() }

        assertThat(finder.find("猫", "ねこ", Language.JAPANESE)).isNull()
        assertThat(finder.find("犬", "いぬ", Language.JAPANESE)).isNull()
        assertThat(finder.recentFailures().single().error.kind).isEqualTo(AudioError.Kind.HTTP_STATUS)

        offline = true
        val remoteCandidate = AudioCandidate("0:0", 0, remote, "https://remote.example/clip.mp3", "", Language.JAPANESE)
        val result = finder.downloadClip(remoteCandidate, "猫", "ねこ")
        assertThat(result.clip).isNull()
        assertThat(result.failure?.error?.kind).isEqualTo(AudioError.Kind.OFFLINE_MODE)
        assertThat(finder.recentFailures().single().error.kind).isEqualTo(AudioError.Kind.HTTP_STATUS)
    }

    @Test
    fun `oversized fetch response fails with IOException instead of reading unbounded body`() = runBlocking<Unit> {
        val source = AudioSource(AudioSourceType.CUSTOM_JSON, "https://audio.example/list?term={term}")
        val oversized = "x".repeat(2 * 1024 * 1024)
        routes["/list"] = { text(oversized, "application/json") }
        val error = finder.test(source, "猫", "ねこ", Language.JAPANESE).exceptionOrNull()
        assertThat(error).isInstanceOf(java.io.IOException::class.java)
    }

    @Test
    fun `disk cache pruning deletes expired clips while preserving fresh clips and local subdirectory`() {
        val cacheDir = folder.newFolder("disk_prune")
        val nowMs = 1_000_000_000_000L
        val pruningFinder = AudioFinder(cacheDir, client, settings, clock = { nowMs })
        val expiredClip = java.io.File(cacheDir, "old_clip.mp3").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            setLastModified(nowMs - AudioFinder.DISK_CACHE_TTL_MS - 10_000L)
        }
        val freshClip = java.io.File(cacheDir, "fresh_clip.mp3").apply {
            writeBytes(byteArrayOf(4, 5, 6))
            setLastModified(nowMs - 1_000L)
        }
        val localDir = java.io.File(cacheDir, "local").apply { mkdirs() }
        val localFile = java.io.File(localDir, "gen-1.opus").apply {
            writeBytes(byteArrayOf(7, 8, 9))
            setLastModified(nowMs - AudioFinder.DISK_CACHE_TTL_MS - 60_000L)
        }

        pruningFinder.pruneDiskCacheIfDue()

        assertThat(expiredClip.exists()).isFalse()
        assertThat(freshClip.exists()).isTrue()
        assertThat(localFile.exists()).isTrue()
    }
}
