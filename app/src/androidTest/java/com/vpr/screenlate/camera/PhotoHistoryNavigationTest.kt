package com.vpr.screenlate.camera

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import android.text.format.DateUtils
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.vpr.screenlate.MainActivity
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.photos.HistoryLimits
import com.vpr.screenlate.core.photos.PhotoHistory
import dagger.hilt.android.EntryPointAccessors
import java.text.DateFormat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30, maxSdkVersion = 36)
class PhotoHistoryNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun goingBackKeepsTheCameraAndReopeningItsPhotoAfterRecreationShowsIt(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName == "com.vpr.screenlate.historycheck" &&
            Build.HARDWARE in listOf("ranchu", "goldfish"))
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)

        val access = EntryPointAccessors.fromApplication(context.applicationContext, PhotoTestAccess::class.java)
        access.profiles().turnOn(Language.JAPANESE, activate = true)
        access.commonPreferences().edit {
            it[LanguageProfiles.FIRST_RUN] = false
            it[booleanPreferencesKey("background_tip_seen")] = true
        }
        val documents = access.documents()
        val history = documents as PhotoHistory // Both interfaces use the same test app's PhotoStore.
        val capture = documents.newCaptureFile()
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            capture.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val photo = documents.replaceCurrent(capture)
        try {
            check(history.save(photo.id, HistoryLimits()))
            val saved = history.entries.first().single { it.id == photo.id }
            val tileLabel = DateUtils.formatSameDayTime(
                saved.createdAt, System.currentTimeMillis(), DateFormat.SHORT, DateFormat.SHORT,
            ).toString()
            val newPhoto = context.getString(R.string.camera_new_photo)
            val historyButton = context.getString(R.string.camera_history)

            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                compose.onNodeWithText(context.getString(R.string.camera_title)).performClick()
                awaitButton(newPhoto)
                compose.onNodeWithContentDescription(newPhoto).performClick()
                awaitButton(historyButton)
                compose.onNodeWithContentDescription(historyButton).performClick()
                val back = context.getString(R.string.action_back)
                awaitButton(back)
                compose.onNodeWithContentDescription(back).performClick()
                awaitButton(historyButton)

                compose.onNodeWithContentDescription(historyButton).performClick()
                awaitButton(tileLabel)
                activity.recreate()
                awaitButton(tileLabel)
                compose.onNodeWithContentDescription(tileLabel).performClick()
                awaitButton(newPhoto)
                compose.onNodeWithContentDescription(newPhoto).assertExists()
            }
        } finally {
            history.remove(setOf(photo.id))
        }
    }

    private fun awaitButton(description: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
