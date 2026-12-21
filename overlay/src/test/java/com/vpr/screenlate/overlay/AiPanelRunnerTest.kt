package com.vpr.screenlate.overlay

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiPanelRunnerTest {

    @Test
    fun `immediate cancel during preamble prevents dispatch`() = runTest {
        val runner = AiPanelRunner(this)
        val settingsGate = CompletableDeferred<Unit>()
        var dispatched = false

        runner.run(requestId = 1) { isCurrent ->
            settingsGate.await()
            if (!isCurrent()) return@run
            dispatched = true
        }
        runCurrent()

        runner.cancel(requestId = 1)
        settingsGate.complete(Unit)
        advanceUntilIdle()

        assertThat(dispatched).isFalse()
    }

    @Test
    fun `rapid scenario switch cancels prior preamble and delivers only newer request`() = runTest {
        val runner = AiPanelRunner(this)
        val gate1 = CompletableDeferred<Unit>()
        val gate2 = CompletableDeferred<Unit>()
        val delivered = mutableListOf<Int>()

        runner.run(requestId = 1) { isCurrent ->
            gate1.await()
            if (!isCurrent()) return@run
            delivered += 1
        }
        runCurrent()

        runner.run(requestId = 2) { isCurrent ->
            gate2.await()
            if (!isCurrent()) return@run
            delivered += 2
        }
        runCurrent()

        gate1.complete(Unit)
        gate2.complete(Unit)
        advanceUntilIdle()

        assertThat(delivered).containsExactly(2)
    }

    @Test
    fun `cancelling stale request id does not cancel newer request`() = runTest {
        val runner = AiPanelRunner(this)
        val gate2 = CompletableDeferred<Unit>()
        val delivered = mutableListOf<Int>()

        runner.run(requestId = 1) { _ -> }
        runner.run(requestId = 2) { isCurrent ->
            gate2.await()
            if (!isCurrent()) return@run
            delivered += 2
        }
        runCurrent()

        runner.cancel(requestId = 1)
        gate2.complete(Unit)
        advanceUntilIdle()

        assertThat(delivered).containsExactly(2)
    }
}
