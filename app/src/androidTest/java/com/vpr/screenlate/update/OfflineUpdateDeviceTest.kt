package com.vpr.screenlate.update

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.ui.theme.ScreenlateTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineUpdateDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun availableReleaseCannotBeInstalledWhileOffline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        val settings = UpdateSettingsRepository(store)
        val appSettings = AppSettingsRepository(store)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("""{"tag_name":"v1.3.0"}""".toResponseBody()).build()
        }.build()
        val updates = AppUpdates(
            context = context, client = client, settings = settings, appSettings = appSettings,
            installedCodeProvider = { 10200L }, isCommitted = { false }, notifyConfirmation = { _, _ -> },
            startConfirmActivity = {}, supported = true,
        )
        runBlocking {
            updates.check()
            appSettings.setOfflineMode(true)
        }
        val viewModel = compose.runOnUiThread { UpdateViewModel(updates, settings, appSettings) }
        compose.setContent { ScreenlateTheme { AboutUpdateCard(viewModel, "1.2.0") } }

        compose.onNodeWithText(context.getString(R.string.update_check)).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.update_install)).assertIsNotEnabled()

        runBlocking { appSettings.setOfflineMode(false) }
        compose.onNodeWithText(context.getString(R.string.update_check)).assertIsEnabled()
    }
}
