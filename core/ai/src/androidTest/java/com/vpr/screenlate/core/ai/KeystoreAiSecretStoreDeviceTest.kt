package com.vpr.screenlate.core.ai

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies [KeystoreAiSecretStore] against the real AndroidKeyStore provider on device/emulator:
 * AES-256-GCM encryption at rest in `noBackupFilesDir`, round-trip read/delete/clearAll, and
 * fail-closed recovery on ciphertext corruption.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreAiSecretStoreDeviceTest {
    private val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolatedContext: ContextWrapper

    @Before
    fun setUp() {
        root = File(baseContext.cacheDir, "ai-keystore-${UUID.randomUUID()}").apply { mkdirs() }
        isolatedContext = object : ContextWrapper(baseContext) {
            override fun getNoBackupFilesDir(): File = File(root, "no-backup").apply { mkdirs() }
        }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun encryptsAtRestInNoBackupDirAndRoundTripsAcrossInstances() = runBlocking {
        val store1 = KeystoreAiSecretStore(isolatedContext)
        store1.setKey("prof-1", "sk-live-secret-12345")
        store1.setKey("prof-2", "sk-ant-secret-67890")

        val file = File(isolatedContext.noBackupFilesDir, "ai_secrets.bin")
        assertThat(file.exists()).isTrue()
        val rawText = file.readBytes().toString(Charsets.UTF_8)
        assertThat(rawText).doesNotContain("sk-live-secret-12345")
        assertThat(rawText).doesNotContain("sk-ant-secret-67890")

        val store2 = KeystoreAiSecretStore(isolatedContext)
        assertThat(store2.isCorrupted()).isFalse()
        assertThat(store2.getKey("prof-1")).isEqualTo("sk-live-secret-12345")
        assertThat(store2.getKey("prof-2")).isEqualTo("sk-ant-secret-67890")

        store2.removeKey("prof-1")
        assertThat(store2.getKey("prof-1")).isNull()
        assertThat(store2.getKey("prof-2")).isEqualTo("sk-ant-secret-67890")

        store2.clearAll()
        assertThat(store2.getKey("prof-2")).isNull()
        assertThat(file.exists()).isFalse()
    }

    @Test
    fun corruptedCiphertextFailsClosedWithoutCrashing() = runBlocking {
        val store1 = KeystoreAiSecretStore(isolatedContext)
        store1.setKey("prof-1", "sk-secret-abc")

        val file = File(isolatedContext.noBackupFilesDir, "ai_secrets.bin")
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)

        val store2 = KeystoreAiSecretStore(isolatedContext)
        assertThat(store2.getKey("prof-1")).isNull()
        assertThat(store2.isCorrupted()).isTrue()

        // Saving a fresh key recovers cleanly.
        store2.setKey("prof-1", "sk-fresh-key")
        assertThat(store2.isCorrupted()).isFalse()
        assertThat(store2.getKey("prof-1")).isEqualTo("sk-fresh-key")
    }
}
