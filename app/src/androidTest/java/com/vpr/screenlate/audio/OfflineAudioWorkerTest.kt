package com.vpr.screenlate.audio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineAudioWorkerTest {
    @Test
    fun workManagerRunsTheAudioWorkerAndReturnsItsDownloadError() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<OfflineAudioWorker>()
            .setInputData(workDataOf(OfflineAudioWorker.LANGUAGE to Language.RUSSIAN.code))
            .build()

        manager.enqueue(request).await()
        try {
            // A request without a pack fails before making a network request.
            val result = withTimeout(15_000) {
                manager.getWorkInfoByIdFlow(request.id).filterNotNull().first { it.state.isFinished }
            }
            assertThat(result.state).isEqualTo(WorkInfo.State.FAILED)
            assertThat(result.outputData.getString(OfflineAudioWorker.ERROR))
                .isEqualTo(OfflineAudioWorker.DOWNLOAD_ERROR)
        } finally {
            manager.cancelWorkById(request.id).await()
        }
    }
}
