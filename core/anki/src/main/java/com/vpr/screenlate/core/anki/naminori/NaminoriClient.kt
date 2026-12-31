package com.vpr.screenlate.core.anki.naminori

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.network.OfflineCancellation
import com.vpr.screenlate.core.common.network.OfflineModeException
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

data class NaminoriAccount(
    val name: String,
    val vocabLearned: Int = 0,
)

data class NaminoriDeck(
    val id: String,
    val name: String,
    val path: String,
    val isDefault: Boolean = false,
)

data class NaminoriWordQuery(
    val jp: String,
    val kana: String,
    val key: String = "$jp\u0000$kana",
)

data class NaminoriMineText(
    val kind: String = "manga",
    val sourceUrl: String = "",
    val sourceTitle: String = "",
    val snippet: String = "",
    val image: String? = null,
    val audio: String? = null,
)

data class NaminoriMineRequest(
    val jp: String,
    val kana: String,
    val ru: String,
    val written: String? = null,
    val deckId: String? = null,
    val selection: String? = null,
    val wordAudio: String? = null,
    val text: NaminoriMineText? = null,
)

data class NaminoriMineResponse(
    val status: String,
    val cardId: String,
    val deckId: String? = null,
    val deckName: String? = null,
    val contextAdded: Boolean = true,
)

sealed interface NaminoriError {
    data object Offline : NaminoriError
    data object NoToken : NaminoriError
    data object Unauthorized : NaminoriError
    data class RateLimited(val retryAfterSec: Int? = null) : NaminoriError
    data object QuotaExceeded : NaminoriError
    data object PayloadTooLarge : NaminoriError
    data object SilentAudio : NaminoriError
    data object DeckNotFound : NaminoriError
    data object NetworkError : NaminoriError
    data object Timeout : NaminoriError
    data class ServerError(val code: Int) : NaminoriError
    data object BadResponse : NaminoriError
}

sealed interface NaminoriResult<out T> {
    data class Success<T>(val value: T) : NaminoriResult<T>
    data class Failure(val error: NaminoriError) : NaminoriResult<Nothing>
}

/**
 * REST API client for Naminori (`https://naminori.fun`).
 *
 * Enforces Forced Offline Mode before every request, disables redirects, caps response sizes at 2 MiB,
 * validates returned media paths and display strings, and never logs tokens, headers, or user card text.
 */
@Singleton
class NaminoriClient internal constructor(
    baseOkHttpClient: OkHttpClient,
    private val secretStore: NaminoriSecretStore,
    private val isOffline: () -> Boolean,
    private val baseUrl: String,
) {
    @Inject
    constructor(
        baseOkHttpClient: OkHttpClient,
        secretStore: NaminoriSecretStore,
        appSettings: AppSettingsRepository,
    ) : this(
        baseOkHttpClient = baseOkHttpClient,
        secretStore = secretStore,
        isOffline = appSettings::blocksRemoteAccess,
        baseUrl = PRODUCTION_BASE_URL,
    )

    private val httpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getMe(tokenOverride: String? = null): NaminoriResult<NaminoriAccount> =
        executeJson(
            path = "/api/v1/me",
            builder = { Request.Builder().url("$baseUrl/api/v1/me").get() },
            tokenOverride = tokenOverride,
        ) { root ->
            val obj = root as? JsonObject ?: return@executeJson NaminoriResult.Failure(NaminoriError.BadResponse)
            val userObj = (obj["user"] as? JsonObject) ?: obj
            val rawName = userObj["name"]?.stringOrNull()
                ?: userObj["username"]?.stringOrNull()
                ?: ""
            val learned = userObj["vocabLearned"]?.intOrNull()
                ?: (obj["stats"] as? JsonObject)?.get("vocabLearned")?.intOrNull()
                ?: 0
            NaminoriResult.Success(
                NaminoriAccount(
                    name = NaminoriTextFormatter.sanitizeDisplayText(rawName, maxLength = 120),
                    vocabLearned = learned.coerceAtLeast(0),
                ),
            )
        }

    suspend fun getDecks(tokenOverride: String? = null): NaminoriResult<List<NaminoriDeck>> =
        executeJson(
            path = "/api/v1/vocab/decks",
            builder = { Request.Builder().url("$baseUrl/api/v1/vocab/decks").get() },
            tokenOverride = tokenOverride,
        ) { root ->
            val array = when (root) {
                is JsonArray -> root
                is JsonObject -> (root["decks"] as? JsonArray) ?: (root["data"] as? JsonArray)
                else -> null
            } ?: return@executeJson NaminoriResult.Failure(NaminoriError.BadResponse)

            val decks = ArrayList<NaminoriDeck>(minOf(array.size, MAX_DECKS))
            for (element in array) {
                if (decks.size >= MAX_DECKS) break
                val obj = element as? JsonObject ?: continue
                val id = obj["id"]?.stringOrNull()?.trim().orEmpty()
                if (id.isEmpty()) continue
                val rawName = obj["name"]?.stringOrNull().orEmpty()
                val name = NaminoriTextFormatter.sanitizeDisplayText(rawName, maxLength = 200)
                val rawPath = obj["path"]?.stringOrNull().orEmpty()
                val path = NaminoriTextFormatter.sanitizeDisplayText(rawPath, maxLength = 200)
                    .ifEmpty { name }
                if (path.isEmpty()) continue
                val isDefault = obj["isDefault"]?.booleanOrNull() ?: false
                decks += NaminoriDeck(
                    id = id,
                    name = name.ifEmpty { path },
                    path = path,
                    isDefault = isDefault,
                )
            }
            NaminoriResult.Success(decks)
        }

    suspend fun checkStatus(
        words: List<NaminoriWordQuery>,
        deckId: String? = null,
        tokenOverride: String? = null,
    ): NaminoriResult<Map<String, NaminoriWordStatus>> {
        if (words.isEmpty()) return NaminoriResult.Success(emptyMap())
        val combined = LinkedHashMap<String, NaminoriWordStatus>(words.size)
        for (chunk in words.chunked(MAX_STATUS_BATCH)) {
            val bodyJson = buildJsonObject {
                put(
                    "words",
                    buildJsonArray {
                        for (word in chunk) {
                            add(
                                buildJsonObject {
                                    put("jp", word.jp)
                                    put("kana", word.kana)
                                    put("key", word.key)
                                },
                            )
                        }
                    },
                )
                if (!deckId.isNullOrBlank()) put("deckId", deckId)
            }
            val result = executeJson(
                path = "/api/v1/vocab/status",
                tokenOverride = tokenOverride,
                builder = {
                    Request.Builder()
                        .url("$baseUrl/api/v1/vocab/status")
                        .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                },
            ) { root ->
                parseStatusResponse(root)
            }
            when (result) {
                is NaminoriResult.Success -> combined.putAll(result.value)
                is NaminoriResult.Failure -> return result
            }
        }
        return NaminoriResult.Success(combined)
    }

    suspend fun uploadMedia(
        file: File,
        mimeType: String,
        idempotencyKey: String,
        tokenOverride: String? = null,
    ): NaminoriResult<String> {
        if (!file.exists() || !file.isFile) {
            return NaminoriResult.Failure(NaminoriError.BadResponse)
        }
        if (file.length() > NaminoriMediaPrep.MAX_UPLOAD_BYTES) {
            return NaminoriResult.Failure(NaminoriError.PayloadTooLarge)
        }
        val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.asRequestBody(mediaType))
            .build()
        return executeJson(
            path = "/api/media/store",
            hasMedia = true,
            tokenOverride = tokenOverride,
            builder = {
                Request.Builder()
                    .url("$baseUrl/api/media/store")
                    .header("Idempotency-Key", idempotencyKey)
                    .post(body)
            },
        ) { root ->
            val obj = root as? JsonObject ?: return@executeJson NaminoriResult.Failure(NaminoriError.BadResponse)
            val ok = obj["ok"]?.booleanOrNull() ?: true
            val url = obj["url"]?.stringOrNull()?.trim().orEmpty()
            if (!ok || !NaminoriTextFormatter.isValidMediaPath(url)) {
                NaminoriResult.Failure(NaminoriError.BadResponse)
            } else {
                NaminoriResult.Success(url)
            }
        }
    }

    suspend fun mineWord(request: NaminoriMineRequest, tokenOverride: String? = null): NaminoriResult<NaminoriMineResponse> {
        val bodyJson = buildJsonObject {
            put("jp", request.jp)
            put("kana", request.kana)
            put("ru", request.ru)
            request.written?.takeIf { it.isNotBlank() }?.let { put("written", it) }
            request.deckId?.takeIf { it.isNotBlank() }?.let { put("deckId", it) }
            request.selection?.takeIf { it.isNotBlank() }?.let { put("selection", it) }
            request.wordAudio?.takeIf { it.isNotBlank() }?.let { put("wordAudio", it) }
            request.text?.let { text ->
                val hasTextField = text.sourceUrl.isNotBlank() ||
                    text.sourceTitle.isNotBlank() ||
                    text.snippet.isNotBlank() ||
                    !text.image.isNullOrBlank() ||
                    !text.audio.isNullOrBlank()
                if (hasTextField) {
                    put(
                        "text",
                        buildJsonObject {
                            put("kind", text.kind)
                            // Server schema requires sourceUrl, sourceTitle, and snippet as strings (empty allowed).
                            put("sourceUrl", text.sourceUrl)
                            put("sourceTitle", text.sourceTitle)
                            put("snippet", text.snippet)
                            text.image?.takeIf { it.isNotBlank() }?.let { put("image", it) }
                            text.audio?.takeIf { it.isNotBlank() }?.let { put("audio", it) }
                        },
                    )
                }
            }
        }
        val result = executeJson(
            path = "/api/v1/vocab/mine",
            hasMedia = request.wordAudio != null || request.text?.image != null || request.text?.audio != null,
            tokenOverride = tokenOverride,
            builder = {
                Request.Builder()
                    .url("$baseUrl/api/v1/vocab/mine")
                    .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            },
        ) { root ->
            val obj = root as? JsonObject ?: return@executeJson NaminoriResult.Failure(NaminoriError.BadResponse)
            val ok = obj["ok"]?.booleanOrNull() ?: true
            val cardId = obj["cardId"]?.stringOrNull()?.trim().orEmpty()
            if (!ok || cardId.isEmpty()) {
                return@executeJson NaminoriResult.Failure(NaminoriError.BadResponse)
            }
            val status = obj["status"]?.stringOrNull()?.trim().orEmpty().ifEmpty { "added" }
            val deckId = obj["deckId"]?.stringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            val deckName = obj["deckName"]?.stringOrNull()?.let {
                NaminoriTextFormatter.sanitizeDisplayText(it, maxLength = 200).takeIf(String::isNotEmpty)
            }
            val contextElem = obj["context"]
            val contextAdded = when {
                obj["contextAdded"]?.booleanOrNull() != null -> obj["contextAdded"]!!.booleanOrNull()!!
                contextElem is JsonPrimitive && contextElem.booleanOrNull != null -> contextElem.booleanOrNull!!
                contextElem is JsonPrimitive && contextElem.isString ->
                    contextElem.content.isNotBlank() && contextElem.content != "none"
                contextElem != null && contextElem !is JsonNull -> true
                else -> status == "added"
            }
            NaminoriResult.Success(
                NaminoriMineResponse(
                    status = status,
                    cardId = cardId,
                    deckId = deckId,
                    deckName = deckName,
                    contextAdded = contextAdded,
                ),
            )
        }
        if (result == NaminoriResult.Failure(NaminoriError.BadResponse)) {
            Log.w(
                TAG,
                "mineWord shape: jpLen=${request.jp.length} kanaLen=${request.kana.length} " +
                    "ruLen=${request.ru.length} writtenLen=${request.written?.length ?: 0} " +
                    "hasDeckId=${!request.deckId.isNullOrBlank()} selLen=${request.selection?.length ?: 0} " +
                    "hasWordAudio=${!request.wordAudio.isNullOrBlank()} textKind=${request.text?.kind} " +
                    "urlLen=${request.text?.sourceUrl?.length ?: 0} " +
                    "srcLen=${request.text?.sourceTitle?.length ?: 0} snipLen=${request.text?.snippet?.length ?: 0} " +
                    "hasImg=${!request.text?.image.isNullOrBlank()} hasSentAudio=${!request.text?.audio.isNullOrBlank()}",
            )
        }
        return result
    }

    suspend fun addTags(cardId: String, tags: List<String>, tokenOverride: String? = null): NaminoriResult<Unit> {
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanTags.isEmpty()) return NaminoriResult.Success(Unit)
        val bodyJson = buildJsonObject {
            put("cardId", cardId)
            put("action", "addTags")
            put("tags", buildJsonArray { cleanTags.forEach { add(JsonPrimitive(it)) } })
        }
        return executeJson(
            path = "/api/v1/cards",
            tokenOverride = tokenOverride,
            builder = {
                Request.Builder()
                    .url("$baseUrl/api/v1/cards")
                    .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            },
        ) {
            NaminoriResult.Success(Unit)
        }
    }

    private fun parseStatusResponse(root: JsonElement): NaminoriResult<Map<String, NaminoriWordStatus>> {
        val rootObj = root as? JsonObject ?: return NaminoriResult.Failure(NaminoriError.BadResponse)
        val resultsNode = rootObj["results"] ?: rootObj["statuses"] ?: rootObj
        val out = LinkedHashMap<String, NaminoriWordStatus>()
        when (resultsNode) {
            is JsonObject -> {
                for ((key, value) in resultsNode) {
                    val item = value as? JsonObject ?: continue
                    out[key] = parseWordStatus(item)
                }
            }
            is JsonArray -> {
                for (element in resultsNode) {
                    val item = element as? JsonObject ?: continue
                    val key = item["key"]?.stringOrNull() ?: continue
                    out[key] = parseWordStatus(item)
                }
            }
            else -> return NaminoriResult.Failure(NaminoriError.BadResponse)
        }
        return NaminoriResult.Success(out)
    }

    private fun parseWordStatus(item: JsonObject): NaminoriWordStatus {
        val card = item["card"]?.booleanOrNull() ?: false
        val cardId = item["cardId"]?.stringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val rawDeckName = (item["deck"] as? JsonObject)?.get("name")?.stringOrNull()
            ?: item["deckName"]?.stringOrNull()
        val deckName = rawDeckName?.let {
            NaminoriTextFormatter.sanitizeDisplayText(it, maxLength = 200).takeIf(String::isNotEmpty)
        }
        val state = item["state"]?.stringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val elsewhereName = when (val elsewhere = item["elsewhere"]) {
            null, is JsonNull -> null
            is JsonPrimitive -> when {
                elsewhere.isString -> NaminoriTextFormatter.sanitizeDisplayText(elsewhere.content, 200)
                elsewhere.booleanOrNull == true -> ""
                else -> null
            }
            is JsonObject -> {
                val raw = elsewhere["deckName"]?.stringOrNull()
                    ?: elsewhere["name"]?.stringOrNull()
                    ?: ""
                NaminoriTextFormatter.sanitizeDisplayText(raw, 200)
            }
            else -> null
        }
        return NaminoriWordStatus(
            card = card,
            cardId = cardId,
            deckName = deckName,
            state = state,
            elsewhereName = elsewhereName,
        )
    }

    private suspend fun <T> executeJson(
        path: String,
        hasMedia: Boolean = false,
        tokenOverride: String? = null,
        builder: () -> Request.Builder,
        parse: (JsonElement) -> NaminoriResult<T>,
    ): NaminoriResult<T> {
        if (isOffline()) return NaminoriResult.Failure(NaminoriError.Offline)
        val token = if (tokenOverride != null) {
            NaminoriSecretStore.validateToken(tokenOverride) ?: return NaminoriResult.Failure(NaminoriError.Unauthorized)
        } else {
            secretStore.getToken() ?: return NaminoriResult.Failure(NaminoriError.NoToken)
        }

        val cancellation = OfflineCancellation()
        val request = builder()
            .header("Authorization", "Bearer $token")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .tag(OfflineCancellation::class.java, cancellation)
            .build()
        val call = httpClient.newCall(request)
        val startNs = System.nanoTime()

        return withContext(Dispatchers.IO) {
            val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use { response ->
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    val result = handleResponse(path, response, parse)
                    val outcomeLabel = when (result) {
                        is NaminoriResult.Success -> "ok"
                        is NaminoriResult.Failure -> result.error.javaClass.simpleName
                    }
                    Log.i(TAG, "$path -> HTTP ${response.code} ($outcomeLabel, ${elapsedMs}ms, media=$hasMedia)")
                    result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OfflineModeException) {
                Log.i(TAG, "$path -> blocked by offline mode")
                NaminoriResult.Failure(NaminoriError.Offline)
            } catch (e: SocketTimeoutException) {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                Log.w(TAG, "$path -> timeout (${elapsedMs}ms)")
                NaminoriResult.Failure(NaminoriError.Timeout)
            } catch (e: InterruptedIOException) {
                if (cancellation.canceledByOfflineMode) {
                    NaminoriResult.Failure(NaminoriError.Offline)
                } else {
                    currentCoroutineContext().ensureActive()
                    NaminoriResult.Failure(NaminoriError.Timeout)
                }
            } catch (e: IOException) {
                if (cancellation.canceledByOfflineMode) {
                    NaminoriResult.Failure(NaminoriError.Offline)
                } else {
                    currentCoroutineContext().ensureActive()
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    Log.w(TAG, "$path -> network error ${e.javaClass.simpleName} (${elapsedMs}ms)")
                    NaminoriResult.Failure(NaminoriError.NetworkError)
                }
            } finally {
                canceller.cancel()
            }
        }
    }

    private fun <T> handleResponse(
        path: String,
        response: Response,
        parse: (JsonElement) -> NaminoriResult<T>,
    ): NaminoriResult<T> {
        val code = response.code
        val retryAfter = response.header("Retry-After")?.trim()?.toIntOrNull()
        val bodyText = readBoundedBody(response) ?: return NaminoriResult.Failure(
            if (code in 500..599) NaminoriError.ServerError(code) else NaminoriError.BadResponse,
        )

        if (!response.isSuccessful) {
            val detail = summarizeSafeErrorBody(bodyText)
            if (detail.isNotEmpty()) {
                Log.w(TAG, "$path -> HTTP $code detail=$detail")
            }
            return NaminoriResult.Failure(classifyHttpError(path, code, bodyText, retryAfter))
        }
        val element = runCatching { json.parseToJsonElement(bodyText) }.getOrNull()
            ?: return NaminoriResult.Failure(NaminoriError.BadResponse)
        return parse(element)
    }

    private fun readBoundedBody(response: Response): String? {
        val body = response.body
        if (body.contentLength() > MAX_RESPONSE_BYTES) return null
        val source = body.source()
        if (source.request(MAX_RESPONSE_BYTES + 1)) return null
        return body.string()
    }

    private fun classifyHttpError(
        path: String,
        code: Int,
        bodyText: String,
        retryAfterSec: Int?,
    ): NaminoriError {
        val parsed = runCatching { json.parseToJsonElement(bodyText) as? JsonObject }.getOrNull()
        val errorTag = listOfNotNull(
            parsed?.get("error")?.stringOrNull(),
            parsed?.get("code")?.stringOrNull(),
        ).joinToString(" ").lowercase()

        return when (code) {
            401 -> NaminoriError.Unauthorized
            404 -> NaminoriError.DeckNotFound
            413 -> NaminoriError.PayloadTooLarge
            422 -> if ("silent" in errorTag || (path == "/api/media/store" && "silent" in bodyText.lowercase())) {
                NaminoriError.SilentAudio
            } else {
                NaminoriError.BadResponse
            }
            429 -> NaminoriError.RateLimited(retryAfterSec)
            507 -> NaminoriError.QuotaExceeded
            in 500..599 -> NaminoriError.ServerError(code)
            else -> when {
                "silent" in errorTag -> NaminoriError.SilentAudio
                "quota" in errorTag -> NaminoriError.QuotaExceeded
                "too_large" in errorTag || "payload" in errorTag -> NaminoriError.PayloadTooLarge
                "unauthorized" in errorTag -> NaminoriError.Unauthorized
                "deck" in errorTag && "not" in errorTag -> NaminoriError.DeckNotFound
                else -> NaminoriError.BadResponse
            }
        }
    }

    private fun JsonElement.stringOrNull(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement.intOrNull(): Int? =
        (this as? JsonPrimitive)?.intOrNull

    private fun JsonElement.booleanOrNull(): Boolean? =
        (this as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val PRODUCTION_BASE_URL = "https://naminori.fun"
        const val NAMINORI_PACKAGE = "fun.naminori.app"
        const val NAMINORI_DECKS_WEB_URL = "https://naminori.fun/vocab/decks"
        const val NAMINORI_API_TOKENS_URL = "https://naminori.fun/settings#api-tokens"
        const val MAX_RESPONSE_BYTES = 2L * 1024L * 1024L
        const val MAX_STATUS_BATCH = 200
        const val MAX_DECKS = 500
        private const val TAG = "NaminoriClient"
        private const val USER_AGENT = "Screenlate (https://github.com/v1p3rrr/screenlate)"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SAFE_IDENT = Regex("""^[A-Za-z0-9_.-]{1,32}$""")
        private val SAFE_NUMBER = Regex("""^-?[0-9]+(\.[0-9]+)?$""")
        private val KNOWN_ERROR_TAGS = setOf(
            "bad input", "invalid body", "invalid_body", "validation_error", "unauthorized",
            "forbidden", "not_found", "deck_not_found", "silent audio", "silent_audio",
            "quota exceeded", "quota_exceeded", "too_large", "payload_too_large",
            "rate_limited", "rate limited", "internal_error", "server_error",
        )
        private val ERROR_JSON = Json { ignoreUnknownKeys = true }

        /**
         * Summarizes a JSON error body strictly into schema metadata (keys, allowlisted error tags,
         * Zod issue `path`/`code`/`expected`/numeric bounds, and `details` field counts) so neither
         * non-ASCII nor arbitrary ASCII user text/tokens/URLs can ever enter logs.
         */
        internal fun summarizeSafeErrorBody(bodyText: String): String {
            val obj = runCatching {
                ERROR_JSON.parseToJsonElement(bodyText) as? JsonObject
            }.getOrNull() ?: return ""
            fun safeIdent(raw: String): String? =
                raw.trim().takeIf { SAFE_IDENT.matches(it) && !it.startsWith("nmn_", ignoreCase = true) }
            fun safeNum(raw: String): String? =
                raw.trim().takeIf { SAFE_NUMBER.matches(it) && it.length <= 16 }

            val parts = mutableListOf<String>()
            val keys = obj.keys.mapNotNull(::safeIdent).take(8)
            if (keys.isNotEmpty()) parts += "keys=[${keys.joinToString(",")}]"
            listOf("error", "code").forEach { key ->
                val raw = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase()
                    ?: return@forEach
                if (raw in KNOWN_ERROR_TAGS) parts += "$key=$raw"
            }
            val issueList = listOf("issues", "errors", "details")
                .firstNotNullOfOrNull { obj[it] as? JsonArray }
            if (issueList != null && issueList.isNotEmpty()) {
                val formatted = issueList.take(5).mapNotNull { elem ->
                    val issue = elem as? JsonObject ?: return@mapNotNull null
                    val fields = mutableListOf<String>()
                    val path = (issue["path"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content?.let(::safeIdent) }
                        ?.takeIf { it.isNotEmpty() }
                        ?.joinToString(".")
                        ?: (issue["path"] as? JsonPrimitive)?.content?.let(::safeIdent)
                    if (path != null) fields += "path=$path"
                    listOf("code", "expected").forEach { meta ->
                        val v = (issue[meta] as? JsonPrimitive)?.content?.let(::safeIdent)
                        if (v != null) fields += "$meta=$v"
                    }
                    listOf("maximum", "minimum").forEach { meta ->
                        val v = (issue[meta] as? JsonPrimitive)?.content?.let(::safeNum)
                        if (v != null) fields += "$meta=$v"
                    }
                    fields.takeIf { it.isNotEmpty() }?.joinToString(" ")?.let { "{$it}" }
                }
                if (formatted.isNotEmpty()) parts += "issues=[${formatted.joinToString("; ")}]"
            }
            val detailsObj = obj["details"] as? JsonObject
            if (detailsObj != null && detailsObj.isNotEmpty()) {
                val formatted = detailsObj.entries.take(5).mapNotNull { (field, value) ->
                    val cleanField = safeIdent(field) ?: return@mapNotNull null
                    val count = (value as? JsonArray)?.size ?: 0
                    if (count > 0) "$cleanField:$count" else cleanField
                }
                if (formatted.isNotEmpty()) parts += "details={${formatted.joinToString(",")}}"
            }
            return parts.joinToString(" ").take(240)
        }
    }
}
