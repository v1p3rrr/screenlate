package com.vpr.screenlate.overlay.media

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoPauseWindowCoordinatorTest {

    private class FakeSession(
        override val packageName: String,
    ) : ControlledMediaSession {
        override var isPlaying: Boolean = true
        override var isPaused: Boolean = false
        override val canPause: Boolean = true
        override val canPlay: Boolean = true

        var pauseCount = 0
        var playCount = 0
        private val observers = mutableListOf<MediaSessionObserver>()

        override fun pause() {
            pauseCount++
            isPlaying = false
            isPaused = true
            observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = false, isPaused = true) }
        }

        override fun play() {
            playCount++
            isPlaying = true
            isPaused = false
            observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = true, isPaused = false) }
        }

        override fun registerCallback(observer: MediaSessionObserver) {
            observers += observer
        }

        override fun unregisterCallback(observer: MediaSessionObserver) {
            observers -= observer
        }
    }

    private class FakeSessionSource(
        var list: List<ControlledMediaSession> = emptyList(),
    ) : PlatformMediaSessionSource {
        override fun hasPermission(): Boolean = true
        override fun activeSessions(): List<ControlledMediaSession> = list
    }

    private val ownPackage = "com.vpr.screenlate.debug"

    @Test
    fun `onWindowsChanged does not query visible packages without active pause ownership`() = runTest {
        val controller = VideoAutoPauseController(FakeSessionSource())
        var providerCalls = 0
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = {
                providerCalls++
                listOf("com.player")
            },
            isDocked = { false },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onWindowsChanged(structuralChange = true)
        coordinator.onForegroundApp("com.other")
        advanceUntilIdle()

        assertThat(providerCalls).isEqualTo(0)
    }

    @Test
    fun `non-structural windows change does not query visible packages even with active ownership`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        var providerCalls = 0
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = {
                providerCalls++
                listOf("com.player")
            },
            isDocked = { false },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onPullOutPause()
        assertThat(controller.hasActivePauseOwnership).isTrue()
        assertThat(providerCalls).isEqualTo(1)

        coordinator.onWindowsChanged(structuralChange = false)
        advanceUntilIdle()

        assertThat(providerCalls).isEqualTo(1)
        assertThat(controller.hasActivePauseOwnership).isTrue()
    }

    @Test
    fun `structural windows changes are coalesced and drop ownership when player leaves`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        var visible = listOf("com.player")
        var providerCalls = 0
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = {
                providerCalls++
                visible
            },
            isDocked = { false },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onPullOutPause()
        assertThat(providerCalls).isEqualTo(1)

        visible = listOf("com.other")
        coordinator.onWindowsChanged(structuralChange = true)
        advanceTimeBy(20)
        coordinator.onWindowsChanged(structuralChange = true)
        advanceUntilIdle()

        assertThat(providerCalls).isEqualTo(2)
        assertThat(controller.hasActivePauseOwnership).isFalse()
    }

    @Test
    fun `onDock skips visible packages lookup without ownership or when auto-resume is disabled`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        var providerCalls = 0
        var autoResume = false
        var docked = true
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = {
                providerCalls++
                listOf("com.player")
            },
            isDocked = { docked },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { autoResume },
        )

        coordinator.onDock(resumeVideo = true)
        advanceUntilIdle()
        assertThat(providerCalls).isEqualTo(0)

        docked = false
        coordinator.onPullOutPause()
        assertThat(providerCalls).isEqualTo(1)
        assertThat(controller.hasActivePauseOwnership).isTrue()

        docked = true
        coordinator.onDock(resumeVideo = true)
        advanceUntilIdle()
        assertThat(providerCalls).isEqualTo(1)
        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(player.playCount).isEqualTo(0)
    }

    @Test
    fun `onDock does not resume if bubble is pulled out again before async lookup completes`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        val gate = CompletableDeferred<List<String>>()
        var docked = false
        var callIndex = 0
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = {
                callIndex++
                if (callIndex == 1) listOf("com.player") else gate.await()
            },
            isDocked = { docked },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onPullOutPause()
        assertThat(player.pauseCount).isEqualTo(1)

        docked = true
        coordinator.onDock(resumeVideo = true)
        runCurrent()

        // User pulls the bubble back out before the async visible-packages IPC returns.
        docked = false
        gate.complete(listOf("com.player"))
        advanceUntilIdle()

        assertThat(player.playCount).isEqualTo(0)
        assertThat(controller.hasActivePauseOwnership).isFalse()
    }

    @Test
    fun `onDock with resumeVideo false releases ownership without querying visible packages`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        var providerCalls = 0
        var docked = false
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = {
                providerCalls++
                listOf("com.player")
            },
            isDocked = { docked },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onPullOutPause()
        assertThat(providerCalls).isEqualTo(1)
        assertThat(controller.hasActivePauseOwnership).isTrue()

        docked = true
        coordinator.onDock(resumeVideo = false)
        advanceUntilIdle()

        assertThat(providerCalls).isEqualTo(1)
        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(player.playCount).isEqualTo(0)
    }

    @Test
    fun `onForegroundApp keeps ownership while PiP player remains visible and drops when gone`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        var visible = listOf("com.player")
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = { visible },
            isDocked = { false },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onPullOutPause()
        assertThat(controller.hasActivePauseOwnership).isTrue()

        visible = listOf("com.browser", "com.player")
        coordinator.onForegroundApp("com.browser")
        advanceUntilIdle()
        assertThat(controller.hasActivePauseOwnership).isTrue()

        visible = listOf("com.browser")
        coordinator.onForegroundApp("com.browser")
        advanceUntilIdle()
        assertThat(controller.hasActivePauseOwnership).isFalse()
    }

    @Test
    fun `onPullOutPause cancels stale in-flight visiblePackagesJob and aborts if docked mid-lookup`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        val staleGate = CompletableDeferred<List<String>>()
        val pullOutGate = CompletableDeferred<List<String>>()
        var docked = false
        var call = 0
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = {
                when (++call) {
                    1 -> listOf("com.player")
                    2 -> staleGate.await()
                    else -> pullOutGate.await()
                }
            },
            isDocked = { docked },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onPullOutPause()
        assertThat(controller.hasActivePauseOwnership).isTrue()

        // Start a stale visible-packages lookup that would drop ownership.
        coordinator.onForegroundApp("com.other")
        runCurrent()

        // New pull-out cancels the stale lookup; docking before the new lookup finishes prevents re-pausing.
        val pullOutJob = launch { coordinator.onPullOutPause() }
        runCurrent()
        staleGate.complete(listOf("com.other"))
        docked = true
        pullOutGate.complete(listOf("com.player"))
        pullOutJob.join()
        advanceUntilIdle()

        assertThat(player.pauseCount).isEqualTo(1)
    }

    @Test
    fun `onDock resumes when still docked after async lookup completes`() = runTest {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(listOf(player)))
        var docked = false
        val coordinator = AutoPauseWindowCoordinator(
            videoAutoPause = controller,
            ownPackage = ownPackage,
            scope = this,
            visiblePackagesProvider = { listOf("com.player") },
            isDocked = { docked },
            isAutoPauseEnabled = { true },
            isAutoResumeEnabled = { true },
        )

        coordinator.onPullOutPause()
        assertThat(player.pauseCount).isEqualTo(1)

        docked = true
        coordinator.onDock(resumeVideo = true)
        advanceUntilIdle()

        assertThat(player.playCount).isEqualTo(1)
        assertThat(controller.hasActivePauseOwnership).isFalse()
    }
}
