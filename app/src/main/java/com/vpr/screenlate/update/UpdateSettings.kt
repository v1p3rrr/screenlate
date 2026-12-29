package com.vpr.screenlate.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.common.settings.cached
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PendingUpdate(
    val release: Release,
    val sessionId: Int,
    val confirmationUri: String? = null,
)

/**
 * @property announce new versions are looked for when the app opens and announced on the home screen.
 * @property lastCheck time of the last automatic check, in milliseconds.
 * @property announcedTag the release already announced; each version is announced once.
 * @property installedRelease the release downloaded by the in-app updater matching the installed version.
 * @property dismissedInstalledTag the installed release whose post-update home card was dismissed.
 * @property lastSeenVersionCode the last installed version code observed by the app.
 */
data class UpdateSettings(
    val announce: Boolean = true,
    val lastCheck: Long = 0,
    val announcedTag: String? = null,
    val installedRelease: Release? = null,
    val dismissedInstalledTag: String? = null,
    val lastSeenVersionCode: Long? = null,
)

@Singleton
class UpdateSettingsRepository @Inject constructor(private val dataStore: DataStore<Preferences>) {
    private data class RawUpdateSettings(
        val announce: Boolean?,
        val lastCheck: Long?,
        val announcedTag: String?,
        val installedRelease: String?,
        val dismissedInstalledTag: String?,
        val lastSeenVersionCode: Long?,
    )

    private fun readRaw(prefs: Preferences) = RawUpdateSettings(
        announce = prefs[ANNOUNCE],
        lastCheck = prefs[LAST_CHECK],
        announcedTag = prefs[ANNOUNCED],
        installedRelease = prefs[INSTALLED_RELEASE],
        dismissedInstalledTag = prefs[DISMISSED_INSTALLED],
        lastSeenVersionCode = prefs[LAST_SEEN_VERSION_CODE],
    )

    private fun decodeRaw(raw: RawUpdateSettings): UpdateSettings {
        val installed = raw.installedRelease?.let { stored ->
            runCatching { json.decodeFromString<Release>(stored) }.getOrNull()
        }
        return UpdateSettings(
            announce = raw.announce ?: true,
            lastCheck = raw.lastCheck ?: 0,
            announcedTag = raw.announcedTag,
            installedRelease = installed,
            dismissedInstalledTag = raw.dismissedInstalledTag,
            lastSeenVersionCode = raw.lastSeenVersionCode,
        )
    }

    private val readUpdateSettings: (Preferences) -> UpdateSettings = { prefs ->
        decodeRaw(readRaw(prefs))
    }

    val settings: Flow<UpdateSettings> = dataStore.data
        .map(::readRaw)
        .distinctUntilChanged()
        .map(::decodeRaw)
        .distinctUntilChanged()

    /** The settings as last read, for a screen's first frame; null before the first read. */
    val cachedSettings: UpdateSettings? get() = dataStore.cached(readUpdateSettings)

    suspend fun current(): UpdateSettings = settings.first()

    suspend fun setAnnounce(enabled: Boolean) {
        dataStore.edit { it[ANNOUNCE] = enabled }
    }

    suspend fun setLastCheck(time: Long) {
        dataStore.edit { it[LAST_CHECK] = time }
    }

    suspend fun setAnnounced(tag: String) {
        dataStore.edit { it[ANNOUNCED] = tag }
    }

    suspend fun installedRelease(): Release? = current().installedRelease

    suspend fun setInstalledRelease(release: Release?) {
        dataStore.edit { prefs ->
            if (release == null) {
                prefs.remove(INSTALLED_RELEASE)
                prefs.remove(DISMISSED_INSTALLED)
            } else {
                val previousTag = prefs[INSTALLED_RELEASE]?.let { raw ->
                    runCatching { json.decodeFromString<Release>(raw) }.getOrNull()?.tag
                }
                prefs[INSTALLED_RELEASE] = json.encodeToString(release)
                if (previousTag != release.tag) prefs.remove(DISMISSED_INSTALLED)
            }
        }
    }

    suspend fun setDismissedInstalledTag(tag: String?) {
        dataStore.edit { prefs ->
            if (tag == null) prefs.remove(DISMISSED_INSTALLED)
            else prefs[DISMISSED_INSTALLED] = tag
        }
    }

    suspend fun lastSeenVersionCode(): Long? = dataStore.data.first()[LAST_SEEN_VERSION_CODE]

    suspend fun setLastSeenVersionCode(code: Long) {
        dataStore.edit { it[LAST_SEEN_VERSION_CODE] = code }
    }

    suspend fun pendingUpdate(): PendingUpdate? {
        val raw = dataStore.data.first()[PENDING_UPDATE] ?: return null
        return runCatching { json.decodeFromString<PendingUpdate>(raw) }.getOrNull()
    }

    suspend fun setPendingUpdate(pending: PendingUpdate?) {
        dataStore.edit { prefs ->
            if (pending == null) prefs.remove(PENDING_UPDATE)
            else prefs[PENDING_UPDATE] = json.encodeToString(pending)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val ANNOUNCE = booleanPreferencesKey("update_announce")
        val LAST_CHECK = longPreferencesKey("update_last_check")
        val ANNOUNCED = stringPreferencesKey("update_announced_tag")
        val INSTALLED_RELEASE = stringPreferencesKey("update_installed_release")
        val DISMISSED_INSTALLED = stringPreferencesKey("update_dismissed_installed_tag")
        val LAST_SEEN_VERSION_CODE = longPreferencesKey("update_last_seen_version_code")
        val PENDING_UPDATE = stringPreferencesKey("update_pending")
    }
}
