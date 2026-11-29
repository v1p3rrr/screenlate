package com.vpr.screenlate.overlay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.vpr.screenlate.overlay.settings.VideoPauseMode

/** Observer registered on a paused [ControlledMediaSession] to detect manual user overrides or session loss. */
interface MediaSessionObserver {
    fun onPlaybackStateChanged(isPlaying: Boolean, isPaused: Boolean)
    fun onSessionDestroyed()
}

/** Abstraction over a platform media session controller for deterministic testing. */
interface ControlledMediaSession {
    val packageName: String
    val tokenKey: Any
    val isPlaying: Boolean
    val isPaused: Boolean
    val canPause: Boolean
    val canPlay: Boolean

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

/** Requests and abandons transient or permanent audio focus to pause background/foreground players. */
interface PlatformAudioFocusRequester {
    fun request(transient: Boolean): Boolean
    fun abandon()
}

enum class PauseOutcome {
    SKIPPED_DISABLED,
    SKIPPED_NO_FOREGROUND_TARGET,
    PAUSED_MEDIA_SESSION,
    PAUSED_AUDIO_FOCUS,
    NO_PERMISSION,
    NO_MATCHING_SESSION,
    AUDIO_FOCUS_REJECTED,
}

enum class ResumeOutcome {
    NONE,
    LEFT_PAUSED,
    SKIPPED_BACKGROUND,
    SKIPPED_USER_CHANGED,
    RESUMED_MEDIA_SESSION,
    ABANDONED_AUDIO_FOCUS,
}

/**
 * Coordinates experimental auto-pause when the bubble leaves the dock and conservative auto-resume on dock return.
 * All public calls execute on the Main thread.
 */
class VideoAutoPauseController(
    private val sessions: PlatformMediaSessionSource,
    private val audioFocus: PlatformAudioFocusRequester,
) {
    private sealed class PausedOwnership(val foregroundPackage: String) {
        class Session(
            foregroundPackage: String,
            val controlled: ControlledMediaSession,
            var observedPause: Boolean,
            var observer: MediaSessionObserver? = null,
        ) : PausedOwnership(foregroundPackage)

        class AudioFocus(
            foregroundPackage: String,
            val transientRequest: Boolean,
        ) : PausedOwnership(foregroundPackage)
    }

    private var ownership: PausedOwnership? = null

    val hasActivePauseOwnership: Boolean
        get() = ownership != null

    /**
     * Attempts to pause playback belonging to [foregroundPackage] right after pulling out of the dock.
     * Ignores empty or Screenlate's own package.
     */
    fun onPullOutPause(
        foregroundPackage: String?,
        ownPackage: String,
        mode: VideoPauseMode,
        autoResumeEnabled: Boolean,
    ): PauseOutcome {
        clearOwnership(abandonAudioFocus = false)
        val targetPackage = foregroundPackage?.takeIf { it.isNotBlank() && it != ownPackage }
            ?: return PauseOutcome.SKIPPED_NO_FOREGROUND_TARGET

        return when (mode) {
            VideoPauseMode.MEDIA_SESSION -> tryMediaSession(targetPackage)
            VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS -> {
                val outcome = tryMediaSession(targetPackage)
                if (outcome == PauseOutcome.PAUSED_MEDIA_SESSION) {
                    outcome
                } else {
                    tryAudioFocus(targetPackage, autoResumeEnabled)
                }
            }
            VideoPauseMode.AUDIO_FOCUS -> tryAudioFocus(targetPackage, autoResumeEnabled)
        }
    }

    /** Invalidates tracked media-session ownership if another app moves into the foreground. */
    fun onForegroundAppChanged(newPackage: String, ownPackage: String) {
        val current = ownership ?: return
        if (newPackage.isBlank() || newPackage == ownPackage || newPackage == current.foregroundPackage) return
        // Do not abandon transient focus while in another app to avoid resuming the old player in the background;
        // release() or next pull-out cleans up focus safely.
        clearSessionObserverOnly()
        if (current is PausedOwnership.Session) {
            ownership = null
        }
    }

    /**
     * Called when the bubble docks back. Resumes only if [autoResumeEnabled] is true, the paused app is still in
     * the foreground, and Screenlate's pause ownership was not invalidated by manual playback changes.
     */
    fun onDock(foregroundPackage: String?, autoResumeEnabled: Boolean): ResumeOutcome {
        val current = ownership ?: return ResumeOutcome.NONE
        ownership = null
        return when (current) {
            is PausedOwnership.Session -> {
                detachObserver(current)
                if (!autoResumeEnabled) {
                    return ResumeOutcome.LEFT_PAUSED
                }
                if (foregroundPackage != current.foregroundPackage) {
                    return ResumeOutcome.SKIPPED_BACKGROUND
                }
                if (!current.controlled.isPaused || !current.controlled.canPlay) {
                    return ResumeOutcome.SKIPPED_USER_CHANGED
                }
                current.controlled.play()
                ResumeOutcome.RESUMED_MEDIA_SESSION
            }
            is PausedOwnership.AudioFocus -> {
                if (!autoResumeEnabled) {
                    // Permanent GAIN was requested when autoResume was off, so abandoning cleans state without
                    // signaling players to auto-resume.
                    if (!current.transientRequest) {
                        audioFocus.abandon()
                    }
                    return ResumeOutcome.LEFT_PAUSED
                }
                if (foregroundPackage != current.foregroundPackage) {
                    return ResumeOutcome.SKIPPED_BACKGROUND
                }
                audioFocus.abandon()
                ResumeOutcome.ABANDONED_AUDIO_FOCUS
            }
        }
    }

    /** Drops callbacks and any held audio focus on service/controller teardown. */
    fun release() {
        clearOwnership(abandonAudioFocus = true)
    }

    private fun tryMediaSession(targetPackage: String): PauseOutcome {
        if (!sessions.hasPermission()) {
            return PauseOutcome.NO_PERMISSION
        }
        val candidate = sessions.activeSessions()
            .firstOrNull { it.packageName == targetPackage && it.isPlaying && it.canPause }
            ?: return PauseOutcome.NO_MATCHING_SESSION

        val entry = PausedOwnership.Session(
            foregroundPackage = targetPackage,
            controlled = candidate,
            observedPause = candidate.isPaused,
        )
        val observer = object : MediaSessionObserver {
            override fun onPlaybackStateChanged(isPlaying: Boolean, isPaused: Boolean) {
                if (ownership !== entry) return
                if (isPaused) {
                    entry.observedPause = true
                } else if (isPlaying && entry.observedPause) {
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

    private fun tryAudioFocus(targetPackage: String, autoResumeEnabled: Boolean): PauseOutcome {
        val transient = autoResumeEnabled
        if (!audioFocus.request(transient = transient)) {
            Log.d(TAG, "AudioFocus pause request rejected")
            return PauseOutcome.AUDIO_FOCUS_REJECTED
        }
        ownership = PausedOwnership.AudioFocus(foregroundPackage = targetPackage, transientRequest = transient)
        Log.d(TAG, "Paused player via AudioFocus (transient=$transient)")
        return PauseOutcome.PAUSED_AUDIO_FOCUS
    }

    private fun clearSessionObserverOnly() {
        val current = ownership as? PausedOwnership.Session ?: return
        detachObserver(current)
    }

    private fun detachObserver(entry: PausedOwnership.Session) {
        entry.observer?.let {
            try {
                entry.controlled.unregisterCallback(it)
            } catch (_: RuntimeException) {
                // Controller already disposed.
            }
            entry.observer = null
        }
    }

    private fun clearOwnership(abandonAudioFocus: Boolean) {
        val current = ownership ?: return
        ownership = null
        when (current) {
            is PausedOwnership.Session -> detachObserver(current)
            is PausedOwnership.AudioFocus -> if (abandonAudioFocus) audioFocus.abandon()
        }
    }

    companion object {
        private const val TAG = "VideoAutoPause"

        fun create(context: Context): VideoAutoPauseController {
            val appContext = context.applicationContext
            return VideoAutoPauseController(
                sessions = AndroidMediaSessionSource(appContext),
                audioFocus = AndroidAudioFocusRequester(appContext),
            )
        }
    }
}

private class AndroidMediaSessionSource(private val context: Context) : PlatformMediaSessionSource {
    private val manager: MediaSessionManager? = context.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    override fun hasPermission(): Boolean = NotificationAccess.isGranted(context)

    override fun activeSessions(): List<ControlledMediaSession> {
        val msm = manager ?: return emptyList()
        if (!hasPermission()) return emptyList()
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

    override val tokenKey: Any
        get() = controller.sessionToken

    override val isPlaying: Boolean
        get() = controller.playbackState?.state in PLAYING_STATES

    override val isPaused: Boolean
        get() = controller.playbackState?.state in PAUSED_STATES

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
                    isPaused = value in PAUSED_STATES,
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
        val PAUSED_STATES = setOf(
            PlaybackState.STATE_PAUSED,
            PlaybackState.STATE_STOPPED,
        )
    }
}

private class AndroidAudioFocusRequester(context: Context) : PlatformAudioFocusRequester {
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var activeRequest: AudioFocusRequest? = null
    private val legacyListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            activeRequest = null
        }
    }

    override fun request(transient: Boolean): Boolean {
        val am = audioManager ?: return false
        abandon()
        val hint = if (transient) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(hint)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(legacyListener)
                .build()
            val result = am.requestAudioFocus(req)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                activeRequest = req
                true
            } else {
                false
            }
        } else {
            @Suppress("DEPRECATION")
            val result = am.requestAudioFocus(legacyListener, AudioManager.STREAM_MUSIC, hint)
            result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    override fun abandon() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activeRequest?.let { am.abandonAudioFocusRequest(it) }
            activeRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(legacyListener)
        }
    }
}
