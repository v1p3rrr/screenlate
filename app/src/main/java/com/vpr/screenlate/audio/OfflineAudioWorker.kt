package com.vpr.screenlate.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.anki.audio.OfflineAudioImport
import com.vpr.screenlate.core.anki.audio.OfflineAudioLanguageException
import com.vpr.screenlate.core.anki.audio.OfflineAudioSpaceException
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.dictionary.api.imports.ResumableDownload
import java.io.File
import okhttp3.OkHttpClient
import kotlinx.serialization.json.Json
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@HiltWorker
class OfflineAudioWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted parameters: WorkerParameters,
    private val collections: OfflineAudioCollections,
    private val httpClient: OkHttpClient,
    private val settings: AppSettingsRepository,
    private val work: OfflineAudioWork,
) : CoroutineWorker(context, parameters) {
    init { work.observeGrants() }

    override suspend fun getForegroundInfo(): ForegroundInfo = notification()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val language = Language.of(inputData.getString(LANGUAGE)) ?: return@withContext Result.failure()
        val uri = inputData.getString(URI)?.toUri()
        try {
            setForeground(notification())
            if (uri != null) {
                importFile(uri, language)
            } else {
                val pack = inputData.getString(PACK)?.let { Json.decodeFromString<CatalogAudioPack>(it) }
                    ?: return@withContext failure(DOWNLOAD_ERROR)
                if (!pack.valid() || pack.language != language || settings.offlineMode.first()) {
                    return@withContext failure(DOWNLOAD_ERROR)
                }
                download(pack)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: OfflineAudioLanguageException) {
            failure(WRONG_LANGUAGE)
        } catch (_: OfflineAudioSpaceException) {
            failure(NO_SPACE)
        } catch (e: IOException) {
            val storageFull = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<ErrnoException>()
                .any { it.errno == OsConstants.ENOSPC || it.errno == OsConstants.EDQUOT }
            failure(when {
                storageFull -> NO_SPACE
                e is FileNotFoundException -> FILE_MISSING
                uri == null -> DOWNLOAD_ERROR
                else -> INVALID
            })
        } catch (_: SecurityException) {
            failure(FILE_MISSING)
        } catch (_: Exception) {
            failure(if (uri == null) DOWNLOAD_ERROR else INVALID)
        }
    }

    private suspend fun importFile(uri: android.net.Uri, language: Language) {
        val resolver = context.contentResolver
        val data = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(cursor::getString)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }
                    ?.let(cursor::getLong)?.takeIf { it > 0 }
                name to size
            }
        val name = data?.first?.takeIf(String::isNotBlank)?.take(120) ?: context.getString(R.string.audio_pack_title)
        collections.install(name, language, inputData.getString(REPLACES), id) { target ->
            resolver.openInputStream(uri)?.use { input ->
                val progress = Progress()
                OfflineAudioImport.write(input, data?.second, language, target, progress::report)
                progress.validating()
            } ?: throw FileNotFoundException()
        }
    }

    private suspend fun download(pack: CatalogAudioPack) {
        val dir = File(context.noBackupFilesDir, "audio-downloads")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create audio downloads directory")
        val partial = File(dir, "${pack.id}.partial")
        val state = File(dir, "${pack.id}.state")
        collections.install(pack.name, pack.language, inputData.getString(REPLACES), id, pack.release) { target ->
            if (dir.usableSpace < pack.bytes - partial.length().coerceAtMost(pack.bytes)) throw OfflineAudioSpaceException()
            val progress = Progress()
            ResumableDownload(httpClient).fetch(pack.archiveUrl, partial, state, pack.sha256, pack.sha256, pack.bytes) { done, _ ->
                if (done > pack.bytes) throw IOException("Audio collection exceeded its declared size")
                if (settings.cachedOfflineMode == true) throw IOException("Offline mode")
                progress.report(done, pack.bytes)
            }
            progress.validating()
            if (!partial.renameTo(target)) throw IOException("Cannot stage audio collection")
            state.delete()
        }
    }

    private inner class Progress {
        private var copied = 0L
        private var total = 0L
        private var last = -PROGRESS_TICK

        fun report(bytes: Long, length: Long?) {
            copied = bytes
            total = length ?: 0L
            if (copied - last >= PROGRESS_TICK) {
                last = copied
                setProgressAsync(workDataOf(COPIED to copied, TOTAL to total))
            }
        }

        suspend fun validating() {
            setProgress(workDataOf(COPIED to copied, TOTAL to total, VALIDATING to true))
        }
    }

    private fun failure(code: String): Result = Result.failure(workDataOf(ERROR to code))

    private fun notification(): ForegroundInfo {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.audio_pack_title), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification: Notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(
                if (inputData.getString(URI) == null) R.string.audio_pack_downloading else R.string.audio_pack_importing,
            ))
            .setOngoing(true)
            .setProgress(0, 0, true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.action_cancel),
                WorkManager.getInstance(context).createCancelPendingIntent(id),
            )
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION, notification)
        }
    }

    companion object {
        const val WORK = "offline-audio-import"
        const val URI = "uri"
        const val PACK = "pack"
        const val DOWNLOAD_TAG = "offline-audio-download"
        const val DOWNLOAD_ERROR = "download"
        const val LANGUAGE = "language"
        const val REPLACES = "replaces"
        const val COPIED = "copied"
        const val TOTAL = "total"
        const val VALIDATING = "validating"
        const val ERROR = "error"
        const val WRONG_LANGUAGE = "language"
        const val NO_SPACE = "space"
        const val FILE_MISSING = "file"
        const val INVALID = "invalid"
        private const val CHANNEL = "offline-audio"
        private const val NOTIFICATION = 33713
        private const val PROGRESS_TICK = 8L * 1024 * 1024
    }
}

internal fun releaseAudioImportPermission(resolver: ContentResolver, uri: String) {
    runCatching { resolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}
