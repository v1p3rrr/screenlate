package com.vpr.screenlate.overlay.media

import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import com.vpr.screenlate.core.common.log.Log

/** Observer registered on a paused [ControlledMediaSession] to detect manual user overrides or session loss. */
interface MediaSessionObserver {
    fun onPlaybackStateChanged(isPlaying: Boolean, isPaused: Boolean)
    fun onSessionDestroyed()
}

/** Abstraction over a platform media session controller for deterministic testing. */
interface ControlledMediaSession {
    val packageName: String
    val isPlaying: Boolean
    val isPaused: Boolean
    val canPause: Boolean
    val canPlay: Boolean

    fun isPlayingAndPausable(): Boolean = isPlaying && canPause
    fun isPausedAndPlayable(): Boolean = isPaused && canPlay

    fun pause()
    fun play()
    fun registerCallback(observer: MediaSessionObserver)
    fun unregisterCallback(observer: MediaSessionObserver)
}

/** Enumerates active platform media sessions ordered by system priority. */
interface PlatformMediaSessionSource {
    fun hasPermission(): Boolean
    fun activeSessions(): List<ControlledMediaSession>
}

/** Outcome reported after attempting to auto-pause a foreground media session on pull-out. */
enum class PauseOutcome {
    SKIPPED_NO_FOREGROUND_TARGET,
    PAUSED_MEDIA_SESSION,
    NO_PERMISSION,
    NO_MATCHING_SESSION,
}

/** Outcome reported on dock return when deciding whether to resume a previously paused session. */
enum class ResumeOutcome {
    NONE,
    LEFT_PAUSED,
    NO_PERMISSION,
    SKIPPED_BACKGROUND,
    SKIPPED_USER_CHANGED,
    RESUMED_MEDIA_SESSION,
}

/**
 * Coordinates foreground player auto-pause via active media sessions when the bubble leaves the dock and conservative
 * auto-resume on dock return. All public calls execute on the Main thread.
 */
class VideoAutoPauseController(
    private val sessions: PlatformMediaSessionSource,
) {
    private class PausedOwnership(
        val targetPackage: String,
        val controlled: ControlledMediaSession,
        var observedPause: Boolean,
        var observer: MediaSessionObserver? = null,
    )

    private var ownership: PausedOwnership? = null

    /** True while Screenlate is holding pause ownership for a foreground player pending dock return. */
    val hasActivePauseOwnership: Boolean
        get() = ownership != null

    /**
     * Attempts to pause active playback belonging to one of [targetPackages] (focused app first, then visible
     * split-screen or PiP windows) right after pulling out of the dock. Ignores blank or Screenlate's own package.
     */
    fun onPullOutPause(
        targetPackages: List<String>,
        ownPackage: String,
    ): PauseOutcome {
        clearOwnership()
        val candidates = targetPackages.filter { it.isNotBlank() && it != ownPackage }.distinct()
        if (candidates.isEmpty()) return PauseOutcome.SKIPPED_NO_FOREGROUND_TARGET
        return tryMediaSession(candidates)
    }

    /** Convenience overload for a single foreground package. */
    fun onPullOutPause(
        foregroundPackage: String?,
        ownPackage: String,
    ): PauseOutcome = onPullOutPause(
        targetPackages = listOfNotNull(foregroundPackage),
        ownPackage = ownPackage,
    )

    /** Invalidates tracked media-session ownership when [visiblePackages] no longer contains the paused app. */
    fun onVisiblePackagesChanged(visiblePackages: List<String>, ownPackage: String) {
        val current = ownership ?: return
        val visible = visiblePackages.filter { it.isNotBlank() && it != ownPackage }
        if (visible.isEmpty() || current.targetPackage in visible) return
        clearOwnership()
    }

    /** Convenience overload for foreground-package changes when window list is unavailable. */
    fun onForegroundAppChanged(newPackage: String, ownPackage: String) {
        if (newPackage.isBlank() || newPackage == ownPackage) return
        onVisiblePackagesChanged(listOf(newPackage), ownPackage)
    }

    /**
     * Called when the bubble docks back. Resumes only if [autoResumeEnabled] is true, the paused app is still visible
     * in [visiblePackages], and Screenlate's pause ownership was not invalidated by manual playback changes.
     */
    fun onDock(visiblePackages: List<String>, autoResumeEnabled: Boolean): ResumeOutcome {
        val current = ownership ?: return ResumeOutcome.NONE
        ownership = null
        detachObserver(current)
        if (!autoResumeEnabled) {
            return ResumeOutcome.LEFT_PAUSED
        }
        if (!sessions.hasPermission()) {
            return ResumeOutcome.NO_PERMISSION
        }
        if (current.targetPackage !in visiblePackages) {
            return ResumeOutcome.SKIPPED_BACKGROUND
        }
        if (!current.observedPause || !current.controlled.isPausedAndPlayable()) {
            return ResumeOutcome.SKIPPED_USER_CHANGED
        }
        current.controlled.play()
        return ResumeOutcome.RESUMED_MEDIA_SESSION
    }

    /** Convenience overload for a single foreground package. */
    fun onDock(foregroundPackage: String?, autoResumeEnabled: Boolean): ResumeOutcome =
        onDock(listOfNotNull(foregroundPackage), autoResumeEnabled)

    /** Drops registered callbacks on service or controller teardown. */
    fun release() {
        clearOwnership()
    }

    private fun tryMediaSession(targetPackages: List<String>): PauseOutcome {
        if (!sessions.hasPermission()) {
            return PauseOutcome.NO_PERMISSION
        }
        val active = sessions.activeSessions()
        var candidate: ControlledMediaSession? = null
        var chosenPackage: String? = null
        for (pkg in targetPackages) {
            val match = active.firstOrNull { it.packageName == pkg && it.isPlayingAndPausable() }
            if (match != null) {
                candidate = match
                chosenPackage = pkg
                break
            }
        }
        if (candidate == null || chosenPackage == null) {
            return PauseOutcome.NO_MATCHING_SESSION
        }

        val entry = PausedOwnership(
            targetPackage = chosenPackage,
            controlled = candidate,
            observedPause = false,
        )
        val observer = object : MediaSessionObserver {
            override fun onPlaybackStateChanged(isPlaying: Boolean, isPaused: Boolean) {
                if (ownership !== entry) return
                if (isPaused) {
                    entry.observedPause = true
                } else if (entry.observedPause || !isPlaying) {
                    detachObserver(entry)
                    ownership = null
                }
            }

            override fun onSessionDestroyed() {
                if (ownership !== entry) return
                detachObserver(entry)
                ownership = null
            }
        }
        entry.observer = observer
        candidate.registerCallback(observer)
        ownership = entry
        candidate.pause()
        if (candidate.isPaused) {
            entry.observedPause = true
        }
        Log.d(TAG, "Paused foreground player via MediaSession")
        return PauseOutcome.PAUSED_MEDIA_SESSION
    }

    private fun detachObserver(entry: PausedOwnership) {
        entry.observer?.let {
            try {
                entry.controlled.unregisterCallback(it)
            } catch (_: RuntimeException) {
                // Controller already disposed.
            }
            entry.observer = null
        }
    }

    private fun clearOwnership() {
        val current = ownership ?: return
        ownership = null
        detachObserver(current)
    }

    companion object {
        private const val TAG = "VideoAutoPause"

        /** Creates a controller backed by the platform [MediaSessionManager]. */
        fun create(context: Context): VideoAutoPauseController =
            VideoAutoPauseController(AndroidMediaSessionSource(context.applicationContext))
    }
}

private class AndroidMediaSessionSource(private val context: Context) : PlatformMediaSessionSource {
    private val manager: MediaSessionManager? = context.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    override fun hasPermission(): Boolean = NotificationAccess.isGranted(context)

    override fun activeSessions(): List<ControlledMediaSession> {
        val msm = manager ?: return emptyList()
        return try {
            msm.getActiveSessions(NotificationAccess.componentName(context))
                .map { AndroidControlledSession(it, handler) }
        } catch (_: SecurityException) {
            emptyList()
        }
    }
}

private class AndroidControlledSession(
    private val controller: MediaController,
    private val handler: Handler,
) : ControlledMediaSession {
    private val registered = mutableMapOf<MediaSessionObserver, MediaController.Callback>()

    override val packageName: String
        get() = controller.packageName

    override val isPlaying: Boolean
        get() = controller.playbackState?.state in PLAYING_STATES

    override val isPaused: Boolean
        get() = controller.playbackState?.state == PlaybackState.STATE_PAUSED

    override val canPause: Boolean
        get() {
            val actions = controller.playbackState?.actions ?: return false
            return (actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
        }

    override val canPlay: Boolean
        get() {
            val actions = controller.playbackState?.actions ?: return false
            return (actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
        }

    override fun isPlayingAndPausable(): Boolean {
        val state = controller.playbackState ?: return false
        return state.state in PLAYING_STATES &&
            (state.actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
    }

    override fun isPausedAndPlayable(): Boolean {
        val state = controller.playbackState ?: return false
        return state.state == PlaybackState.STATE_PAUSED &&
            (state.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
    }

    override fun pause() {
        controller.transportControls.pause()
    }

    override fun play() {
        controller.transportControls.play()
    }

    override fun registerCallback(observer: MediaSessionObserver) {
        if (observer in registered) return
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                val value = state?.state
                observer.onPlaybackStateChanged(
                    isPlaying = value in PLAYING_STATES,
                    isPaused = value == PlaybackState.STATE_PAUSED,
                )
            }

            override fun onSessionDestroyed() {
                observer.onSessionDestroyed()
            }
        }
        registered[observer] = callback
        controller.registerCallback(callback, handler)
    }

    override fun unregisterCallback(observer: MediaSessionObserver) {
        val callback = registered.remove(observer) ?: return
        controller.unregisterCallback(callback)
    }

    private companion object {
        val PLAYING_STATES = setOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING,
        )
    }
}
