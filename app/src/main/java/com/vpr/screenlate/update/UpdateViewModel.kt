package com.vpr.screenlate.update

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Update state for the home screen's announcement and the About screen. */
@HiltViewModel
class UpdateViewModel @Inject constructor(
    private val updates: AppUpdates,
    private val settingsRepository: UpdateSettingsRepository,
    private val appSettings: AppSettingsRepository,
) : ViewModel() {
    val supported: Boolean get() = updates.supported
    val state: StateFlow<UpdateState> = updates.state
    val offlineMode: StateFlow<Boolean> =
        appSettings.offlineMode.stateIn(viewModelScope, SharingStarted.Eagerly, appSettings.cachedOfflineMode ?: false)
    val settings: StateFlow<UpdateSettings?> =
        settingsRepository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, settingsRepository.cachedSettings)

    /** The release announced in this session; it stays until dismissed, but is not announced again later. */
    private val announcedHere = MutableStateFlow<Release?>(null)
    val announcement: StateFlow<Release?> = announcedHere

    private fun matchingNotes(release: Release?): Release? {
        if (release == null) return null
        val matches = Releases.versionCode(release.tag)?.toLong() == updates.installedVersionCode
        return if (matches && Releases.parsedNotes(release).isNotEmpty()) release else null
    }

    private val initialInstalledNotes: Release? = matchingNotes(settingsRepository.cachedSettings?.installedRelease)
    private val initialPostUpdateCard: Release? = initialInstalledNotes?.takeIf {
        settingsRepository.cachedSettings?.dismissedInstalledTag != it.tag
    }

    /** Saved notes for the currently installed version (only when updated through the in-app updater). */
    val installedNotes: StateFlow<Release?> = settings
        .map { it?.installedRelease }
        .distinctUntilChanged()
        .map(::matchingNotes)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialInstalledNotes)

    /** Post-update card shown on Home until dismissed, hidden when a newer update announcement is shown. */
    val postUpdateCard: StateFlow<Release?> = combine(installedNotes, announcedHere, settings) { installed, pending, current ->
        if (installed != null && pending == null && current?.dismissedInstalledTag != installed.tag) installed else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, initialPostUpdateCard)

    init {
        viewModelScope.launch {
            combine(updates.state, settings.filterNotNull()) { state, current -> state to current }.collect { (state, current) ->
                val release = (state as? UpdateState.Available)?.release ?: return@collect
                if (current.announce && current.announcedTag != release.tag && announcedHere.value == null) {
                    announcedHere.value = release
                    settingsRepository.setAnnounced(release.tag)
                }
            }
        }
    }

    /** The daily check when the home screen opens. */
    fun checkIfDue() {
        viewModelScope.launch { updates.checkIfDue() }
    }

    fun check() {
        viewModelScope.launch { updates.check() }
    }

    fun update(release: Release) = updates.update(release)

    fun confirm(prompt: Intent) = updates.confirm(prompt)

    fun canInstall(): Boolean = updates.canInstall()

    fun dismissAnnouncement() {
        announcedHere.value = null
    }

    fun dismissInstalledCard() {
        val tag = postUpdateCard.value?.tag ?: installedNotes.value?.tag ?: return
        viewModelScope.launch { settingsRepository.setDismissedInstalledTag(tag) }
    }

    fun setAnnounce(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAnnounce(enabled) }
    }
}
