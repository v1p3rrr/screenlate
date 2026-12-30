package com.vpr.screenlate.search

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.dictionary.api.catalog.CatalogCategory
import com.vpr.screenlate.dictionary.api.imports.ImportTask
import com.vpr.screenlate.overlay.install.InstallationStatus
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SearchLanguageSelectionTest {
    @Test
    fun `a fresh search follows the active language and a turned on override is local to Search`() {
        val state = LanguageProfilesState(listOf(Language.JAPANESE, Language.ENGLISH), Language.JAPANESE)
        assertThat(searchLanguage(state, null)).isEqualTo(Language.JAPANESE)
        assertThat(searchLanguage(state, Language.ENGLISH)).isEqualTo(Language.ENGLISH)
        assertThat(state.active).isEqualTo(Language.JAPANESE)
        assertThat(searchLanguage(state.copy(active = Language.ENGLISH), null)).isEqualTo(Language.ENGLISH)
        assertThat(searchLanguage(state.copy(turnedOn = listOf(Language.JAPANESE)), Language.ENGLISH))
            .isEqualTo(Language.JAPANESE)
    }

    @Test
    fun `a displayed page accepts note actions only for its current query and language`() {
        val english = SearchResults("word", Language.ENGLISH, emptyList(), noTermDictionary = null)
        val japanese = english.copy(language = Language.JAPANESE)
        val previous = DisplayedSearch(english, "1")
        val next = DisplayedSearch(japanese, "2")

        assertThat(previous.matches(english, Language.ENGLISH, " word ")).isTrue()
        assertThat(previous.matches(english, Language.JAPANESE, "word")).isFalse()
        assertThat(previous.matches(japanese, Language.JAPANESE, "word")).isFalse()
        assertThat(previous.matches(english, Language.ENGLISH, "other")).isFalse()
        assertThat(previous.matches(english.copy(), Language.ENGLISH, "word")).isFalse()
        assertThat(next.matches(japanese, Language.JAPANESE, "word")).isTrue()
        assertThat(next.sourceId).isNotEqualTo(previous.sourceId)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `same ready query re-runs on dictionary inputs while download ticks do not`() = runTest {
        val task = ImportTask(UUID.randomUUID(), "dict", ImportTask.State.DOWNLOADING, percent = 10,
            titles = emptyList(), error = null)
        val ready = InstallationStatus(Language.JAPANESE, emptySet(), true, false, listOf(task), 0)
        val statuses = MutableStateFlow(ready)
        val inputs = MutableSharedFlow<Language>(replay = 1).apply { tryEmit(Language.JAPANESE) }
        val requests = mutableListOf<SearchRequest?>()
        backgroundScope.launch {
            searchRequests(MutableStateFlow("query"), statuses, inputs, batchDelayMs = 0L).collect { requests += it }
        }
        runCurrent()
        statuses.value = ready.copy(tasks = listOf(task.copy(percent = 20)))
        runCurrent()
        assertThat(requests).hasSize(1)

        inputs.emit(Language.JAPANESE)
        runCurrent()
        assertThat(requests).hasSize(2)
        assertThat(requests[1]).isEqualTo(requests[0])

        statuses.value = ready.copy(tasks = emptyList())
        runCurrent()
        assertThat(requests).hasSize(3)
        inputs.emit(Language.ENGLISH)
        runCurrent()
        assertThat(requests.last()).isNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `simultaneous readiness and dictionary input updates batch into one search request`() = runTest {
        val task = ImportTask(UUID.randomUUID(), "dict", ImportTask.State.DOWNLOADING, percent = 100,
            titles = emptyList(), error = null)
        val ready = InstallationStatus(Language.JAPANESE, emptySet(), true, false, listOf(task), 0)
        val query = MutableStateFlow("query")
        val statuses = MutableStateFlow(ready)
        val inputs = MutableSharedFlow<Language>(replay = 1).apply { tryEmit(Language.JAPANESE) }
        val requests = mutableListOf<SearchRequest?>()
        backgroundScope.launch { searchRequests(query, statuses, inputs, batchDelayMs = 16L).collect { requests += it } }
        advanceTimeBy(16L)
        runCurrent()
        assertThat(requests).hasSize(1)

        // Query changes still emit immediately without waiting for batchDelayMs.
        query.value = "next"
        runCurrent()
        assertThat(requests).hasSize(2)
        assertThat(requests.last()?.query).isEqualTo("next")

        // Task completion and registry input emission arriving together produce a single request.
        statuses.value = ready.copy(tasks = emptyList())
        advanceTimeBy(5L)
        inputs.emit(Language.JAPANESE)
        advanceTimeBy(16L)
        runCurrent()
        assertThat(requests).hasSize(3)
        assertThat(requests.last()?.status?.tasks).isEmpty()
    }

    @Test
    fun `search readiness ignores download progress ticks but reacts to completion and state flips`() {
        val taskId = UUID.randomUUID()
        fun task(percent: Int) = ImportTask(
            id = taskId,
            name = "dict",
            state = ImportTask.State.DOWNLOADING,
            percent = percent,
            titles = emptyList(),
            error = null,
        )

        val ready10 = InstallationStatus(Language.JAPANESE, emptySet(), true, false, listOf(task(10)), 0)
        val ready20 = ready10.copy(tasks = listOf(task(20)))
        val readyDone = ready10.copy(tasks = emptyList())
        assertThat(sameSearchReadiness(ready10, ready20)).isTrue()
        assertThat(sameSearchReadiness(ready20, readyDone)).isFalse()

        val unready10 = InstallationStatus(Language.JAPANESE, setOf(CatalogCategory.MAIN), true, false, listOf(task(10)), 0)
        val unready50 = unready10.copy(tasks = listOf(task(50)))
        val unreadyFailed = unready10.copy(tasks = emptyList(), failures = 1)
        assertThat(sameSearchReadiness(unready10, unready50)).isTrue()
        assertThat(sameSearchReadiness(unready50, unreadyFailed)).isFalse()
        assertThat(sameSearchReadiness(unready50, readyDone)).isFalse()
    }
}
