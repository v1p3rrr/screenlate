package com.vpr.screenlate.overlay.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Gates and coalesces off-main visible-window package lookups for [VideoAutoPauseController].
 *
 * All public methods run on the Main thread; [visiblePackagesProvider] may suspend on a background dispatcher.
 */
internal class AutoPauseWindowCoordinator(
    private val videoAutoPause: VideoAutoPauseController,
    private val ownPackage: String,
    private val scope: CoroutineScope,
    private val visiblePackagesProvider: suspend (fallback: String?) -> List<String>,
    private val isDocked: () -> Boolean,
    private val isAutoPauseEnabled: () -> Boolean,
    private val isAutoResumeEnabled: () -> Boolean,
    private val debounceMs: Long = VISIBLE_PACKAGES_DEBOUNCE_MS,
) {
    private var visiblePackagesJob: Job? = null
    private var dockResumeJob: Job? = null

    fun onWindowsChanged(structuralChange: Boolean) {
        if (!structuralChange || !videoAutoPause.hasActivePauseOwnership) return
        visiblePackagesJob?.cancel()
        visiblePackagesJob = scope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            if (!videoAutoPause.hasActivePauseOwnership) return@launch
            val visible = visiblePackagesProvider(null)
            if (videoAutoPause.hasActivePauseOwnership) {
                videoAutoPause.onVisiblePackagesChanged(visible, ownPackage)
            }
        }
    }

    fun onForegroundApp(packageName: String) {
        if (!videoAutoPause.hasActivePauseOwnership) return
        visiblePackagesJob?.cancel()
        visiblePackagesJob = scope.launch {
            val visible = visiblePackagesProvider(packageName)
            if (videoAutoPause.hasActivePauseOwnership) {
                videoAutoPause.onVisiblePackagesChanged(visible, ownPackage)
            }
        }
    }

    suspend fun onPullOutPause() {
        if (!isAutoPauseEnabled()) return
        visiblePackagesJob?.cancel()
        visiblePackagesJob = null
        dockResumeJob?.cancel()
        dockResumeJob = null
        val targetPackages = visiblePackagesProvider(null)
        if (isDocked() || !isAutoPauseEnabled()) return
        videoAutoPause.onPullOutPause(
            targetPackages = targetPackages,
            ownPackage = ownPackage,
        )
    }

    fun onDock(resumeVideo: Boolean) {
        visiblePackagesJob?.cancel()
        visiblePackagesJob = null
        dockResumeJob?.cancel()
        dockResumeJob = null
        if (!videoAutoPause.hasActivePauseOwnership) return
        if (resumeVideo && isAutoResumeEnabled()) {
            dockResumeJob = scope.launch {
                val visible = visiblePackagesProvider(null)
                if (!isDocked()) {
                    videoAutoPause.release()
                    return@launch
                }
                videoAutoPause.onDock(visible, autoResumeEnabled = isAutoResumeEnabled())
            }
        } else {
            videoAutoPause.release()
        }
    }

    fun release() {
        visiblePackagesJob?.cancel()
        visiblePackagesJob = null
        dockResumeJob?.cancel()
        dockResumeJob = null
        videoAutoPause.release()
    }

    companion object {
        const val VISIBLE_PACKAGES_DEBOUNCE_MS = 50L
    }
}
