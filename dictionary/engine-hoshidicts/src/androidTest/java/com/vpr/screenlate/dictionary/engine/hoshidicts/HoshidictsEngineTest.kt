package com.vpr.screenlate.dictionary.engine.hoshidicts

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.dictionary.api.DictionaryImportException
import com.vpr.screenlate.dictionary.api.DictionarySet
import com.vpr.screenlate.dictionary.api.LookupOptions
import com.vpr.screenlate.dictionary.api.model.Glossary
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class HoshidictsEngineTest {
    private lateinit var root: File
    private val engine = HoshidictsEngine(InstrumentationRegistry.getInstrumentation().targetContext)

    @Before
    fun setUp() {
        root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "engine-test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun importsAndLooksUpDeinflectedTerms() = runTest {
        val terms = engine.import(termDictionary(), File(root, "out"))
        val frequencies = engine.import(frequencyDictionary(), File(root, "out"))
        assertThat(terms.metadata.title).isEqualTo("Test Terms")
        assertThat(terms.metadata.termCount).isEqualTo(3)
        assertThat(terms.metadata.mediaCount).isEqualTo(1)
        assertThat(frequencies.metadata.frequencyCount).isEqualTo(2)
        assertThat(frequencies.metadata.frequencyMode).isEqualTo("rank-based")

        engine.load(DictionarySet(terms = listOf(terms.directory), frequencies = listOf(frequencies.directory)))

        val results = engine.lookup("食べさせられなかった。", LookupOptions(frequencyDictionary = "Test Frequency"))
        val first = results.first()
        assertThat(first.term.expression).isEqualTo("食べる")
        assertThat(first.matched).isEqualTo("食べさせられなかった")
        assertThat(first.trace).isNotEmpty()
        assertThat(Json.parseToJsonElement(first.term.glossaries.single().content).jsonArray.first().jsonPrimitive.content)
            .isEqualTo("to eat")
        assertThat(first.term.frequencies.single().values.single().value).isEqualTo(100)

        // Characters outside the BMP must survive the JNI boundary.
        val scolded = engine.lookup("𠮟られた")
        assertThat(scolded.first().term.expression).isEqualTo("𠮟る")
        assertThat(scolded.first().matched).isEqualTo("𠮟られた")

        assertThat(engine.styles().single().css).contains(".gloss")
        assertThat(engine.media("Test Terms", "img/dot.png")).isEqualTo(PNG_BYTES)
        assertThat(engine.media("Test Terms", "img/missing.png")).isNull()
    }

    @Test
    fun keepsTheNegativeEndingOfAnUndesiredAction() = runTest {
        val archive = zip(
            "negative-desire.zip",
            "index.json" to """{"title":"Negative desire","revision":"1","format":3,"sourceLanguage":"ja"}""".toByteArray(),
            "term_bank_1.json" to """[["壊す","こわす","","v5",0,["to break"],1,""]]""".toByteArray(),
        )
        val imported = engine.import(archive, File(root, "out"))
        engine.load(DictionarySet(terms = listOf(imported.directory)))

        val found = engine.lookup("壊したくないけど").first()

        assertThat(found.term.expression).isEqualTo("壊す")
        assertThat(found.matched).isEqualTo("壊したくない")
    }

    @Test
    fun collectsAlternativeJapaneseRuleChainsPerEntryAndLocalizesThem() = runTest {
        val archive = zip(
            "chains.zip",
            "index.json" to """{"title":"Japanese Chains","revision":"1","format":3,"sourceLanguage":"ja"}""".toByteArray(),
            "term_bank_1.json" to """
                [
                  ["来る","くる","","vk",0,["to come"],1,""],
                  ["見る","みる","","v1",0,["to see"],2,""],
                  ["切る","きる","","v5",0,["to cut"],3,""],
                  ["着る","きる","","v1",0,["to wear"],4,""],
                  ["食べる","たべる","","v1",0,["to eat"],5,""],
                  ["くる","","non-lemma","",0,[["来る",["transliteration"]]],6,""],
                  ["来る","","non-lemma","",0,[["来る",["form-a"]],["来る",["form-b"]]],7,""]
                ]
            """.trimIndent().toByteArray(),
        )
        val imported = engine.import(archive, File(root, "out"))
        engine.load(DictionarySet(terms = listOf(imported.directory)))

        // 来られる matches 来る (vk) as both passive and potential or passive.
        val kuru = engine.lookup("来られる").single { it.term.expression == "来る" }
        val kuruChains = listOf(kuru.trace) + kuru.otherTraces
        assertThat(kuruChains.map { chain -> chain.map { it.name } })
            .containsExactly(listOf("passive"), listOf("potential or passive"))
        assertThat(kuruChains.flatten().map { it.label }.filter { it.isNotEmpty() }).hasSize(2)

        // Multi-step chain: 食べてこられる -> 食べる through both passive and potential or passive.
        val tabete = engine.lookup("食べてこられる").single { it.term.expression == "食べる" }
        val tabeteChains = listOf(tabete.trace) + tabete.otherTraces
        assertThat(tabeteChains.map { chain -> chain.map { it.name } })
            .containsExactly(
                listOf("passive", "-くる", "-て"),
                listOf("potential or passive", "-くる", "-て"),
            )

        // Each entry keeps only chains valid for its own part of speech: 着られる matches 着る (v1) via
        // potential or passive, while 切る (v5, same reading きる) is only reachable by passive.
        val kirareru = engine.lookup("着られる")
        assertThat(kirareru.single { it.term.expression == "着る" }.trace.map { it.name })
            .containsExactly("potential or passive")
        assertThat(kirareru.single { it.term.expression == "着る" }.otherTraces).isEmpty()
        val mirareru = engine.lookup("見られる").single { it.term.expression == "見る" }
        assertThat(mirareru.trace.map { it.name }).containsExactly("potential or passive")
        assertThat(mirareru.otherTraces).isEmpty()

        // Direct match keeps no rule chains at all (even when form-of entries point to it).
        val direct = engine.lookup("来る").single()
        assertThat(direct.trace).isEmpty()
        assertThat(direct.otherTraces).isEmpty()
    }

    @Test
    fun followsFormOfEntriesToTheirLemmas() = runTest {
        val forms = engine.import(formOfDictionary(), File(root, "out"))
        engine.load(DictionarySet(terms = listOf(forms.directory)))

        // Rows holding only forms give way to the words they name; a word also found by its reading keeps no chain.
        val reading = engine.lookup("じどう")
        assertThat(reading.map { it.term.expression }).containsExactly("自動", "児童")
        assertThat(reading.flatMap { it.trace }).isEmpty()
        assertThat(reading.map { it.term.glossaries.single().texts() }).containsExactly(listOf("automatic"), listOf("child"))
        // The form rows do not take the places of the words.
        assertThat(engine.lookup("じどう", LookupOptions(maxResults = 1)).single().term.expression).isAnyOf("自動", "児童")

        // A word reached only through a form: the form's text matched, the item's tag as the chain.
        val old = engine.lookup("社會").single()
        assertThat(old.term.expression).isEqualTo("社会")
        assertThat(old.matched).isEqualTo("社會")
        assertThat(old.deinflected).isEqualTo("社会")
        assertThat(old.trace.map { it.name }).containsExactly("kyūjitai")
        assertThat(old.term.glossaries.single().texts()).containsExactly("society")

        // A lemma without definitions of its own leaves nothing.
        assertThat(engine.lookup("睦")).isEmpty()

        // The deinflection's chain stays when the form leads to the same word with the same match.
        val negative = engine.lookup("混ぜない").first()
        assertThat(negative.term.expression).isEqualTo("混ぜる")
        assertThat(negative.trace).isNotEmpty()
        assertThat((listOf(negative.trace) + negative.otherTraces).flatten().map { it.name })
            .doesNotContain("imperfective negative")

        // A word reached only through form-of entries keeps a single chain (otherTraces stays empty).
        val formOnly = engine.lookup("社會").single()
        assertThat(formOnly.otherTraces).isEmpty()

        // A row with definitions keeps them without the form item, and the lemma joins the results.
        val mixed = engine.lookup("書")
        assertThat(mixed.single { it.term.expression == "書" }.term.glossaries.single().texts()).containsExactly("writing")
        val lemma = mixed.single { it.term.expression == "書く" }
        assertThat(lemma.matched).isEqualTo("書")
        assertThat(lemma.trace.map { it.name }).containsExactly("stem")

        // A form-of candidate filters out lemmas whose reading mismatches the source reading.
        val deviated = engine.lookup("それた")
        assertThat(deviated.map { it.term.reading }).contains("それる")
        assertThat(deviated.map { it.term.reading }).doesNotContain("はぐれる")
    }

    @Test
    fun dropsWiktionaryFaultsAtImport() = runTest {
        val bulgarian = engine.import(bulgarianFaultsDictionary(), File(root, "out"))
        val macedonian = engine.import(macedonianFaultsDictionary(), File(root, "out"))
        val marathi = engine.import(marathiFaultsDictionary(), File(root, "out"))
        engine.load(DictionarySet(terms = listOf(bulgarian.directory, macedonian.directory, marathi.directory)))
        val bg = LookupOptions(language = Language.BULGARIAN)
        suspend fun found(text: String, options: LookupOptions = bg) = engine.lookup(text, options).map { it.term.expression }
        suspend fun steps(text: String, lemma: String) = engine.lookup(text, bg).filter { it.term.expression == lemma }
            .flatMap { result -> (result.otherTraces + listOf(result.trace)).flatten() }.map { it.name }

        // A lone ending standing for a form (a table without its stem) leads nowhere; the word of its own stays, and so
        // does a short form of another word (е of съм).
        assertThat(found("и")).containsExactly("и")
        assertThat(found("ите")).doesNotContain("революционер")
        assertThat(found("революционери")).contains("революционер")
        assertThat(found("е")).contains("съм")
        // A form of an unfilled template is no word.
        assertThat(found("ът")).doesNotContain("позор")
        // A row repeated word for word is shown once.
        assertThat(engine.lookup("вода", bg).single().term.glossaries).hasSize(1)
        // Bulgarian positive forms lose Wiktionary's "comparative"; the forms with по- keep it.
        assertThat(steps("моята", "мой")).contains("singular definite feminine objective")
        assertThat(steps("моята", "мой").joinToString()).doesNotContain("comparative")
        assertThat(steps("по-добре", "добре")).contains("comparative")
        // A gender left after the lemma a form names is dropped.
        assertThat(found("куќи", LookupOptions(language = Language.MACEDONIAN))).contains("куќа")
        // The labels of Marathi verb tables are no forms; the verbs' own forms stay.
        val mr = LookupOptions(language = Language.MARATHI)
        assertThat(found("होकारार्थी", mr)).isEmpty()
        assertThat(found("Affirmative", mr)).isEmpty()
        assertThat(found("करतो", mr)).contains("करणे")
    }

    @Test(expected = DictionaryImportException::class)
    fun rejectsArchiveWithoutIndex() = runTest {
        val archive = zip("broken.zip", "term_bank_1.json" to "[]".toByteArray())
        engine.import(archive, File(root, "out"))
    }

    @Test
    fun decodesIndexTextsButKeepsTheTitleRaw() = runTest {
        val index = """{"title":"Esc\u0061ped","revision":"2026\/09\/30","description":"one\ntwo","format":3}"""
        val archive = zip("escaped.zip", "index.json" to index.toByteArray(), "term_bank_1.json" to TERM_BANK)

        val metadata = engine.import(archive, File(root, "out")).metadata

        assertThat(metadata.title).isEqualTo("Esc\\u0061ped")
        assertThat(metadata.revision).isEqualTo("2026/09/30")
        assertThat(metadata.description).isEqualTo("one\ntwo")
    }

    @Test
    fun refusesATitleThatLeavesTheOutputDirectory() = runTest {
        // The importer would write into out/../kept and delete it when the empty dictionary fails.
        val kept = File(root, "kept").apply { mkdirs() }
        File(kept, "file").writeText("data")
        val archive = zip("escape.zip", "index.json" to """{"title":"../kept","revision":"1","format":3}""".toByteArray())

        val error = runCatching { engine.import(archive, File(root, "out")) }.exceptionOrNull()

        assertThat(error).isInstanceOf(DictionaryImportException::class.java)
        assertThat(File(kept, "file").readText()).isEqualTo("data")
    }

    private fun termDictionary(): File = zip(
        "terms.zip",
        "index.json" to """{"title":"Test Terms","revision":"1","format":3,"sourceLanguage":"ja"}""".toByteArray(),
        "styles.css" to ".gloss { color: red; }".toByteArray(),
        "term_bank_1.json" to """
            [
              ["食べる","たべる","","v1",0,["to eat"],1,""],
              ["𠮟る","しかる","","v5",0,["to scold"],2,""],
              ["点","てん","","",0,[{"type":"image","path":"img/dot.png"}],3,""]
            ]
        """.trimIndent().toByteArray(),
        "img/dot.png" to PNG_BYTES,
    )

    // Rows in the shape of Wiktionary's "non-lemma" rows.
    private fun formOfDictionary(): File = zip(
        "forms.zip",
        "index.json" to """{"title":"Test Forms","revision":"1","format":3,"sourceLanguage":"ja"}""".toByteArray(),
        "term_bank_1.json" to """
            [
              ["自動","じどう","","n",0,["automatic"],1,""],
              ["児童","じどう","","n",0,["child"],2,""],
              ["じどう","","non-lemma","",0,[["自動",["transliteration"]]],3,""],
              ["じどう","","non-lemma","",0,[["児童",["transliteration"]]],4,""],
              ["社会","しゃかい","","n",0,["society"],5,""],
              ["社會","","non-lemma","",0,[["社会",["kyūjitai"]]],6,""],
              ["睦","","non-lemma","",0,[["睦月",["transliteration"]]],7,""],
              ["混ぜる","まぜる","","v1",0,["to mix"],8,""],
              ["混ぜない","","non-lemma","v",0,[["混ぜる",["imperfective negative"]]],9,""],
              ["書","","","n",0,["writing",["書く",["stem"]]],10,""],
              ["書く","かく","","v5",0,["to write"],11,""],
              ["逸れる","それる","","v1",0,["to stray"],12,""],
              ["逸れる","はぐれる","","v1",0,["to lose one's way"],13,""],
              ["それた","","non-lemma","v",0,[["逸れる",["past"]]],14,""]
            ]
        """.trimIndent().toByteArray(),
    )

    // Rows in the shape of Wiktionary's Bulgarian exports, with their faults.
    private fun bulgarianFaultsDictionary(): File = zip(
        "bg.zip",
        "index.json" to """{"title":"Test Bulgarian","revision":"1","format":3,"sourceLanguage":"bg"}""".toByteArray(),
        "term_bank_1.json" to """
            [
              ["и","","conj","",0,["and"],1,""],
              ["революционер","","n","",0,["revolutionary"],2,""],
              ["и","","non-lemma","",0,[["революционер",["plural indefinite"]]],3,""],
              ["ите","","non-lemma","",0,[["революционер",["plural definite"]]],4,""],
              ["революционери","","non-lemma","",0,[["революционер",["plural indefinite"]]],5,""],
              ["позор","","n","",0,["disgrace"],6,""],
              ["{{{1}}}ът","","non-lemma","",0,[["позор",["singular definite"]]],7,""],
              ["съм","","v","",0,["to be"],8,""],
              ["е","","non-lemma","",0,[["съм",["third-person singular present indicative"]]],9,""],
              ["вода","","n","",0,["water"],10,""],
              ["вода","","n","",0,["water"],10,""],
              ["мой","","pron","",0,["my"],11,""],
              ["мо́ята","","non-lemma","",0,[["мой",["singular definite feminine comparative objective"]]],12,""],
              ["добре","","adv","",0,["well"],13,""],
              ["по́-добре","","non-lemma","",0,[["добре",["comparative"]]],14,""]
            ]
        """.trimIndent().toByteArray(),
    )

    private fun macedonianFaultsDictionary(): File = zip(
        "mk.zip",
        "index.json" to """{"title":"Test Macedonian","revision":"1","format":3,"sourceLanguage":"mk"}""".toByteArray(),
        "term_bank_1.json" to """
            [
              ["куќа","","n","",0,["house"],1,""],
              ["куќи","","non-lemma","",0,[["куќа f",["plural indefinite"]]],2,""]
            ]
        """.trimIndent().toByteArray(),
    )

    private fun marathiFaultsDictionary(): File = zip(
        "mr.zip",
        "index.json" to """{"title":"Test Marathi","revision":"1","format":3,"sourceLanguage":"mr"}""".toByteArray(),
        "term_bank_1.json" to """
            [
              ["करणे","","v vt","",0,["to do"],1,""],
              ["करतो","","non-lemma","",0,[["करणे",["masculine present"]]],2,""],
              ["होकारार्थी","","non-lemma","",0,[["करणे",["past"]],["करणे",["present"]]],3,""],
              ["Affirmative","","non-lemma","",0,[["करणे",["subjunctive"]]],4,""]
            ]
        """.trimIndent().toByteArray(),
    )

    private fun frequencyDictionary(): File = zip(
        "freq.zip",
        "index.json" to """{"title":"Test Frequency","revision":"1","format":3,"frequencyMode":"rank-based"}"""
            .toByteArray(),
        "term_meta_bank_1.json" to """[["食べる","freq",100],["点","freq",200]]""".toByteArray(),
    )

    private fun Glossary.texts(): List<String> = Json.parseToJsonElement(content).jsonArray.map { it.jsonPrimitive.content }

    private fun zip(name: String, vararg entries: Pair<String, ByteArray>): File {
        val file = File(root, name)
        ZipOutputStream(file.outputStream()).use { out ->
            for ((path, bytes) in entries) {
                out.putNextEntry(ZipEntry(path))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return file
    }

    private companion object {
        val TERM_BANK = """[["食べる","たべる","","v1",0,["to eat"],1,""]]""".toByteArray()
        val PNG_BYTES = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    }
}
