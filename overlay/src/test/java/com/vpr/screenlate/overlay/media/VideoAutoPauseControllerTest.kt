package com.vpr.screenlate.overlay.media

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.overlay.settings.VideoPauseMode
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

    private class FakeAudioFocusRequester(var granted: Boolean = true) : PlatformAudioFocusRequester {
        val requests = mutableListOf<Boolean>()
        var abandonCount = 0
        private var listener: (() -> Unit)? = null

        override fun setFocusLostListener(listener: (() -> Unit)?) {
            this.listener = listener
        }

        override fun request(transient: Boolean): Boolean {
            requests += transient
            return granted
        }

        override fun abandon() {
            abandonCount++
        }

        fun simulateFocusLoss() {
            listener?.invoke()
        }
    }

    private val ownPackage = "com.vpr.screenlate.debug"

    @Test
    fun `media session mode pauses only foreground player and leaves background music playing`() {
        val music = FakeSession(packageName = "com.spotify.music", playing = true)
        val player = FakeSession(packageName = "com.google.android.youtube", playing = true)
        val source = FakeSessionSource(list = listOf(music, player))
        val focus = FakeAudioFocusRequester()
        val controller = VideoAutoPauseController(source, focus)

        val outcome = controller.onPullOutPause(
            foregroundPackage = "com.google.android.youtube",
            ownPackage = ownPackage,
            mode = VideoPauseMode.MEDIA_SESSION,
            autoResumeEnabled = false,
        )

        assertThat(outcome).isEqualTo(PauseOutcome.PAUSED_MEDIA_SESSION)
        assertThat(player.pauseCount).isEqualTo(1)
        assertThat(music.pauseCount).isEqualTo(0)
        assertThat(focus.requests).isEmpty()
    }

    @Test
    fun `media session targets visible PiP player when foreground app has no active player and keeps background music playing`() {
        val music = FakeSession(packageName = "com.spotify.music", playing = true)
        val pipYoutube = FakeSession(packageName = "com.google.android.youtube", playing = true)
        val controller = VideoAutoPauseController(
            FakeSessionSource(list = listOf(music, pipYoutube)),
            FakeAudioFocusRequester(),
        )

        val outcome = controller.onPullOutPause(
            targetPackages = listOf("com.android.chrome", "com.google.android.youtube"),
            ownPackage = ownPackage,
            mode = VideoPauseMode.MEDIA_SESSION,
            autoResumeEnabled = true,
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
            FakeAudioFocusRequester(),
        )

        val outcome = controller.onPullOutPause("com.player", ownPackage, VideoPauseMode.MEDIA_SESSION, true)

        assertThat(outcome).isEqualTo(PauseOutcome.PAUSED_MEDIA_SESSION)
        assertThat(liveStream.pauseCount).isEqualTo(0)
        assertThat(preview.pauseCount).isEqualTo(0)
        assertThat(video.pauseCount).isEqualTo(1)
        assertThat(backup.pauseCount).isEqualTo(0)
    }

    @Test
    fun `autoResume false leaves paused session paused and avoids play on dock`() {
        val player = FakeSession("org.videolan.vlc")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)), FakeAudioFocusRequester())

        controller.onPullOutPause("org.videolan.vlc", ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = false)
        val resumeOutcome = controller.onDock("org.videolan.vlc", autoResumeEnabled = false)

        assertThat(resumeOutcome).isEqualTo(ResumeOutcome.LEFT_PAUSED)
        assertThat(player.playCount).isEqualTo(0)
        assertThat(player.observers).isEmpty()
    }

    @Test
    fun `autoResume true resumes session on dock when still paused and in foreground`() {
        val player = FakeSession("org.videolan.vlc")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)), FakeAudioFocusRequester())

        controller.onPullOutPause("org.videolan.vlc", ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = true)
        val resumeOutcome = controller.onDock("org.videolan.vlc", autoResumeEnabled = true)

        assertThat(resumeOutcome).isEqualTo(ResumeOutcome.RESUMED_MEDIA_SESSION)
        assertThat(player.playCount).isEqualTo(1)
        assertThat(player.observers).isEmpty()
    }

    @Test
    fun `manual user play invalidates pause ownership before dock`() {
        val player = FakeSession("org.videolan.vlc")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)), FakeAudioFocusRequester())

        controller.onPullOutPause("org.videolan.vlc", ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = true)
        player.simulateManualPlay()

        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(controller.onDock("org.videolan.vlc", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.NONE)
        assertThat(player.playCount).isEqualTo(0)
    }

    @Test
    fun `async binder state update before pause takes effect preserves ownership until pause settles`() {
        val player = FakeSession("org.videolan.vlc", autoTransitionOnCommands = false)
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)), FakeAudioFocusRequester())

        controller.onPullOutPause("org.videolan.vlc", ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = true)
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
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)), FakeAudioFocusRequester())

        controller.onPullOutPause("com.player", ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = true)
        controller.onForegroundAppChanged("com.other.app", ownPackage)

        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(controller.onDock("com.other.app", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.NONE)
        assertThat(player.playCount).isEqualTo(0)
    }

    @Test
    fun `own package does not lose ownership when accessibility window stays over player`() {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)), FakeAudioFocusRequester())

        assertThat(controller.onPullOutPause(ownPackage, ownPackage, VideoPauseMode.MEDIA_SESSION, true))
            .isEqualTo(PauseOutcome.SKIPPED_NO_FOREGROUND_TARGET)

        controller.onPullOutPause("com.player", ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = true)
        controller.onForegroundAppChanged(ownPackage, ownPackage)

        assertThat(controller.onDock("com.player", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.RESUMED_MEDIA_SESSION)
        assertThat(player.playCount).isEqualTo(1)
    }

    @Test
    fun `session destroyed clears ownership`() {
        val player = FakeSession("com.player")
        val controller = VideoAutoPauseController(FakeSessionSource(list = listOf(player)), FakeAudioFocusRequester())

        controller.onPullOutPause("com.player", ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = true)
        player.simulateDestroy()

        assertThat(controller.hasActivePauseOwnership).isFalse()
    }

    @Test
    fun `media session or audio focus falls back to audio focus when permission missing or no session`() {
        val noPermSource = FakeSessionSource(permission = false, list = emptyList())
        val focus = FakeAudioFocusRequester()
        val controller = VideoAutoPauseController(noPermSource, focus)

        val pauseOutcome = controller.onPullOutPause(
            foregroundPackage = "com.browser",
            ownPackage = ownPackage,
            mode = VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS,
            autoResumeEnabled = true,
        )
        assertThat(pauseOutcome).isEqualTo(PauseOutcome.PAUSED_AUDIO_FOCUS)
        assertThat(focus.requests).containsExactly(true)

        val dockOutcome = controller.onDock("com.browser", autoResumeEnabled = true)
        assertThat(dockOutcome).isEqualTo(ResumeOutcome.ABANDONED_AUDIO_FOCUS)
        assertThat(focus.abandonCount).isEqualTo(1)
    }

    @Test
    fun `audio focus loss invalidates ownership and dock abandons leaked focus in all edge branches`() {
        val focus = FakeAudioFocusRequester()
        val controller = VideoAutoPauseController(FakeSessionSource(), focus)

        // Focus loss from another app invalidates ownership
        controller.onPullOutPause("com.browser", ownPackage, VideoPauseMode.AUDIO_FOCUS, autoResumeEnabled = true)
        focus.simulateFocusLoss()
        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(controller.onDock("com.browser", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.NONE)

        // Toggling autoResume off while floating still abandons held transient focus
        controller.onPullOutPause("com.browser", ownPackage, VideoPauseMode.AUDIO_FOCUS, autoResumeEnabled = true)
        assertThat(controller.onDock("com.browser", autoResumeEnabled = false)).isEqualTo(ResumeOutcome.LEFT_PAUSED)
        assertThat(focus.abandonCount).isEqualTo(1)

        // Docking in another app abandons focus cleanly while reporting SKIPPED_BACKGROUND
        controller.onPullOutPause("com.browser", ownPackage, VideoPauseMode.AUDIO_FOCUS, autoResumeEnabled = true)
        assertThat(controller.onDock("com.other.app", autoResumeEnabled = true)).isEqualTo(ResumeOutcome.SKIPPED_BACKGROUND)
        assertThat(focus.abandonCount).isEqualTo(2)

        // Pulling out with invalid foreground abandons any leftover held focus
        controller.onPullOutPause("com.browser", ownPackage, VideoPauseMode.AUDIO_FOCUS, autoResumeEnabled = true)
        controller.onPullOutPause(ownPackage, ownPackage, VideoPauseMode.MEDIA_SESSION, autoResumeEnabled = true)
        assertThat(focus.abandonCount).isEqualTo(3)
    }

    @Test
    fun `release cleans observers and held audio focus`() {
        val focus = FakeAudioFocusRequester()
        val controller = VideoAutoPauseController(FakeSessionSource(), focus)

        controller.onPullOutPause("com.browser", ownPackage, VideoPauseMode.AUDIO_FOCUS, autoResumeEnabled = true)
        controller.release()

        assertThat(controller.hasActivePauseOwnership).isFalse()
        assertThat(focus.abandonCount).isEqualTo(1)
    }
}
