package com.vpr.screenlate.audio

import androidx.work.WorkInfo
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.Language
import java.util.UUID
import org.junit.Test

class OfflineAudioErrorTest {
    @Test
    fun `queue errors map every unified error kind and ignore other languages`() {
        val cases = listOf(
            OfflineAudioQueueError.Kind.INVALID to R.string.audio_pack_invalid,
            OfflineAudioQueueError.Kind.DUPLICATE to R.string.audio_pack_duplicate,
            OfflineAudioQueueError.Kind.FILE to R.string.audio_pack_file_error,
            OfflineAudioQueueError.Kind.DOWNLOAD to R.string.audio_pack_download_error,
            OfflineAudioQueueError.Kind.REMOVE to R.string.audio_pack_remove_error,
        )
        for ((kind, expectedRes) in cases) {
            val err = OfflineAudioQueueError(kind, Language.JAPANESE, id = "e-$kind")
            val resolved = resolveOfflineAudioError(Language.JAPANESE, err, null)
            assertThat(resolved).isNotNull()
            assertThat(resolved!!.messageRes).isEqualTo(expectedRes)
            assertThat(resolved.id).isEqualTo("queue:e-$kind")
            assertThat(resolveOfflineAudioError(Language.ENGLISH, err, null)).isNull()
        }
    }

    @Test
    fun `worker failure codes map cleanly and fallback distinguishes download vs import`() {
        fun failedWork(code: String?, download: Boolean = false): WorkInfo {
            val tags = buildSet {
                add(OfflineAudioWorker.languageTag(Language.JAPANESE))
                if (download) add(OfflineAudioWorker.DOWNLOAD_TAG)
            }
            val output = if (code != null) workDataOf(OfflineAudioWorker.ERROR to code) else androidx.work.Data.EMPTY
            return WorkInfo(
                id = UUID.randomUUID(),
                state = WorkInfo.State.FAILED,
                tags = tags,
                outputData = output,
            )
        }

        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(OfflineAudioWorker.INVALID))?.messageRes)
            .isEqualTo(R.string.audio_pack_invalid)
        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(OfflineAudioWorker.WRONG_LANGUAGE))?.messageRes)
            .isEqualTo(R.string.audio_pack_wrong_language)
        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(OfflineAudioWorker.DUPLICATE))?.messageRes)
            .isEqualTo(R.string.audio_pack_duplicate)
        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(OfflineAudioWorker.NO_SPACE))?.messageRes)
            .isEqualTo(R.string.audio_pack_storage_error)
        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(OfflineAudioWorker.FILE_MISSING))?.messageRes)
            .isEqualTo(R.string.audio_pack_file_error)
        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(OfflineAudioWorker.DOWNLOAD_ERROR))?.messageRes)
            .isEqualTo(R.string.audio_pack_download_error)
        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(null, download = true))?.messageRes)
            .isEqualTo(R.string.audio_pack_download_error)
        assertThat(resolveOfflineAudioError(Language.JAPANESE, null, failedWork(null, download = false))?.messageRes)
            .isEqualTo(R.string.audio_pack_invalid)
    }
}
