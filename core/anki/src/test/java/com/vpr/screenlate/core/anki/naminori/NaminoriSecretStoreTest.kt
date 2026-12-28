package com.vpr.screenlate.core.anki.naminori

import com.google.common.truth.Truth.assertThat
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NaminoriSecretStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun testKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `round-trip encrypts and decrypts token and increments tokenVersion`() {
        val file = File(folder.root, "naminori_secrets.bin")
        var key: SecretKey? = testKey()
        val store1 = KeystoreNaminoriSecretStore(
            storageFileProvider = { file },
            existingKeyProvider = { key },
            createKeyProvider = { key!! },
        )

        assertThat(store1.hasToken()).isFalse()
        assertThat(store1.tokenVersion.value).isEqualTo(0L)
        assertThat(store1.setToken("  nmn_abc123_XYZ  ")).isTrue()
        assertThat(store1.hasToken()).isTrue()
        assertThat(store1.getToken()).isEqualTo("nmn_abc123_XYZ")
        assertThat(store1.tokenVersion.value).isEqualTo(1L)
        assertThat(file.readBytes().toString(Charsets.UTF_8)).doesNotContain("nmn_abc123_XYZ")

        val store2 = KeystoreNaminoriSecretStore(
            storageFileProvider = { file },
            existingKeyProvider = { key },
            createKeyProvider = { key!! },
        )
        assertThat(store2.getToken()).isEqualTo("nmn_abc123_XYZ")
        assertThat(store2.isCorrupted()).isFalse()

        store2.clearToken()
        assertThat(store2.hasToken()).isFalse()
        assertThat(store2.getToken()).isNull()
        assertThat(store2.tokenVersion.value).isEqualTo(1L)
        assertThat(file.exists()).isFalse()
    }

    @Test
    fun `corrupted ciphertext fails closed and exposes isCorrupted`() {
        val file = File(folder.root, "naminori_secrets.bin")
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16))
        val key = testKey()
        val store = KeystoreNaminoriSecretStore(
            storageFileProvider = { file },
            existingKeyProvider = { key },
            createKeyProvider = { key },
        )

        assertThat(store.hasToken()).isFalse()
        assertThat(store.getToken()).isNull()
        assertThat(store.isCorrupted()).isTrue()
    }

    @Test
    fun `rejects unsafe header characters and oversized tokens`() {
        val store = InMemoryNaminoriSecretStore()

        assertThat(store.setToken("nmn_bad\nAuthorization: evil")).isFalse()
        assertThat(store.setToken("nmn_bad\rvalue")).isFalse()
        assertThat(store.setToken("nmn_with space")).isFalse()
        assertThat(store.setToken("nmn_не_ascii")).isFalse()
        assertThat(store.setToken("a".repeat(257))).isFalse()
        assertThat(store.hasToken()).isFalse()

        assertThat(store.setToken("nmn_valid!#$%&'*+-.^_`|~09")).isTrue()
        assertThat(store.getToken()).isEqualTo("nmn_valid!#$%&'*+-.^_`|~09")
    }
}
