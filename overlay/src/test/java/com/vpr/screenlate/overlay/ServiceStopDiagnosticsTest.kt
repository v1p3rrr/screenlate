package com.vpr.screenlate.overlay

import android.view.accessibility.AccessibilityWindowInfo
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ServiceStopDiagnosticsTest {

    private val diagnostics = ServiceStopDiagnostics(
        ownPackage = "com.vpr.screenlate",
        isSystemPackage = { it.startsWith("com.android.") || it.startsWith("com.coloros.") },
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `package misses stay anonymous until classified and the cache is bounded`() = runTest {
        val queried = mutableListOf<String>()
        val packages = DiagnosticPackages(backgroundScope, classify = { name ->
            queried += name
            name.startsWith("com.android.")
        }, cacheLimit = 2)
        val system = "com.android.systemui"
        val reader = "org.example.reader"
        val settings = "com.android.settings"

        assertThat(packages.isSystem(system)).isFalse()
        assertThat(packages.isSystem(system)).isFalse()
        assertThat(queried).isEmpty()
        runCurrent()
        assertThat(packages.isSystem(system)).isTrue()
        assertThat(queried).containsExactly(system)

        assertThat(packages.isSystem(reader)).isFalse()
        assertThat(packages.isSystem(settings)).isFalse()
        runCurrent()
        assertThat(packages.isSystem(reader)).isFalse()
        assertThat(packages.isSystem(settings)).isTrue()
        assertThat(packages.isSystem(system)).isFalse()
        runCurrent()
        assertThat(queried).containsExactly(system, reader, settings, system).inOrder()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `classifier failure keeps package anonymous without crashing and retries later`() = runTest {
        var attempts = 0
        val packages = DiagnosticPackages(backgroundScope, classify = {
            attempts++
            if (attempts == 1) throw RuntimeException("PackageManager died")
            true
        })
        val pkg = "com.android.systemui"

        assertThat(packages.isSystem(pkg)).isFalse()
        runCurrent()
        assertThat(attempts).isEqualTo(1)
        // Failed classification is not cached, so a later event can retry and succeed.
        assertThat(packages.isSystem(pkg)).isFalse()
        runCurrent()
        assertThat(packages.isSystem(pkg)).isTrue()
        assertThat(attempts).isEqualTo(2)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `cached classification expires after TTL on package update`() = runTest {
        var now = 0L
        var isSystemApp = false
        val packages = DiagnosticPackages(backgroundScope, classify = { isSystemApp }, ttlMs = 1_000L, clock = { now })
        val pkg = "com.example.updated"

        assertThat(packages.isSystem(pkg)).isFalse()
        runCurrent()
        assertThat(packages.isSystem(pkg)).isFalse()

        isSystemApp = true
        now = 999L
        assertThat(packages.isSystem(pkg)).isFalse()
        now = 1_000L
        assertThat(packages.isSystem(pkg)).isFalse()
        runCurrent()
        assertThat(packages.isSystem(pkg)).isTrue()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `cancelling service scope during classification burst cleans up without errors`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val serviceScope = CoroutineScope(coroutineContext + SupervisorJob())
        val packages = DiagnosticPackages(serviceScope, classify = {
            gate.await()
            true
        })
        repeat(20) { index ->
            assertThat(packages.isSystem("com.android.pkg$index")).isFalse()
        }
        serviceScope.cancel()
        gate.complete(Unit)
        runCurrent()
    }

    @Test
    fun `reports the enabled list, the last touch and scan, and the recent window events`() {
        diagnostics.scanStarted(1_000)
        diagnostics.windowStateChanged(1_500, "com.coloros.safecenter", "com.coloros.safecenter.Dialog")
        diagnostics.windowAdded(1_600, id = 7, type = AccessibilityWindowInfo.TYPE_SYSTEM, packageName = "com.android.systemui")
        diagnostics.bubbleTouchEnded(2_000)
        diagnostics.windowRemoved(2_500, id = 7)

        assertThat(diagnostics.report(now = 3_200, stillEnabled = false)).isEqualTo(
            "Service stopped; on the enabled list: no; bubble touch ended: 1200 ms ago; scan started: 2200 ms ago; " +
                "window events in the last 10 s:" +
                "\n  -1700 ms front: com.coloros.safecenter (com.coloros.safecenter.Dialog)" +
                "\n  -1600 ms added: system window of com.android.systemui" +
                "\n  -700 ms removed: system window of com.android.systemui",
        )
    }

    @Test
    fun `names only system packages and Screenlate`() {
        diagnostics.windowStateChanged(100, "org.example.reader", "org.example.reader.BookActivity")
        diagnostics.windowAdded(200, id = 3, type = AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, packageName = "com.vpr.screenlate")

        val report = diagnostics.report(now = 300, stillEnabled = true)
        assertThat(report).doesNotContain("org.example")
        assertThat(report).contains("front: an app")
        assertThat(report).contains("added: accessibility overlay window of Screenlate")
        assertThat(report).contains("on the enabled list: yes")
    }

    @Test
    fun `forgets events older than ten seconds`() {
        diagnostics.windowStateChanged(1_000, "com.android.systemui", null)
        diagnostics.windowStateChanged(20_000, "com.android.settings", null)

        val report = diagnostics.report(now = 21_000, stillEnabled = false)
        assertThat(report).doesNotContain("systemui")
        assertThat(report).contains("-1000 ms front: com.android.settings")
        assertThat(report).contains("bubble touch ended: never")
    }

    @Test
    fun `says so when no window changed`() {
        assertThat(diagnostics.report(now = 5_000, stillEnabled = true)).endsWith("; no window events in the last 10 s")
    }

    @Test
    fun `takes hidden packages of the system and phone makers for system ones`() {
        assertThat(hasSystemPackagePrefix("android")).isTrue()
        assertThat(hasSystemPackagePrefix("com.google.android.apps.nexuslauncher")).isTrue()
        assertThat(hasSystemPackagePrefix("com.oplus.safecenter")).isTrue()
        assertThat(hasSystemPackagePrefix("com.coloros.securitypermission")).isTrue()
        assertThat(hasSystemPackagePrefix("org.example.reader")).isFalse()
        assertThat(hasSystemPackagePrefix("com.androidx.example")).isFalse()
        assertThat(hasSystemPackagePrefix("android.example")).isFalse()
    }
}
