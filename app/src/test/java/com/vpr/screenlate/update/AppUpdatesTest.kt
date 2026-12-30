package com.vpr.screenlate.update

import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppUpdatesTest {
    @get:Rule val folder = TemporaryFolder()

    private class MemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    @Test
    fun `automatic update check waits for saved offline mode without consuming the daily window`() = runBlocking {
        val store = MemoryDataStore()
        val updateSettings = UpdateSettingsRepository(store)
        val appSettings = AppSettingsRepository(store)
        appSettings.setOfflineMode(true)
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("""{"tag_name":"v1.3.0"}""".toResponseBody()).build()
        }.build()
        val updates = AppUpdates(
            context = ContextWrapper(null), client = client, settings = updateSettings, appSettings = appSettings,
            installedCodeProvider = { 10200L }, isCommitted = { false }, notifyConfirmation = { _, _ -> },
            startConfirmActivity = {}, scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), supported = true,
        )

        assertThat(appSettings.cachedOfflineMode).isNull()
        updates.checkIfDue()
        assertThat(requests).isEqualTo(0)
        assertThat(updateSettings.current().lastCheck).isEqualTo(0)

        appSettings.setOfflineMode(false)
        updates.checkIfDue()
        assertThat(requests).isEqualTo(1)
        assertThat(updates.state.value).isEqualTo(UpdateState.Available(Release(tag = "v1.3.0")))
    }

    @Test
    fun `interrupted APK download removes the partial file and remains available`() {
        val store = MemoryDataStore()
        val appSettings = AppSettingsRepository(store)
        val release = Release("v1.3.0", assets = listOf(ReleaseAsset("screenlate-v1.3.0-universal.apk", "http://localhost/update.apk")))
        val cache = folder.newFolder()
        val context = object : ContextWrapper(null) {
            override fun getCacheDir() = cache
        }
        var partialBytes = 0L
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val source = object : Source {
                private var started = false
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (!started) {
                        started = true
                        sink.writeUtf8("partial APK")
                        return 11
                    }
                    partialBytes = cache.walkTopDown().first { it.name == "update.apk" }.length()
                    runBlocking { appSettings.setOfflineMode(true) }
                    throw IOException("Canceled")
                }
                override fun timeout(): Timeout = Timeout.NONE
                override fun close() = Unit
            }.buffer()
            val body = object : ResponseBody() {
                override fun contentType() = null
                override fun contentLength() = -1L
                override fun source() = source
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body).build()
        }.build()
        val updates = AppUpdates(
            context = context, client = client, settings = UpdateSettingsRepository(store), appSettings = appSettings,
            installedCodeProvider = { 10200L }, isCommitted = { false }, notifyConfirmation = { _, _ -> },
            startConfirmActivity = {}, scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), supported = true,
        )

        updates.update(release)

        assertThat(partialBytes).isGreaterThan(0)
        assertThat(cache.walkTopDown().any { it.name == "update.apk" }).isFalse()
        assertThat(updates.state.value).isEqualTo(UpdateState.Available(release))
    }

    @Test
    fun `pending user action after process death restores Installing state and notifies`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        val updateSettings = UpdateSettingsRepository(store)
        val appSettings = AppSettingsRepository(MemoryDataStore())
        val release = Release(tag = "v1.3.0", name = "1.3.0")
        updateSettings.setPendingUpdate(PendingUpdate(release = release, sessionId = 42))

        val notified = mutableListOf<Pair<Release, Intent>>()
        val started = mutableListOf<Intent>()
        val updates = AppUpdates(
            context = ContextWrapper(null),
            client = OkHttpClient(),
            settings = updateSettings,
            appSettings = appSettings,
            installedCodeProvider = { 10200L },
            isCommitted = { it.sessionId == 42 },
            notifyConfirmation = { r, intent -> notified += r to intent },
            startConfirmActivity = { intent -> started += intent },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        val prompt = Intent()
        updates.onInstallStatus(41, PackageInstaller.STATUS_FAILURE, null).join()
        assertThat(updateSettings.pendingUpdate()?.sessionId).isEqualTo(42)
        updates.onInstallStatus(42, PackageInstaller.STATUS_PENDING_USER_ACTION, prompt).join()

        assertThat(updates.state.value).isEqualTo(UpdateState.Installing(release, prompt))
        assertThat(notified).containsExactly(release to prompt)
        assertThat(started).containsExactly(prompt)
    }

    @Test
    fun `restorePendingUpdate clears metadata when version advanced or session vanished`() = runBlocking<Unit> {
        val store = MemoryDataStore()
        val updateSettings = UpdateSettingsRepository(store)
        val appSettings = AppSettingsRepository(MemoryDataStore())
        val release = Release(tag = "v1.3.0", name = "1.3.0")

        // Case 1: version already advanced to v1.3.0 (10300) — notes are promoted to installedRelease
        val releaseWithNotes = Release(tag = "v1.3.0", name = "1.3.0", body = "- New feature")
        updateSettings.setPendingUpdate(PendingUpdate(release = releaseWithNotes, sessionId = 42))
        val afterUpgrade = AppUpdates(
            context = ContextWrapper(null),
            client = OkHttpClient(),
            settings = updateSettings,
            appSettings = appSettings,
            installedCodeProvider = { 10300L },
            isCommitted = { true },
            notifyConfirmation = { _, _ -> },
            startConfirmActivity = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            installTimestamps = { 100L to 200L },
        )
        assertThat(afterUpgrade.state.value).isEqualTo(UpdateState.Idle)
        assertThat(updateSettings.pendingUpdate()).isNull()
        assertThat(updateSettings.installedRelease()).isEqualTo(releaseWithNotes)
        assertThat(updateSettings.lastSeenVersionCode()).isEqualTo(10300L)

        // Case 1b: manual update to v1.4.0 (10400) clears stale v1.3.0 notes
        AppUpdates(
            context = ContextWrapper(null),
            client = OkHttpClient(),
            settings = updateSettings,
            appSettings = appSettings,
            installedCodeProvider = { 10400L },
            isCommitted = { false },
            notifyConfirmation = { _, _ -> },
            startConfirmActivity = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            installTimestamps = { 100L to 300L },
        )
        assertThat(updateSettings.installedRelease()).isNull()
        assertThat(updateSettings.lastSeenVersionCode()).isEqualTo(10400L)

        // Case 2: session vanished
        updateSettings.setPendingUpdate(PendingUpdate(release = release, sessionId = 99))
        val afterSessionGone = AppUpdates(
            context = ContextWrapper(null),
            client = OkHttpClient(),
            settings = updateSettings,
            appSettings = appSettings,
            installedCodeProvider = { 10200L },
            isCommitted = { false },
            notifyConfirmation = { _, _ -> },
            startConfirmActivity = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        assertThat(afterSessionGone.state.value).isEqualTo(UpdateState.Idle)
        assertThat(updateSettings.pendingUpdate()).isNull()
    }

    @Test
    fun `unfinished session is abandoned after process death`() = runBlocking<Unit> {
        val updateSettings = UpdateSettingsRepository(MemoryDataStore())
        val release = Release(tag = "v1.3.0", name = "1.3.0")
        updateSettings.setPendingUpdate(PendingUpdate(release = release, sessionId = 42))
        val abandoned = mutableListOf<Int>()
        val updates = AppUpdates(
            context = ContextWrapper(null),
            client = OkHttpClient(),
            settings = updateSettings,
            appSettings = AppSettingsRepository(MemoryDataStore()),
            installedCodeProvider = { 10200L },
            isCommitted = { false },
            notifyConfirmation = { _, _ -> },
            startConfirmActivity = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            abandonSession = { abandoned += it },
        )
        assertThat(updates.state.value).isEqualTo(UpdateState.Idle)
        assertThat(abandoned).containsExactly(42)
        assertThat(updateSettings.pendingUpdate()).isNull()
        assertThat(updateSettings.installedRelease()).isNull()
    }

    @Test
    fun `fresh install leaves installed release notes empty`() = runBlocking<Unit> {
        val updateSettings = UpdateSettingsRepository(MemoryDataStore())
        AppUpdates(
            context = ContextWrapper(null),
            client = OkHttpClient(),
            settings = updateSettings,
            appSettings = AppSettingsRepository(MemoryDataStore()),
            installedCodeProvider = { 10300L },
            isCommitted = { false },
            notifyConfirmation = { _, _ -> },
            startConfirmActivity = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            installTimestamps = { 1000L to 1000L },
        )
        assertThat(updateSettings.installedRelease()).isNull()
        assertThat(updateSettings.lastSeenVersionCode()).isEqualTo(10300L)
    }

    @Test
    fun `install success persists release notes before clearing pending update`() = runBlocking<Unit> {
        val updateSettings = UpdateSettingsRepository(MemoryDataStore())
        val release = Release(tag = "v1.3.0", name = "1.3.0", body = "## What's new\n\n- Feature A")
        updateSettings.setPendingUpdate(PendingUpdate(release = release, sessionId = 7))
        val updates = AppUpdates(
            context = ContextWrapper(null),
            client = OkHttpClient(),
            settings = updateSettings,
            appSettings = AppSettingsRepository(MemoryDataStore()),
            installedCodeProvider = { 10200L },
            isCommitted = { true },
            notifyConfirmation = { _, _ -> },
            startConfirmActivity = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        updates.onInstallStatus(7, PackageInstaller.STATUS_SUCCESS, null).join()
        assertThat(updateSettings.pendingUpdate()).isNull()
        assertThat(updateSettings.installedRelease()).isEqualTo(release)
        assertThat(updates.state.value).isEqualTo(UpdateState.UpToDate)
    }

    private fun testUpdates(cache: File, client: OkHttpClient): AppUpdates {
        val store = MemoryDataStore()
        return AppUpdates(
            context = object : ContextWrapper(null) {
                override fun getCacheDir() = cache
            },
            client = client,
            settings = UpdateSettingsRepository(store),
            appSettings = AppSettingsRepository(store),
            installedCodeProvider = { 10300L },
            isCommitted = { false },
            notifyConfirmation = { _, _ -> },
            startConfirmActivity = {},
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            supported = true,
        )
    }

    private fun unknownLengthBody(payload: ByteArray): ResponseBody {
        val source = object : Source {
            private var sent = false
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (sent) return -1
                sent = true
                sink.write(payload)
                return payload.size.toLong()
            }
            override fun timeout() = Timeout.NONE
            override fun close() {}
        }
        return object : ResponseBody() {
            override fun contentType() = null
            override fun contentLength() = -1L
            override fun source() = source.buffer()
        }
    }

    @Test
    fun `download reports copied and total bytes including final state`() = runBlocking<Unit> {
        val payload = ByteArray(100_000) { (it % 127).toByte() }
        val release = Release(
            tag = "v1.3.1",
            assets = listOf(ReleaseAsset("screenlate-v1.3.1-universal.apk", "http://localhost/update.apk", size = payload.size.toLong())),
        )
        val cache = folder.newFolder()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(payload.toResponseBody())
                .build()
        }.build()
        val updates = testUpdates(cache, client)
        updates.downloadTo(File(cache, "update.apk"), release.assets.single(), release)
        val finalState = updates.state.value as UpdateState.Downloading
        assertThat(finalState.downloadedBytes).isEqualTo(payload.size.toLong())
        assertThat(finalState.totalBytes).isEqualTo(payload.size.toLong())
        assertThat(finalState.fraction).isEqualTo(1f)
    }

    @Test
    fun `download falls back to asset size and clamps oversized payload fraction`() = runBlocking<Unit> {
        val payload = ByteArray(50_000) { 1 }
        val release = Release(
            tag = "v1.3.1",
            assets = listOf(ReleaseAsset("screenlate-v1.3.1-universal.apk", "http://localhost/update.apk", size = 40_000L)),
        )
        val cache = folder.newFolder()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(unknownLengthBody(payload))
                .build()
        }.build()
        val updates = testUpdates(cache, client)
        updates.downloadTo(File(cache, "update.apk"), release.assets.single(), release)
        val finalState = updates.state.value as UpdateState.Downloading
        assertThat(finalState.totalBytes).isEqualTo(40_000L)
        assertThat(finalState.downloadedBytes).isEqualTo(50_000L)
        assertThat(finalState.fraction).isEqualTo(1f)
    }

    @Test
    fun `download with unknown total and negative asset size reports raw bytes`() = runBlocking<Unit> {
        val payload = ByteArray(10_000) { 2 }
        val release = Release(
            tag = "v1.3.1",
            assets = listOf(ReleaseAsset("screenlate-v1.3.1-universal.apk", "http://localhost/update.apk", size = -10L)),
        )
        val cache = folder.newFolder()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(unknownLengthBody(payload))
                .build()
        }.build()
        val updates = testUpdates(cache, client)
        updates.downloadTo(File(cache, "update.apk"), release.assets.single(), release)
        val finalState = updates.state.value as UpdateState.Downloading
        assertThat(finalState.totalBytes).isEqualTo(0L)
        assertThat(finalState.downloadedBytes).isEqualTo(10_000L)
        assertThat(finalState.fraction).isEqualTo(0f)
    }
}
