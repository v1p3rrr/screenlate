package com.vpr.screenlate.overlay.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VideoAutoPauseControllerTest {

    private class FakeSession(
        override val packageName: String,
        playing: Boolean = true,
        paused: Boolean = false,
        override val canPause: Boolean = true,
        override val canPlay: Boolean = true,
        private val autoTransitionOnCommands: Boolean = true,
    ) : ControlledMediaSession {
        override var isPlaying: Boolean = playing
        override var isPaused: Boolean = paused

        var pauseCount = 0
        var playCount = 0
        val observers = mutableListOf<MediaSessionObserver>()

        override fun pause() {
            pauseCount++
            if (autoTransitionOnCommands) {
                isPlaying = false
                isPaused = true
                observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = false, isPaused = true) }
            }
        }

        override fun play() {
            playCount++
            if (autoTransitionOnCommands) {
                isPlaying = true
                isPaused = false
                observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = true, isPaused = false) }
            }
        }

        override fun registerCallback(observer: MediaSessionObserver) {
            observers += observer
        }

        override fun unregisterCallback(observer: MediaSessionObserver) {
            observers -= observer
        }

        fun simulateManualPlay() {
            isPlaying = true
            isPaused = false
            observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = true, isPaused = false) }
        }

        fun simulateDestroy() {
            observers.toList().forEach { it.onSessionDestroyed() }
        }
    }

    private class FakeSessionSource(
        var permission: Boolean = true,
        var list: List<ControlledMediaSession> = emptyList(),
    ) : PlatformMediaSessionSource {
        override fun hasPermission(): Boolean = permission
        override fun activeSessions(): List<ControlledMediaSession> = list
    }

    private val ownPackage = "com.vpr.screenlate.debug"

    @Test
    fun `revoking notification access while the bubble is out prevents auto resume`() {
        val player = FakeSession(packageName = "com.player")
        val source = FakeSessionSource(list = listOf(player))
        val controller = VideoAutoPauseController(source)
        assertThat(controller.onPullOutPause("com.player", ownPackage)).isEqualTo(PauseOutcome.PAUSED_MEDIA_SESSION)

        source.permission = false
        assertThat(controller.onDock("com.player", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.NO_PERMISSION)

        assertThat(player.playCount).isEqualTo(0)
        assertThat(player.observers).isEmpty()
    }

    @Test
    fun `media session pauses only foreground player and leaves background music playing`() {
        val music = FakeSession(packageName = "com.spotify.music", playing = true)
        val player = FakeSession(packageName = "com.google.android.youtube", playing = true)
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(music, player)))

        val outcome = controller.onPullOutPause(
            foregroundPackage = "com.google.android.youtube",
            ownPackage = ownPackage,
        )

        assertThat(outcome).isEqualTo(PauseOutcome.PAUSED_MEDIA_SESSION)
        assertThat(player.pauseCount).isEqualTo(1)
        assertThat(music.pauseCount).isEqualTo(0)
    }

    @Test
    fun `returns NO_PERMISSION when notification access is missing and NO_MATCHING_SESSION otherwise`() {
        val noPerm = VideoAutoPauseController(FakeSessionSource(permission = false))
        assertThat(noPerm.onPullOutPause("com.browser", ownPackage)).isEqualTo(PauseOutcome.NO_PERMISSION)

        val noMatch = VideoAutoPauseController(FakeSessionSource(permission = true, list = emptyList()))
        assertThat(noMatch.onPullOutPause("com.browser", ownPackage)).isEqualTo(PauseOutcome.NO_MATCHING_SESSION)
    }

    @Test
    fun `media session targets visible PiP player when foreground app has no active player and keeps background music playing`() {
        val music = FakeSession(packageName = "com.spotify.music", playing = true)
        val pipYoutube = FakeSession(packageName = "com.google.android.youtube", playing = true)
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(music, pipYoutube)))

        val outcome = controller.onPullOutPause(
            targetPackages = listOf("com.android.chrome", "com.google.android.youtube"),
            ownPackage = ownPackage,
        )

        assertThat(outcome).isEqualTo(PauseOutcome.PAUSED_MEDIA_SESSION)
        assertThat(pipYoutube.pauseCount).isEqualTo(1)
        assertThat(music.pauseCount).isEqualTo(0)

        // Switching the full-screen app behind PiP keeps PiP ownership while PiP stays visible.
        controller.onVisiblePackagesChanged(listOf("com.notes.app", "com.google.android.youtube"), ownPackage)
        assertThat(controller.onDock(listOf("com.notes.app", "com.google.android.youtube"), autoResumeEnabled = true))
            .isEqualTo(ResumeOutcome.RESUMED_MEDIA_SESSION)
        assertThat(pipYoutube.playCount).isEqualTo(1)
    }

    @Test
    fun `media session skips unpausable or paused sessions and picks first active pausable in priority order`() {
        val liveStream = FakeSession(packageName = "com.player", playing = true, canPause = false)
        val preview = FakeSession(packageName = "com.player", playing = false, paused = true)
        val video = FakeSession(packageName = "com.player", playing = true, canPause = true)
        val backup = FakeSession(packageName = "com.player", playing = true, canPause = true)
        val controller = VideoAutoPauseController(
            FakeSessionSource(list = listOf(liveStream, preview, video, backup)),
        )

        val outcome = controller.onPullOutPause("com.player", ownPackage)

        assertThat(outcome).isEqualTo(PauseOutcome.PAUSED_MEDIA_SESSION)
        assertThat(liveStream.pauseCount).isEqualTo(0)
        assertThat(preview.pauseCount).isEqualTo(0)
        assertThat(video.pauseCount).isEqualTo(1)
        assertThat(backup.pauseCount).isEqualTo(0)
    }

    @Test
    fun `autoResume false leaves paused session paused and avoids play on dock`() {
        val player = FakeSession("org.videolan.vlc")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))

        controller.onPullOutPause("org.videolan.vlc", ownPackage)
        val resumeOutcome = controller.onDock("org.videolan.vlc", autoResumeEnabled = false)

        assertThat(resumeOutcome).isEqualTo(ResumeOutcome.LEFT_PAUSED)
        assertThat(player.playCount).isEqualTo(0)
        assertThat(player.observers).isEmpty()
    }

    @Test
    fun `autoResume true resumes session on dock when still paused and in foreground`() {
        val player = FakeSession("org.videolan.vlc")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))

        controller.onPullOutPause("org.videolan.vlc", ownPackage)
        val resumeOutcome = controller.onDock("org.videolan.vlc", autoResumeEnabled = true)

        assertThat(resumeOutcome).isEqualTo(ResumeOutcome.RESUMED_MEDIA_SESSION)
        assertThat(player.playCount).isEqualTo(1)
        assertThat(player.observers).isEmpty()
    }

    @Test
    fun `manual user play invalidates pause ownership before dock`() {
        val player = FakeSession("org.videolan.vlc")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))

        controller.onPullOutPause("org.videolan.vlc", ownPackage)
        player.simulateManualPlay()

        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(controller.onDock("org.videolan.vlc", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.NONE)
        assertThat(player.playCount).isEqualTo(0)
    }

    @Test
    fun `leaving the paused state invalidates ownership even if the player pauses again before dock`() {
        val player = FakeSession("org.videolan.vlc")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))
        controller.onPullOutPause("org.videolan.vlc", ownPackage)

        player.isPaused = false
        player.observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = false, isPaused = false) }
        player.isPaused = true
        player.observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = false, isPaused = true) }

        assertThat(controller.onDock("org.videolan.vlc", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.NONE)
        assertThat(player.playCount).isEqualTo(0)
    }

    @Test
    fun `async binder state update before pause takes effect preserves ownership until pause settles`() {
        val player = FakeSession("org.videolan.vlc", autoTransitionOnCommands = false)
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))

        controller.onPullOutPause("org.videolan.vlc", ownPackage)
        player.observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = true, isPaused = false) }
        assertThat(controller.hasActivePauseOwnership).isTrue()

        player.isPlaying = false
        player.isPaused = true
        player.observers.toList().forEach { it.onPlaybackStateChanged(isPlaying = false, isPaused = true) }
        assertThat(controller.hasActivePauseOwnership).isTrue()

        player.simulateManualPlay()
        assertThat(controller.hasActivePauseOwnership).isFalse()
    }

    @Test
    fun `switching to another app prevents resuming video in the background`() {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))

        controller.onPullOutPause("com.player", ownPackage)
        controller.onForegroundAppChanged("com.other.app", ownPackage)

        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(controller.onDock("com.other.app", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.NONE)
        assertThat(player.playCount).isEqualTo(0)
    }

    @Test
    fun `own package does not lose ownership when accessibility window stays over player`() {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))

        assertThat(controller.onPullOutPause(ownPackage, ownPackage))
            .isEqualTo(PauseOutcome.SKIPPED_NO_FOREGROUND_TARGET)

        controller.onPullOutPause("com.player", ownPackage)
        controller.onForegroundAppChanged(ownPackage, ownPackage)

        assertThat(controller.onDock("com.player", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.RESUMED_MEDIA_SESSION)
        assertThat(player.playCount).isEqualTo(1)
    }

    @Test
    fun `session destroyed and release both clear observers and ownership`() {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)))

        controller.onPullOutPause("com.player", ownPackage)
        player.simulateDestroy()
        assertThat(controller.hasActivePauseOwnership).isFalse()

        controller.onPullOutPause("com.player", ownPackage)
        controller.release()
        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(player.observers).isEmpty()
    }
}
