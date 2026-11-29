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
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.overlay.settings.VideoPauseMode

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
    fun setFocusLostListener(listener: (() -> Unit)?)
    fun request(transient: Boolean): Boolean
    fun abandon()
}

enum class PauseOutcome {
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
    private sealed class PausedOwnership(val targetPackage: String) {
        class Session(
            targetPackage: String,
            val controlled: ControlledMediaSession,
            var observedPause: Boolean,
            var observer: MediaSessionObserver? = null,
        ) : PausedOwnership(targetPackage)

        class AudioFocus(
            targetPackage: String,
            val transientRequest: Boolean,
        ) : PausedOwnership(targetPackage)
    }

    private var ownership: PausedOwnership? = null

    init {
        audioFocus.setFocusLostListener {
            if (ownership is PausedOwnership.AudioFocus) {
                ownership = null
            }
        }
    }

    val hasActivePauseOwnership: Boolean
        get() = ownership != null

    /**
     * Attempts to pause active playback belonging to one of [targetPackages] (focused app first, then visible
     * split-screen or PiP windows) right after pulling out of the dock. Ignores blank or Screenlate's own package.
     */
    fun onPullOutPause(
        targetPackages: List<String>,
        ownPackage: String,
        mode: VideoPauseMode,
        autoResumeEnabled: Boolean,
    ): PauseOutcome {
        clearOwnership(abandonAudioFocus = true)
        val candidates = targetPackages.filter { it.isNotBlank() && it != ownPackage }.distinct()
        if (candidates.isEmpty()) return PauseOutcome.SKIPPED_NO_FOREGROUND_TARGET

        val outcome = when (mode) {
            VideoPauseMode.MEDIA_SESSION -> tryMediaSession(candidates)
            VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS -> {
                val sessionOutcome = tryMediaSession(candidates)
                if (sessionOutcome == PauseOutcome.PAUSED_MEDIA_SESSION) {
                    sessionOutcome
                } else {
                    tryAudioFocus(candidates.first(), autoResumeEnabled)
                }
            }
            VideoPauseMode.AUDIO_FOCUS -> tryAudioFocus(candidates.first(), autoResumeEnabled)
        }
        Log.i(TAG, "onPullOutPause(mode=$mode, targets=$candidates) -> $outcome")
        return outcome
    }

    /** Convenience overload for a single foreground package. */
    fun onPullOutPause(
        foregroundPackage: String?,
        ownPackage: String,
        mode: VideoPauseMode,
        autoResumeEnabled: Boolean,
    ): PauseOutcome = onPullOutPause(
        targetPackages = listOfNotNull(foregroundPackage),
        ownPackage = ownPackage,
        mode = mode,
        autoResumeEnabled = autoResumeEnabled,
    )

    /** Invalidates tracked media-session ownership when [visiblePackages] no longer contains the paused app. */
    fun onVisiblePackagesChanged(visiblePackages: List<String>, ownPackage: String) {
        val current = ownership ?: return
        val visible = visiblePackages.filter { it.isNotBlank() && it != ownPackage }
        if (visible.isEmpty() || current.targetPackage in visible) return
        if (current is PausedOwnership.Session) {
            detachObserver(current)
            ownership = null
        }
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
        return when (current) {
            is PausedOwnership.Session -> {
                detachObserver(current)
                if (!autoResumeEnabled) {
                    return ResumeOutcome.LEFT_PAUSED
                }
                if (current.targetPackage !in visiblePackages) {
                    return ResumeOutcome.SKIPPED_BACKGROUND
                }
                if (!current.controlled.isPaused || !current.controlled.canPlay) {
                    return ResumeOutcome.SKIPPED_USER_CHANGED
                }
                current.controlled.play()
                ResumeOutcome.RESUMED_MEDIA_SESSION
            }
            is PausedOwnership.AudioFocus -> {
                audioFocus.abandon()
                if (!autoResumeEnabled) {
                    return ResumeOutcome.LEFT_PAUSED
                }
                if (current.targetPackage !in visiblePackages) {
                    return ResumeOutcome.SKIPPED_BACKGROUND
                }
                ResumeOutcome.ABANDONED_AUDIO_FOCUS
            }
        }
    }

    /** Convenience overload for a single foreground package. */
    fun onDock(foregroundPackage: String?, autoResumeEnabled: Boolean): ResumeOutcome =
        onDock(listOfNotNull(foregroundPackage), autoResumeEnabled)

    /** Drops callbacks and any held audio focus on service/controller teardown. */
    fun release() {
        clearOwnership(abandonAudioFocus = true)
    }

    private fun tryMediaSession(targetPackages: List<String>): PauseOutcome {
        if (!sessions.hasPermission()) {
            Log.i(TAG, "MediaSession skipped: notification access missing (targets=$targetPackages)")
            return PauseOutcome.NO_PERMISSION
        }
        val active = sessions.activeSessions()
        val summary = active.joinToString("; ") {
            "${it.packageName}(playing=${it.isPlaying},paused=${it.isPaused},canPause=${it.canPause})"
        }
        var candidate: ControlledMediaSession? = null
        var chosenPackage: String? = null
        for (pkg in targetPackages) {
            val match = active.firstOrNull { it.packageName == pkg && it.isPlaying && it.canPause }
            if (match != null) {
                candidate = match
                chosenPackage = pkg
                break
            }
        }
        if (candidate == null || chosenPackage == null) {
            Log.i(TAG, "MediaSession no match for targets=$targetPackages active=[$summary]")
            return PauseOutcome.NO_MATCHING_SESSION
        }

        val entry = PausedOwnership.Session(
            targetPackage = chosenPackage,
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
        Log.i(TAG, "Paused foreground player via MediaSession: $chosenPackage (active=[$summary])")
        return PauseOutcome.PAUSED_MEDIA_SESSION
    }

    private fun tryAudioFocus(targetPackage: String, autoResumeEnabled: Boolean): PauseOutcome {
        val transient = autoResumeEnabled
        if (!audioFocus.request(transient = transient)) {
            Log.d(TAG, "AudioFocus pause request rejected")
            return PauseOutcome.AUDIO_FOCUS_REJECTED
        }
        ownership = PausedOwnership.AudioFocus(targetPackage = targetPackage, transientRequest = transient)
        Log.d(TAG, "Paused player via AudioFocus (transient=$transient)")
        return PauseOutcome.PAUSED_AUDIO_FOCUS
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRequest: AudioFocusRequest? = null
    private var focusLostListener: (() -> Unit)? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            activeRequest = null
            mainHandler.post { focusLostListener?.invoke() }
        }
    }

    override fun setFocusLostListener(listener: (() -> Unit)?) {
        focusLostListener = listener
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
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            val result = am.requestAudioFocus(req)
            Log.i(TAG, "AudioFocus request(transient=$transient, sdk=${Build.VERSION.SDK_INT}) -> result=$result (${focusResultName(result)})")
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                activeRequest = req
                true
            } else {
                false
            }
        } else {
            @Suppress("DEPRECATION")
            val result = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, hint)
            Log.i(TAG, "AudioFocus legacy request(transient=$transient, sdk=${Build.VERSION.SDK_INT}) -> result=$result (${focusResultName(result)})")
            result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun focusResultName(result: Int): String = when (result) {
        AudioManager.AUDIOFOCUS_REQUEST_FAILED -> "FAILED"
        AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "GRANTED"
        AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "DELAYED"
        else -> "UNKNOWN"
    }

    private companion object {
        const val TAG = "VideoAutoPause"
    }

    override fun abandon() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activeRequest?.let { am.abandonAudioFocusRequest(it) }
            activeRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusListener)
        }
    }
}
