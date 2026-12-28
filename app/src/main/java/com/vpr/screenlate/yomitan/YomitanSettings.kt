package com.vpr.screenlate.yomitan

import com.vpr.screenlate.core.anki.audio.AudioSource
import com.vpr.screenlate.core.anki.audio.AudioSourceType
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.dictionary.api.settings.TextReplacement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** The parts of a Yomitan settings export ("Export Settings") that Screenlate can use. */
data class YomitanSettings(val profiles: List<Profile>, val currentProfile: Int) {

    data class Profile(
        val name: String,
        /** In Yomitan's priority order. */
        val dictionaries: List<Dictionary>,
        val sortFrequencyDictionary: String?,
        val anki: Anki?,
        val audio: Audio?,
        val scanLength: Int?,
        val maxResults: Int?,
        /** Text replacement rules from `translation.textReplacements.groups`. */
        val textReplacements: List<TextReplacement> = emptyList(),
        val fontSize: Int?,
        val fontFamily: String?,
        val customPopupCss: String?,
        /** Yomitan's language code of the profile (`general.language`); null in exports of older versions. */
        val language: String? = null,
    ) {
        val replacementRules: Int get() = textReplacements.size
    }

    data class Dictionary(val name: String, val enabled: Boolean)

    /** A note type with its field templates. */
    data class CardFormat(
        val deck: String?,
        val model: String?,
        val fields: Map<String, String>,
        val overwriteModes: Map<String, OverwriteMode>,
        val name: String? = null,
    )

    /**
     * @property main the first term card format; Screenlate uses one note type at a time.
     * @property others further term card formats, kept as saved templates of their note types.
     */
    data class Anki(
        val main: CardFormat?,
        val others: List<CardFormat>,
        val tags: List<String>,
        val duplicateCheck: Boolean?,
        val duplicateScope: DuplicateScope?,
        val duplicateAllModels: Boolean?,
        val duplicateBehavior: DuplicateBehavior?,
    )

    /** @property unknown source types Screenlate does not have. */
    data class Audio(
        val enabled: Boolean,
        val sources: List<AudioSource>,
        val unknown: List<String>,
        val volume: Int?,
        val autoPlay: Boolean?,
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** @throws IllegalArgumentException when the text is not a Yomitan settings export. */
        fun parse(text: String): YomitanSettings {
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: throw IllegalArgumentException("Not JSON")
            val options = root.obj("options") ?: throw IllegalArgumentException("No options")
            val profiles = options.array("profiles")?.mapNotNull { (it as? JsonObject)?.let(::profile) }.orEmpty()
            if (profiles.isEmpty()) throw IllegalArgumentException("No profiles")
            val current = options.int("profileCurrent")?.coerceIn(profiles.indices) ?: 0
            return YomitanSettings(profiles, current)
        }

        private fun profile(profile: JsonObject): Profile {
            val options = profile.obj("options") ?: JsonObject(emptyMap())
            val general = options.obj("general")
            val replacements = options.obj("translation")?.obj("textReplacements")
            return Profile(
                name = profile.string("name").orEmpty(),
                dictionaries = options.array("dictionaries").orEmpty().mapNotNull { item ->
                    val entry = item as? JsonObject ?: return@mapNotNull null
                    val name = entry.string("name") ?: return@mapNotNull null
                    Dictionary(name, entry.boolean("enabled") ?: true)
                },
                sortFrequencyDictionary = general?.string("sortFrequencyDictionary")?.takeIf { it.isNotBlank() },
                anki = options.obj("anki")?.let(::anki),
                audio = options.obj("audio")?.let(::audio),
                scanLength = options.obj("scanning")?.int("length"),
                maxResults = general?.int("maxResults"),
                textReplacements = parseReplacements(replacements),
                fontSize = general?.int("fontSize"),
                fontFamily = general?.string("fontFamily")?.trim()?.takeIf { it.isNotEmpty() },
                customPopupCss = general?.string("customPopupCss")?.takeIf { it.isNotBlank() },
                language = general?.string("language")?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

        private fun parseReplacements(replacements: JsonObject?): List<TextReplacement> =
            replacements?.array("groups").orEmpty().flatMap { group ->
                (group as? JsonArray).orEmpty().mapNotNull { entry ->
                    val obj = entry as? JsonObject ?: return@mapNotNull null
                    val pattern = obj.string("pattern")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    TextReplacement(
                        pattern = pattern,
                        replacement = obj.string("replacement").orEmpty(),
                        regex = true,
                        ignoreCase = obj.boolean("ignoreCase") ?: false,
                        enabled = true,
                    )
                }
            }

        private fun anki(anki: JsonObject): Anki {
            // Yomitan 25+ has a list of card formats; older versions one "terms" format.
            val formats = anki.array("cardFormats")
                ?.mapNotNull { it as? JsonObject }
                ?.filter { (it.string("type") ?: "term") == "term" }
                ?: listOfNotNull(anki.obj("terms"))
            val cardFormats = formats.map(::cardFormat)
            return Anki(
                main = cardFormats.firstOrNull(),
                others = cardFormats.drop(1),
                tags = anki.array("tags").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                duplicateCheck = anki.boolean("checkForDuplicates"),
                duplicateScope = when (anki.string("duplicateScope")) {
                    "collection" -> DuplicateScope.COLLECTION
                    "deck" -> DuplicateScope.DECK
                    "deck-root" -> DuplicateScope.DECK_ROOT
                    else -> null
                },
                duplicateAllModels = anki.boolean("duplicateScopeCheckAllModels"),
                duplicateBehavior = when (anki.string("duplicateBehavior")) {
                    "prevent" -> DuplicateBehavior.PREVENT
                    "overwrite" -> DuplicateBehavior.OVERWRITE
                    "new" -> DuplicateBehavior.NEW
                    else -> null
                },
            )
        }

        private fun cardFormat(format: JsonObject): CardFormat {
            val fields = mutableMapOf<String, String>()
            val modes = mutableMapOf<String, OverwriteMode>()
            format.obj("fields")?.forEach { (name, value) ->
                when (value) {
                    is JsonPrimitive -> fields[name] = FieldTemplate.normalizeImportedTemplate(value.contentOrNull.orEmpty())
                    is JsonObject -> {
                        fields[name] = FieldTemplate.normalizeImportedTemplate(value.string("value").orEmpty())
                        overwriteMode(value.string("overwriteMode"))?.let { modes[name] = it }
                    }
                    else -> Unit
                }
            }
            return CardFormat(
                deck = format.string("deck"),
                model = format.string("model"),
                fields = fields,
                overwriteModes = modes,
                name = format.string("name")?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

        private fun overwriteMode(name: String?): OverwriteMode? = when (name) {
            "coalesce" -> OverwriteMode.COALESCE
            "coalesce-new" -> OverwriteMode.COALESCE_NEW
            "overwrite" -> OverwriteMode.OVERWRITE
            "skip" -> OverwriteMode.SKIP
            "append" -> OverwriteMode.APPEND
            "prepend" -> OverwriteMode.PREPEND
            else -> null
        }

        private fun audio(audio: JsonObject): Audio {
            val sources = mutableListOf<AudioSource>()
            val unknown = mutableListOf<String>()
            audio.array("sources").orEmpty().mapNotNull { it as? JsonObject }.forEach { source ->
                val type = source.string("type").orEmpty()
                val mapped = audioSourceType(type)
                val url = if (mapped?.hasUrl == true) source.string("url").orEmpty().trim() else ""
                when {
                    mapped == null -> unknown += type
                    // Yomitan keeps a custom source without a URL; here it would only fail on every lookup.
                    mapped.hasUrl && url.isEmpty() -> Unit
                    else -> sources += AudioSource(mapped, url)
                }
            }
            return Audio(
                enabled = audio.boolean("enabled") ?: true,
                sources = sources.distinct(),
                unknown = unknown,
                volume = audio.int("volume"),
                autoPlay = audio.boolean("autoPlay"),
            )
        }

        private fun audioSourceType(type: String): AudioSourceType? = when (type) {
            "jpod101" -> AudioSourceType.JAPANESE_POD_101
            // Older Yomitan versions called the dictionary search source jpod101-alternate.
            "language-pod-101", "jpod101-alternate" -> AudioSourceType.LANGUAGE_POD_101
            "jisho" -> AudioSourceType.JISHO
            "lingua-libre" -> AudioSourceType.LINGUA_LIBRE
            "wiktionary" -> AudioSourceType.WIKTIONARY
            "text-to-speech", "text-to-speech-reading" -> AudioSourceType.TEXT_TO_SPEECH
            "custom" -> AudioSourceType.URL
            "custom-json" -> AudioSourceType.CUSTOM_JSON
            else -> null
        }

        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
        private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
        private fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
        private fun JsonObject.string(key: String): String? = primitive(key)?.contentOrNull
        private fun JsonObject.int(key: String): Int? = primitive(key)?.intOrNull
        private fun JsonObject.boolean(key: String): Boolean? = primitive(key)?.booleanOrNull
    }
}
