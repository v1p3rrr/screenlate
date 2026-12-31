package com.vpr.screenlate.audio

import androidx.work.Data
import androidx.work.WorkInfo
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineAudioGrantChangesTest {
    @Test
    fun `caller cancellation keeps the grant until the accepted import finishes`() = runTest {
        val enqueuing = CompletableDeferred<Unit>()
        val accept = CompletableDeferred<Unit>()
        var recorded = false
        var accepted = false
        val submit = launch {
            enqueueOfflineAudioImport(
                recordGrant = { recorded = true },
                enqueue = {
                    enqueuing.complete(Unit)
                    accept.await()
                    accepted = true
                },
                rollbackGrant = { recorded = false },
            )
        }
        enqueuing.await()
        submit.cancel()
        runCurrent()
        assertThat(recorded).isTrue()
        assertThat(submit.isCompleted).isFalse()
        accept.complete(Unit)
        submit.join()
        assertThat(accepted).isTrue()
        assertThat(recorded).isTrue()
    }

    @Test
    fun `a failed import enqueue rolls back the grant`() = runTest {
        var recorded = false
        val failure = runCatching {
            enqueueOfflineAudioImport(
                recordGrant = { recorded = true },
                enqueue = { throw IOException("Enqueue failed") },
                rollbackGrant = { recorded = false },
            )
        }
        assertThat(recorded).isFalse()
        assertThat(failure.exceptionOrNull()).isInstanceOf(IOException::class.java)
    }

    private fun job(
        state: WorkInfo.State,
        progress: Int = 0,
        tags: Set<String> = setOf("pack"),
        jobId: UUID = UUID.randomUUID(),
    ) = WorkInfo(jobId, state, tags, progress = Data.Builder().putInt("progress", progress).build())

    @Test
    fun `only job identity state and tags wake grant reconciliation`() = runTest {
        val id = UUID.randomUUID()
        val replacement = UUID.randomUUID()

        val enqueued = job(WorkInfo.State.ENQUEUED, 0, jobId = id)
        val running = job(WorkInfo.State.RUNNING, 0, jobId = id)
        val progress = job(WorkInfo.State.RUNNING, 10, jobId = id)
        val cancelled = job(WorkInfo.State.CANCELLED, 10, jobId = id)
        val retagged = job(WorkInfo.State.CANCELLED, 10, setOf("other"), jobId = id)
        val next = job(WorkInfo.State.ENQUEUED, 0, jobId = replacement)

        val changes = offlineAudioGrantChanges(flowOf(
            emptyList(), listOf(enqueued), listOf(running), listOf(progress), listOf(cancelled),
            listOf(retagged), listOf(retagged, next), listOf(next, retagged), listOf(next),
        )).toList()

        assertThat(changes).hasSize(7)
    }

    @Test
    fun `progress ticks do not re-read jobs and a transient read failure retries without new emissions`() = runTest {
        val id = UUID.randomUUID()
        val work = MutableStateFlow(listOf(job(WorkInfo.State.RUNNING, 0, jobId = id)))
        var reads = 0
        val observer = backgroundScope.launch {
            collectOfflineAudioGrantReconciliation(work, retryDelayMs = 1_000L) {
                reads++
                if (reads == 2) throw IOException("transient db read error")
            }
        }
        runCurrent()
        assertThat(reads).isEqualTo(1)

        // Progress-only updates must not trigger additional reconciliation reads.
        work.value = listOf(job(WorkInfo.State.RUNNING, 25, jobId = id))
        work.value = listOf(job(WorkInfo.State.RUNNING, 50, jobId = id))
        work.value = listOf(job(WorkInfo.State.RUNNING, 75, jobId = id))
        runCurrent()
        assertThat(reads).isEqualTo(1)

        // A state change triggers read #2 which fails; retryWhen must re-run after delay with no new emissions.
        work.value = listOf(job(WorkInfo.State.CANCELLED, 75, jobId = id))
        runCurrent()
        assertThat(reads).isEqualTo(2)

        advanceTimeBy(1_000L)
        runCurrent()
        assertThat(reads).isEqualTo(3)
        observer.cancel()
    }

    @Test
    fun `reconciliation keeps shared URIs and active replacement partials and awaits cancelled worker teardown`() = runTest {
        val oldCancelledId = UUID.randomUUID()
        val activeReplacementId = UUID.randomUUID()
        val otherFailedId = UUID.randomUUID()
        val packA = OfflineAudioWorker.packTag("pack-a")
        val packB = OfflineAudioWorker.packTag("pack-b")

        val oldCancelled = job(WorkInfo.State.CANCELLED, tags = setOf(packA), jobId = oldCancelledId)
        val activeReplacement = job(WorkInfo.State.RUNNING, tags = setOf(packA), jobId = activeReplacementId)
        val otherFailed = job(WorkInfo.State.FAILED, tags = setOf(packB), jobId = otherFailedId)

        val workerTeardown = CompletableDeferred<Unit>()
        val deletedPartials = mutableListOf<String>()
        val releasedUris = mutableListOf<String>()
        var finishedIds: Set<String>? = null

        val task = launch {
            finishedIds = reconcileOfflineAudioGrants(
                currentJobs = listOf(oldCancelled, activeReplacement, otherFailed),
                recordedGrants = mapOf(
                    oldCancelledId.toString() to "content://shared-uri",
                    activeReplacementId.toString() to "content://shared-uri",
                    otherFailedId.toString() to "content://finished-only-uri",
                ),
                awaitRunning = { id -> if (id == otherFailedId) workerTeardown.await() },
                deletePartial = { deletedPartials += it },
                releasePermission = { releasedUris += it },
            )
        }
        runCurrent()
        // Must wait for the failed/cancelled worker to finish tearing down before deleting its partial.
        assertThat(deletedPartials).isEmpty()
        assertThat(releasedUris).isEmpty()

        workerTeardown.complete(Unit)
        task.join()

        // pack-a is still owned by activeReplacement (REPLACE), so only pack-b's partial is deleted.
        assertThat(deletedPartials).containsExactly("pack-b")
        // content://shared-uri is still owned by activeReplacement, so only content://finished-only-uri is released.
        assertThat(releasedUris).containsExactly("content://finished-only-uri")
        assertThat(finishedIds).containsExactly(oldCancelledId.toString(), otherFailedId.toString())
    }
}
