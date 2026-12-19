package com.vpr.screenlate.overlay.anki

import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImagePickerDeviceTest {
    @Test
    fun silentPickerLaunchFailuresTryFilesAndReportFailure() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val photoFilter = IntentFilter(MediaStore.ACTION_PICK_IMAGES).apply { addDataType("image/*") }
        val filesFilter = IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("image/*")
        }
        val photo = instrumentation.addMonitor(photoFilter, null, true)
        val files = instrumentation.addMonitor(filesFilter, null, true)
        try {
            val error = withTimeout(15000) {
                runCatching { ImagePickerCoordinator.pickImage(instrumentation.targetContext) }.exceptionOrNull()
            }
            assertThat(error).isInstanceOf(ImagePickerLaunchException::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) assertThat(photo.hits).isEqualTo(1)
            assertThat(files.hits).isEqualTo(1)
        } finally {
            instrumentation.removeMonitor(photo)
            instrumentation.removeMonitor(files)
        }
    }

    @Test
    fun silentHostLaunchFailureAllowsRetryAndBackFromPickerIsCancellation() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        fun shell(command: String): String =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader().use { it.readText() }

        fun resolve(action: String): String? =
            shell("cmd package resolve-activity --brief -a $action -t image/*")
                .lineSequence().lastOrNull { "/" in it }?.trim()?.substringBefore("/")
        val pickerPackage = resolve(MediaStore.ACTION_PICK_IMAGES) ?: resolve(Intent.ACTION_OPEN_DOCUMENT)
        assumeTrue(pickerPackage != null)
        val suppressedLaunch = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) = Unit
        }
        val error = withTimeout(7000) {
            runCatching { ImagePickerCoordinator.pickImage(suppressedLaunch) }.exceptionOrNull()
        }
        assertThat(error).isInstanceOf(ImagePickerLaunchException::class.java)

        val picking = async { ImagePickerCoordinator.pickImage(context) }
        val pickerOpened = withTimeoutOrNull(10000) {
            while (shell("dumpsys activity activities").lineSequence().none {
                    "ResumedActivity" in it && "$pickerPackage/" in it
                }
            ) {
                delay(100)
            }
            true
        }
        assertThat(pickerOpened).isTrue()
        delay(5500)
        assertThat(picking.isActive).isTrue()
        shell("input keyevent KEYCODE_BACK")
        assertThat(withTimeout(5000) { picking.await() }).isNull()
    }
}
