package com.vpr.screenlate.update

import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Test

class AppUpdatesTest {
    private class MemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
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

        // Case 1: version already advanced to v1.3.0 (10300)
        updateSettings.setPendingUpdate(PendingUpdate(release = release, sessionId = 42))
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
        )
        assertThat(afterUpgrade.state.value).isEqualTo(UpdateState.Idle)
        assertThat(updateSettings.pendingUpdate()).isNull()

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
    }
}
