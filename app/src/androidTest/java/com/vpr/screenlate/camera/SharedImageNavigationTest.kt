package com.vpr.screenlate.camera

import android.Manifest
import android.content.ClipData
import android.os.Build
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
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
import com.vpr.screenlate.overlay.OverlayIntents
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30, maxSdkVersion = 36)
class SharedImageNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun sharedImageRevealsCameraFromTheRestoredHistoryStack(): Unit = runBlocking {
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
        val history = context.getString(R.string.camera_history)
        val cameraTab = hasText(context.getString(R.string.camera_title)) and isNotSelected()
        val settingsTab = hasText(context.getString(R.string.settings_title)) and isNotSelected()

        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            compose.onNode(cameraTab).performClick()
            awaitCamera(history)
            compose.onNodeWithContentDescription(history).performClick()
            compose.onNodeWithText(history).assertExists()
            compose.onNode(settingsTab).performClick()
            compose.onNode(cameraTab).performClick()
            compose.onNodeWithText(history).assertExists()
            compose.onNode(settingsTab).performClick()
            compose.onNodeWithText(history).assertDoesNotExist()

            activity.onActivity {
                OverlayIntents.openScreen(it, ShareImageActivity.OPEN_SHARED_IMAGE) {
                    // The handoff opens Camera even when the source image is no longer available.
                    clipData = ClipData.newRawUri("test image", "content://screenlate-navigation-test.invalid/image".toUri())
                }
            }

            awaitCamera(history)
            compose.onNodeWithText(history).assertDoesNotExist()
        }
    }

    private fun awaitCamera(history: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(history).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
