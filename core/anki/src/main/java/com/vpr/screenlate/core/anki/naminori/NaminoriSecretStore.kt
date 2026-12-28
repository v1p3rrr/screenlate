package com.vpr.screenlate.core.anki.naminori

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Isolated store for the Naminori API token (`nmn_...`).
 * Implementations must never expose the token in DataStore, backups, WebView, or logs.
 */
interface NaminoriSecretStore {
    val tokenVersion: StateFlow<Long>
    fun getToken(): String?
    fun setToken(token: String): Boolean
    fun clearToken()
    fun hasToken(): Boolean
    fun isCorrupted(): Boolean = false

    companion object {
        const val MAX_TOKEN_LENGTH = 256

        /**
         * Validates that [raw] contains only header-safe visible ASCII (`0x21..0x7E`, no whitespace/CR/LF)
         * so OkHttp header construction can never throw an exception echoing the token.
         */
        fun validateToken(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_TOKEN_LENGTH) return null
            for (ch in trimmed) {
                val code = ch.code
                if (code !in 0x21..0x7E) return null
            }
            return trimmed
        }
    }
}

@Serializable
private data class StoredNaminoriSecret(val token: String = "")

/**
 * Android Keystore-backed store using an AES-256-GCM key (`screenlate_naminori_secrets_v1`) and an encrypted
 * file under `context.noBackupFilesDir`, excluded from Android Auto Backup and Screenlate backups.
 */
@Singleton
class KeystoreNaminoriSecretStore internal constructor(
    private val storageFileProvider: () -> File,
    private val existingKeyProvider: () -> SecretKey?,
    private val createKeyProvider: (corrupted: Boolean) -> SecretKey,
) : NaminoriSecretStore {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        storageFileProvider = { File(context.noBackupFilesDir, STORAGE_FILE_NAME) },
        existingKeyProvider = ::getAndroidKeystoreExistingKey,
        createKeyProvider = ::getOrCreateAndroidKeystoreKey,
    )

    private val lock = Any()
    private var loaded: Boolean = false
    private var corrupted: Boolean = false
    private var cachedToken: String? = null
    private val mutableTokenVersion = MutableStateFlow(0L)
    override val tokenVersion: StateFlow<Long> = mutableTokenVersion.asStateFlow()

    private val storageFile: File
        get() = storageFileProvider()

    override fun getToken(): String? = synchronized(lock) {
        ensureLoaded()
        cachedToken
    }

    override fun hasToken(): Boolean = synchronized(lock) {
        ensureLoaded()
        cachedToken != null
    }

    override fun isCorrupted(): Boolean = synchronized(lock) {
        ensureLoaded()
        corrupted
    }

    private enum class PersistOutcome { OK, IO_ERROR, CRYPTO_ERROR }

    override fun setToken(token: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            clearTokenLocked()
            return@synchronized true
        }
        val validated = NaminoriSecretStore.validateToken(trimmed) ?: return@synchronized false
        val previous = cachedToken
        cachedToken = validated
        when (persistLocked(validated)) {
            PersistOutcome.OK -> {
                mutableTokenVersion.value += 1L
                true
            }
            PersistOutcome.IO_ERROR -> {
                cachedToken = previous
                false
            }
            PersistOutcome.CRYPTO_ERROR -> {
                cachedToken = previous
                corrupted = true
                false
            }
        }
    }

    override fun clearToken() {
        synchronized(lock) {
            clearTokenLocked()
        }
    }

    private fun clearTokenLocked() {
        cachedToken = null
        loaded = true
        corrupted = false
        mutableTokenVersion.value += 1L
        runCatching {
            val file = storageFile
            if (file.exists() && !file.delete()) {
                file.writeBytes(ByteArray(0))
            }
            val tmp = File(file.parentFile, "$STORAGE_FILE_NAME.tmp")
            if (tmp.exists()) tmp.delete()
        }.onFailure {
            Log.w(TAG, "Failed to delete Naminori secret store file during clearToken", it.redacted())
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val file = storageFile
        if (!file.exists()) {
            cachedToken = null
            corrupted = false
            return
        }
        try {
            val raw = file.readBytes()
            if (raw.isEmpty()) {
                cachedToken = null
                corrupted = false
                return
            }
            if (raw.size <= 1 + GCM_IV_LENGTH || raw[0] != FORMAT_VERSION) {
                throw IOException("Unexpected secret store format")
            }
            val iv = raw.copyOfRange(1, 1 + GCM_IV_LENGTH)
            val ciphertext = raw.copyOfRange(1 + GCM_IV_LENGTH, raw.size)
            val secretKey = existingKeyProvider() ?: throw GeneralSecurityException("Missing Keystore key")
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            val decoded = json.decodeFromString(StoredNaminoriSecret.serializer(), plaintext)
            cachedToken = NaminoriSecretStore.validateToken(decoded.token)
            if (cachedToken == null && decoded.token.isNotEmpty()) {
                throw IllegalArgumentException("Invalid stored token characters")
            }
            corrupted = false
        } catch (e: GeneralSecurityException) {
            failClosed(e)
        } catch (e: ProviderException) {
            failClosed(e)
        } catch (e: IOException) {
            failClosed(e)
        } catch (e: SerializationException) {
            failClosed(e)
        } catch (e: IllegalArgumentException) {
            failClosed(e)
        }
    }

    private fun failClosed(cause: Throwable) {
        Log.w(TAG, "Naminori secret store failed decryption; failing closed", cause.redacted())
        cachedToken = null
        corrupted = true
    }

    private fun persistLocked(token: String): PersistOutcome {
        val file = storageFile
        return try {
            val secretKey = createKeyProvider(corrupted)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            if (iv == null || iv.size != GCM_IV_LENGTH) {
                throw GeneralSecurityException("Unexpected GCM IV length")
            }
            val payload = json.encodeToString(StoredNaminoriSecret.serializer(), StoredNaminoriSecret(token))
                .toByteArray(Charsets.UTF_8)
            val ciphertext = cipher.doFinal(payload)
            val output = ByteArray(1 + iv.size + ciphertext.size)
            output[0] = FORMAT_VERSION
            System.arraycopy(iv, 0, output, 1, iv.size)
            System.arraycopy(ciphertext, 0, output, 1 + iv.size, ciphertext.size)

            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "$STORAGE_FILE_NAME.tmp")
            tmp.writeBytes(output)
            if (!tmp.renameTo(file)) {
                file.writeBytes(output)
                tmp.delete()
            }
            corrupted = false
            PersistOutcome.OK
        } catch (e: GeneralSecurityException) {
            Log.e(TAG, "Failed to encrypt Naminori secret", e.redacted())
            PersistOutcome.CRYPTO_ERROR
        } catch (e: ProviderException) {
            Log.e(TAG, "Keystore provider failed while encrypting Naminori secret", e.redacted())
            PersistOutcome.CRYPTO_ERROR
        } catch (e: IOException) {
            Log.e(TAG, "Failed to write Naminori secret file", e.redacted())
            PersistOutcome.IO_ERROR
        }
    }

    private companion object {
        const val TAG = "NaminoriSecretStore"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "screenlate_naminori_secrets_v1"
        const val STORAGE_FILE_NAME = "naminori_secrets.bin"
        const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION: Byte = 1
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_BITS = 128

        val json = Json { ignoreUnknownKeys = true }

        fun getAndroidKeystoreExistingKey(): SecretKey? {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        }

        fun getOrCreateAndroidKeystoreKey(wasCorrupted: Boolean): SecretKey {
            if (!wasCorrupted) {
                getAndroidKeystoreExistingKey()?.let { return it }
            } else {
                runCatching {
                    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                    if (keyStore.containsAlias(KEY_ALIAS)) {
                        keyStore.deleteEntry(KEY_ALIAS)
                    }
                }
            }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            return generator.generateKey()
        }
    }
}

/** Pure-JVM in-memory [NaminoriSecretStore] for unit tests. */
class InMemoryNaminoriSecretStore(
    initialToken: String? = null,
) : NaminoriSecretStore {
    private var token: String? = initialToken?.let(NaminoriSecretStore::validateToken)
    private var corrupted = false
    private val mutableTokenVersion = MutableStateFlow(0L)
    override val tokenVersion: StateFlow<Long> = mutableTokenVersion.asStateFlow()

    override fun getToken(): String? = token

    override fun setToken(token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            clearToken()
            return true
        }
        val validated = NaminoriSecretStore.validateToken(trimmed) ?: return false
        this.token = validated
        corrupted = false
        mutableTokenVersion.value += 1L
        return true
    }

    override fun clearToken() {
        token = null
        corrupted = false
        mutableTokenVersion.value += 1L
    }

    override fun hasToken(): Boolean = token != null

    override fun isCorrupted(): Boolean = corrupted

    fun markCorrupted() {
        token = null
        corrupted = true
        mutableTokenVersion.value += 1L
    }
}
