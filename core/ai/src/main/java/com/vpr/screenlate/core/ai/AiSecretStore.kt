package com.vpr.screenlate.core.ai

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
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Isolated store for AI provider API keys.
 * Implementations must never expose keys in DataStore, backups, WebView, or logs.
 */
interface AiSecretStore {
    fun getKey(profileId: String): String?
    fun setKey(profileId: String, key: String)
    fun removeKey(profileId: String)
    fun clearAll()
    fun hasKey(profileId: String): Boolean

    /** True if the encrypted store failed decryption and needs the user to re-enter keys. */
    fun isCorrupted(): Boolean = false
}

/**
 * Android Keystore-backed secret store using an AES-256-GCM key (`screenlate_ai_secrets_v1`) and an
 * encrypted file under `context.noBackupFilesDir`, excluded from Android Auto Backup and Screenlate backups.
 * Fails closed on Keystore or ciphertext corruption without crashing.
 */
@Singleton
class KeystoreAiSecretStore internal constructor(
    private val storageFileProvider: () -> File,
    private val existingKeyProvider: () -> SecretKey?,
    private val createKeyProvider: (corrupted: Boolean) -> SecretKey,
) : AiSecretStore {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        storageFileProvider = { File(context.noBackupFilesDir, STORAGE_FILE_NAME) },
        existingKeyProvider = ::getAndroidKeystoreExistingKey,
        createKeyProvider = ::getOrCreateAndroidKeystoreKey,
    )

    private val lock = Any()
    private var loaded: Boolean = false
    private var corrupted: Boolean = false
    private var cache: MutableMap<String, String> = LinkedHashMap()

    private val storageFile: File
        get() = storageFileProvider()

    override fun getKey(profileId: String): String? = synchronized(lock) {
        ensureLoaded()
        cache[profileId]?.takeIf { it.isNotBlank() }
    }

    override fun hasKey(profileId: String): Boolean = synchronized(lock) {
        ensureLoaded()
        !cache[profileId].isNullOrBlank()
    }

    override fun isCorrupted(): Boolean = synchronized(lock) {
        ensureLoaded()
        corrupted
    }

    private enum class PersistOutcome { OK, IO_ERROR, CRYPTO_ERROR }

    override fun setKey(profileId: String, key: String) {
        synchronized(lock) {
            ensureLoaded()
            val previous = cache[profileId]
            val trimmed = key.trim()
            if (trimmed.isEmpty()) {
                cache.remove(profileId)
            } else {
                cache[profileId] = trimmed
            }
            when (persistLocked()) {
                PersistOutcome.OK -> Unit
                PersistOutcome.IO_ERROR -> {
                    if (previous == null) cache.remove(profileId) else cache[profileId] = previous
                }
                PersistOutcome.CRYPTO_ERROR -> {
                    if (previous == null) cache.remove(profileId) else cache[profileId] = previous
                    corrupted = true
                }
            }
        }
    }

    override fun removeKey(profileId: String) {
        synchronized(lock) {
            ensureLoaded()
            val previous = cache.remove(profileId) ?: return
            when (persistLocked()) {
                PersistOutcome.OK -> Unit
                PersistOutcome.IO_ERROR -> cache[profileId] = previous
                PersistOutcome.CRYPTO_ERROR -> {
                    cache[profileId] = previous
                    corrupted = true
                }
            }
        }
    }

    override fun clearAll() {
        synchronized(lock) {
            cache.clear()
            loaded = true
            corrupted = false
            runCatching {
                val file = storageFile
                if (file.exists()) file.delete()
                val tmp = File(file.parentFile, "$STORAGE_FILE_NAME.tmp")
                if (tmp.exists()) tmp.delete()
            }.onFailure {
                Log.w(TAG, "Failed to delete secret store file during clearAll", it.redacted())
            }
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val file = storageFile
        if (!file.exists()) {
            cache = LinkedHashMap()
            corrupted = false
            return
        }
        try {
            val raw = file.readBytes()
            if (raw.size <= 1 + GCM_IV_LENGTH || raw[0] != FORMAT_VERSION) {
                throw IOException("Unexpected secret store format")
            }
            val iv = raw.copyOfRange(1, 1 + GCM_IV_LENGTH)
            val ciphertext = raw.copyOfRange(1 + GCM_IV_LENGTH, raw.size)
            val secretKey = existingKeyProvider() ?: throw GeneralSecurityException("Missing Keystore key")
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            val decoded = json.decodeFromString(mapSerializer, plaintext)
            cache = LinkedHashMap(decoded)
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
        Log.w(TAG, "AI secret store failed decryption; failing closed", cause.redacted())
        cache = LinkedHashMap()
        corrupted = true
    }

    private fun persistLocked(): PersistOutcome {
        val file = storageFile
        if (cache.isEmpty()) {
            if (file.exists() && !file.delete()) {
                Log.e(TAG, "Failed to delete empty AI secrets file")
                return PersistOutcome.IO_ERROR
            }
            corrupted = false
            return PersistOutcome.OK
        }
        return try {
            val secretKey = createKeyProvider(corrupted)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            if (iv == null || iv.size != GCM_IV_LENGTH) {
                throw GeneralSecurityException("Unexpected GCM IV length")
            }
            val payload = json.encodeToString(mapSerializer, cache).toByteArray(Charsets.UTF_8)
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
            Log.e(TAG, "Failed to encrypt AI secrets", e.redacted())
            PersistOutcome.CRYPTO_ERROR
        } catch (e: ProviderException) {
            Log.e(TAG, "Keystore provider failed while encrypting AI secrets", e.redacted())
            PersistOutcome.CRYPTO_ERROR
        } catch (e: IOException) {
            Log.e(TAG, "Failed to write AI secrets file", e.redacted())
            PersistOutcome.IO_ERROR
        }
    }

    private companion object {
        const val TAG = "AiSecretStore"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "screenlate_ai_secrets_v1"
        const val STORAGE_FILE_NAME = "ai_secrets.bin"
        const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION: Byte = 1
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_BITS = 128

        val json = Json { ignoreUnknownKeys = true }
        val mapSerializer = MapSerializer(String.serializer(), String.serializer())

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

/** Pure-JVM in-memory [AiSecretStore] for unit tests. */
class InMemoryAiSecretStore(
    initial: Map<String, String> = emptyMap(),
) : AiSecretStore {
    private val keys = LinkedHashMap(initial)
    private var corrupted = false

    override fun getKey(profileId: String): String? = keys[profileId]?.takeIf { it.isNotBlank() }

    override fun setKey(profileId: String, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) keys.remove(profileId) else keys[profileId] = trimmed
        corrupted = false
    }

    override fun removeKey(profileId: String) {
        keys.remove(profileId)
    }

    override fun clearAll() {
        keys.clear()
        corrupted = false
    }

    override fun hasKey(profileId: String): Boolean = !keys[profileId].isNullOrBlank()

    override fun isCorrupted(): Boolean = corrupted

    fun markCorrupted() {
        keys.clear()
        corrupted = true
    }
}
