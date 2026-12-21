package com.vpr.screenlate.core.ai

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.After
import org.junit.Test

class KeystoreAiSecretStoreTest {
    private val tempDir: File = Files.createTempDirectory("ai-secrets-test").toFile()

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun aesKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `ProviderException during load fails closed without throwing`() {
        val file = File(tempDir, "ai_secrets.bin")
        val key = aesKey()
        val writer = KeystoreAiSecretStore(
            storageFileProvider = { file },
            existingKeyProvider = { key },
            createKeyProvider = { key },
        )
        writer.setKey("p1", "secret-token")
        assertThat(file.exists()).isTrue()

        val reader = KeystoreAiSecretStore(
            storageFileProvider = { file },
            existingKeyProvider = { throw ProviderException("Keystore2 HAL unavailable") },
            createKeyProvider = { throw ProviderException("Keystore2 HAL unavailable") },
        )

        assertThat(reader.getKey("p1")).isNull()
        assertThat(reader.hasKey("p1")).isFalse()
        assertThat(reader.isCorrupted()).isTrue()
    }

    @Test
    fun `ProviderException during setKey rolls back cache and marks store corrupted without throwing`() {
        val file = File(tempDir, "ai_secrets.bin")
        val store = KeystoreAiSecretStore(
            storageFileProvider = { file },
            existingKeyProvider = { null },
            createKeyProvider = { throw ProviderException("TEE key generation failed") },
        )

        store.setKey("p1", "sk-12345")

        assertThat(store.getKey("p1")).isNull()
        assertThat(store.hasKey("p1")).isFalse()
        assertThat(store.isCorrupted()).isTrue()
    }

    @Test
    fun `ProviderException during removeKey rolls back cache and marks store corrupted without throwing`() {
        val file = File(tempDir, "ai_secrets.bin")
        val key = aesKey()
        var failWrite = false
        val store = KeystoreAiSecretStore(
            storageFileProvider = { file },
            existingKeyProvider = { key },
            createKeyProvider = {
                if (failWrite) throw ProviderException("Keystore busy")
                key
            },
        )
        store.setKey("p1", "k1")
        store.setKey("p2", "k2")
        assertThat(store.isCorrupted()).isFalse()

        failWrite = true
        store.removeKey("p1")

        assertThat(store.getKey("p1")).isEqualTo("k1")
        assertThat(store.isCorrupted()).isTrue()
    }
}
