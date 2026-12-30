package com.vpr.screenlate.ai

import android.content.ContextWrapper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.R
import com.vpr.screenlate.backup.BackupPreferences
import com.vpr.screenlate.backup.BackupSection
import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.ai.AiAvailability
import com.vpr.screenlate.core.ai.AiBuiltInPrompts
import com.vpr.screenlate.core.ai.AiConnectionTestResult
import com.vpr.screenlate.core.ai.AiExternalApp
import com.vpr.screenlate.core.ai.AiExternalDeliveryMode
import com.vpr.screenlate.core.ai.AiProfile
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.core.ai.AiWireFormat
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.core.ai.KeystoreAiSecretStore
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.translate.SentenceTranslator
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.translate.TranslationSettingsViewModel
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.settings.PopupAppearanceRepository
import com.vpr.screenlate.overlay.translate.PopupTranslationSession
import com.vpr.screenlate.overlay.translate.SentenceTranslation
import com.vpr.screenlate.settings.EInkSizes
import com.vpr.screenlate.settings.SettingsReset
import com.vpr.screenlate.settings.SettingsSection
import com.vpr.screenlate.settings.TipsScreen
import com.vpr.screenlate.ui.theme.ScreenlateTheme
import com.vpr.screenlate.ui.verifyCredentialFieldKeyboard
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator verification for AI settings, scenario editor, connection testing, translation/Anki
 * toggles, backup/restore secret exclusion, and AI reset (AI02, AI03, AI04, AI05, AI06, AI10, AI12).
 */
@RunWith(AndroidJUnit4::class)
class AiSettingsDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolatedContext: ContextWrapper
    private lateinit var scope: CoroutineScope
    private lateinit var server: LoopbackMockServer

    @Before
    fun setUp() {
        root = File(baseContext.cacheDir, "ai-device-${UUID.randomUUID()}").apply { mkdirs() }
        isolatedContext = object : ContextWrapper(baseContext) {
            override fun getNoBackupFilesDir(): File = File(root, "no-backup").apply { mkdirs() }
        }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        server = LoopbackMockServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
        scope.cancel()
        root.deleteRecursively()
    }

    @Test
    fun ai02_ai03_connectionTestOpenAiAnthropicKeylessLanAndCleartextWarning() {
        val prefs = PreferenceDataStoreFactory.create(scope = scope) { File(root, "s1.preferences_pb") }
        val appSettings = AppSettingsRepository(prefs)
        val aiSettings = AiSettingsRepository(prefs)
        val secrets = KeystoreAiSecretStore(isolatedContext)
        val aiService = AiService(
            settingsRepository = aiSettings,
            secretStore = secrets,
            isOffline = AiService.offlineCheck(appSettings),
            baseOkHttpClient = OkHttpClient(),
            isLocalNetworkPermissionMissing = { false },
        )
        val reset = SettingsReset(
            isolatedContext,
            prefs,
            EInkSizes(appSettings, OverlaySettingsRepository(prefs), PopupAppearanceRepository(prefs)),
            AudioSettingsRepository(prefs, OfflineAudioCollections(isolatedContext)),
            secrets,
            aiService,
        )
        val viewModel = AiSettingsViewModel(
            aiSettings,
            secrets,
            aiService,
            appSettings,
            reset,
            TranslationSettingsRepository(prefs),
        )

        // AI02 + AI03: Test keyless LAN OpenAI and keyed Anthropic against local loopback server
        runBlocking {
            val openAiProfile = AiProfile(
                id = "lan-openai",
                name = "Local LAN",
                wireFormat = AiWireFormat.OPENAI_COMPAT,
                baseUrl = "http://127.0.0.1:${server.port}/v1",
                modelId = "local-model",
            )
            val openAiTest = aiService.testConnection(openAiProfile, apiKey = "")
            assertThat(openAiTest).isInstanceOf(AiConnectionTestResult.Success::class.java)
            assertThat(server.lastAuthHeader).isNull()

            val anthropicProfile = AiProfile(
                id = "mock-anthropic",
                name = "Anthropic Mock",
                wireFormat = AiWireFormat.ANTHROPIC,
                baseUrl = "http://127.0.0.1:${server.port}",
                modelId = "claude-haiku-4-5",
            )
            val anthropicTest = aiService.testConnection(anthropicProfile, apiKey = "sk-ant-test-key")
            assertThat(anthropicTest).isInstanceOf(AiConnectionTestResult.Success::class.java)
            assertThat(server.lastAnthropicKeyHeader).isEqualTo("sk-ant-test-key")

            // Save cleartext http:// + key (Keystore before DataStore, matching ViewModel) to assert AI03 warning banner
            secrets.setKey(anthropicProfile.id, "sk-ant-test-key")
            aiSettings.upsertProfile(anthropicProfile, setActive = true)
        }

        compose.setContent {
            ScreenlateTheme {
                AiSettingsScreen(onBack = {}, onEditScenario = {}, onNewScenario = {}, viewModel = viewModel)
            }
        }
        val warningText = baseContext.getString(R.string.ai_http_key_warning)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText(warningText).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(warningText)
            .performScrollTo()
            .assertIsDisplayed()

        compose.verifyCredentialFieldKeyboard(baseContext.getString(R.string.ai_api_key_label), "sk-ant-test-key")
    }

    @Test
    fun ai04_ai05_scenarioEditorVariableInsertionUnknownPlaceholderWarningAndTranslationLink() {
        val prefs = PreferenceDataStoreFactory.create(scope = scope) { File(root, "s2.preferences_pb") }
        val appSettings = AppSettingsRepository(prefs)
        val aiSettings = AiSettingsRepository(prefs)
        val secrets = KeystoreAiSecretStore(isolatedContext)
        val aiService = AiService(
            settingsRepository = aiSettings,
            secretStore = secrets,
            isOffline = AiService.offlineCheck(appSettings),
            baseOkHttpClient = OkHttpClient(),
            isLocalNetworkPermissionMissing = { false },
        )
        val reset = SettingsReset(
            isolatedContext,
            prefs,
            EInkSizes(appSettings, OverlaySettingsRepository(prefs), PopupAppearanceRepository(prefs)),
            AudioSettingsRepository(prefs, OfflineAudioCollections(isolatedContext)),
            secrets,
            aiService,
        )
        val viewModel = AiSettingsViewModel(
            aiSettings,
            secrets,
            aiService,
            appSettings,
            reset,
            TranslationSettingsRepository(prefs),
        )
        var translationLinkClicked = false

        compose.setContent {
            ScreenlateTheme {
                AiScenarioEditorScreen(
                    scenarioId = BuiltInScenarioKind.TRANSLATE.scenarioId,
                    duplicateFromId = null,
                    onBack = {},
                    onDuplicate = {},
                    onOpenTranslationLanguage = { translationLinkClicked = true },
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()

        // AI05: Translation scenario links directly to Translation language settings
        compose.onNodeWithText(baseContext.getString(R.string.ai_open_translation_language))
            .performScrollTo()
            .performClick()
        assertThat(translationLinkClicked).isTrue()

        // AI04: Typing an unknown placeholder surfaces warning banner
        compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[1]
            .performScrollTo()
            .performClick()
            .performTextInput(" {sentnce}")
        compose.onNodeWithText(baseContext.getString(R.string.ai_unknown_placeholders_warning, "{sentnce}"))
            .performScrollTo()
            .assertIsDisplayed()

        // AI04: Variable insertion dropdown opens and inserts variable
        compose.onAllNodes(
            androidx.compose.ui.test.hasContentDescription(baseContext.getString(R.string.ai_insert_variable)),
        )[0].performScrollTo().performClick()
        compose.onNodeWithText("{reading}").performClick()

        // AI04: Built-in Reset to default opens confirmation dialog
        compose.onNodeWithText(baseContext.getString(R.string.ai_reset_to_default))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(baseContext.getString(R.string.ai_reset_scenario_title))
            .assertIsDisplayed()
    }

    @Test
    fun ai06_ai10_ai12_customLanguageAnkiReuseBackupExcludesKeysAndResetClearsKeystore() = runBlocking {
        val prefs = PreferenceDataStoreFactory.create(scope = scope) { File(root, "s3.preferences_pb") }
        val appSettings = AppSettingsRepository(prefs)
        val aiSettings = AiSettingsRepository(prefs)
        val translationSettings = TranslationSettingsRepository(prefs)
        val secrets = KeystoreAiSecretStore(isolatedContext)
        val httpClient = OkHttpClient()
        val aiService = AiService(
            settingsRepository = aiSettings,
            secretStore = secrets,
            isOffline = AiService.offlineCheck(appSettings),
            baseOkHttpClient = httpClient,
            isLocalNetworkPermissionMissing = { false },
        )
        val coordinator = SentenceTranslation(
            SentenceTranslator(isolatedContext, httpClient, translationSettings),
            translationSettings,
            appSettings,
            aiService,
            aiSettings,
            AiAvailability(),
        )
        val reset = SettingsReset(
            isolatedContext,
            prefs,
            EInkSizes(appSettings, OverlaySettingsRepository(prefs), PopupAppearanceRepository(prefs)),
            AudioSettingsRepository(prefs, OfflineAudioCollections(isolatedContext)),
            secrets,
            aiService,
        )

        val profile = AiProfile(
            id = "p1",
            name = "Loopback",
            wireFormat = AiWireFormat.OPENAI_COMPAT,
            baseUrl = "http://127.0.0.1:${server.port}/v1",
            modelId = "mock-model",
        )
        aiSettings.upsertProfile(profile, setActive = true)
        secrets.setKey("p1", "sk-never-in-backup-999")
        aiSettings.setAnswerLanguage(AiAnswerLanguage.Custom("Simple English (B1)"))
        aiSettings.setTranslationByDefault(true)
        aiSettings.setAnkiAutoTranslate(true)

        // AI10: Popup AI translation succeeds (1 HTTP call), Anki Add reuses visible popup translation with 0 HTTP calls
        val session = PopupTranslationSession()
        val popupJson = coordinator.translateForPopup(
            context = isolatedContext,
            sentence = "猫が好きです。",
            language = Language.JAPANESE,
        )
        val translated = popupJson["text"]?.toString()?.trim('"')
        assertThat(translated).isEqualTo("Mock OpenAI reply")
        assertThat(server.requestCount.get()).isEqualTo(1)
        session.setTranslation("猫が好きです。", translated!!)

        val forAnki = coordinator.translateForAnki("猫が好きです。", Language.JAPANESE, session)
        assertThat(forAnki).isEqualTo("Mock OpenAI reply")
        assertThat(server.requestCount.get()).isEqualTo(1)

        // AI12: Backup export preserves AI profiles, custom answer language, and prompts while EXCLUDING API keys
        val encoded = BackupPreferences.encode(prefs.data.first(), sections = setOf(BackupSection.AI))
        val encodedJson = encoded.toString()
        assertThat(encodedJson).contains("Simple English (B1)")
        assertThat(encodedJson).contains("Loopback")
        assertThat(encodedJson).doesNotContain("sk-never-in-backup-999")

        // Reset AI section clears DataStore ai_* keys AND Keystore API keys AND cache
        reset.reset(SettingsSection.AI)
        val afterReset = aiSettings.current()
        assertThat(afterReset.profiles).isEmpty()
        assertThat(afterReset.answerLanguage).isEqualTo(AiAnswerLanguage.Interface)
        assertThat(secrets.getKey("p1")).isNull()

        // Restore brings back profiles & custom answer language, still with no API key
        val decoded = BackupPreferences.decode(encoded)
        prefs.updateData { current ->
            current.toMutablePreferences().apply {
                BackupPreferences.restore(this, decoded, sections = setOf(BackupSection.AI))
            }
        }
        val restored = aiSettings.current()
        assertThat(restored.profiles).hasSize(1)
        assertThat(restored.profiles.first().name).isEqualTo("Loopback")
        assertThat(restored.answerLanguage).isEqualTo(AiAnswerLanguage.Custom("Simple English (B1)"))
        assertThat(secrets.getKey("p1")).isNull()
    }

    @Test
    fun ai15_externalAppsAndCopyPromptConfigureWithoutApiProfileAndPersist() {
        val prefs = PreferenceDataStoreFactory.create(scope = scope) { File(root, "s4.preferences_pb") }
        val appSettings = AppSettingsRepository(prefs)
        val aiSettings = AiSettingsRepository(prefs)
        val secrets = KeystoreAiSecretStore(isolatedContext)
        val aiService = AiService(
            settingsRepository = aiSettings,
            secretStore = secrets,
            isOffline = AiService.offlineCheck(appSettings),
            baseOkHttpClient = OkHttpClient(),
            isLocalNetworkPermissionMissing = { false },
        )
        val reset = SettingsReset(
            isolatedContext,
            prefs,
            EInkSizes(appSettings, OverlaySettingsRepository(prefs), PopupAppearanceRepository(prefs)),
            AudioSettingsRepository(prefs, OfflineAudioCollections(isolatedContext)),
            secrets,
            aiService,
        )
        val viewModel = AiSettingsViewModel(
            aiSettings,
            secrets,
            aiService,
            appSettings,
            reset,
            TranslationSettingsRepository(prefs),
        )
        runBlocking {
            aiSettings.upsertExternalApp(
                AiExternalApp(
                    id = "ext_1",
                    packageName = baseContext.packageName,
                    label = "Sample Assistant",
                    delivery = AiExternalDeliveryMode.AUTO,
                ),
                setDefault = true,
            )
        }

        compose.setContent {
            ScreenlateTheme {
                AiSettingsScreen(onBack = {}, onEditScenario = {}, onNewScenario = {}, viewModel = viewModel)
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Sample Assistant").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(baseContext.getString(R.string.ai_external_apps_title))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText("Sample Assistant")
            .performScrollTo()
            .assertIsDisplayed()

        // Switch global default to Copy prompt directly from External apps card
        compose.onNodeWithText(baseContext.getString(R.string.ai_target_copy_prompt))
            .performScrollTo()
            .performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            runBlocking { aiSettings.current().defaultTarget == AiTargetRef.CopyPrompt }
        }
    }

    @Test
    fun ai17_tipsScreenDisplaysAiActionsAndOcrBadgeLegendAndNavigatesToAi() {
        var openedAi = false
        compose.setContent {
            ScreenlateTheme {
                TipsScreen(
                    onBack = {},
                    onOpenBubble = {},
                    onOpenPopup = {},
                    onOpenTranslation = {},
                    onOpenRecognition = {},
                    onOpenAi = { openedAi = true },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(baseContext.getString(R.string.tips_popup_ai_title))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText(baseContext.getString(R.string.ai_title))
            .performScrollTo()
            .performClick()
        assertThat(openedAi).isTrue()

        compose.onNodeWithText(baseContext.getString(R.string.tips_popup_ocr_badges_title))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText(baseContext.getString(R.string.tips_engine_device_detail))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText(baseContext.getString(R.string.tips_engine_cloud_detail))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun ai18_uninstalledExternalAiAppShowsWarningAndTranslationDefaultIsMutuallyExclusive() {
        val prefs = PreferenceDataStoreFactory.create(scope = scope) { File(root, "s5.preferences_pb") }
        val appSettings = AppSettingsRepository(prefs)
        val aiSettings = AiSettingsRepository(prefs)
        val translationSettings = TranslationSettingsRepository(prefs)
        val secrets = KeystoreAiSecretStore(isolatedContext)
        val aiService = AiService(
            settingsRepository = aiSettings,
            secretStore = secrets,
            isOffline = AiService.offlineCheck(appSettings),
            baseOkHttpClient = OkHttpClient(),
            isLocalNetworkPermissionMissing = { false },
        )
        val reset = SettingsReset(
            isolatedContext,
            prefs,
            EInkSizes(appSettings, OverlaySettingsRepository(prefs), PopupAppearanceRepository(prefs)),
            AudioSettingsRepository(prefs, OfflineAudioCollections(isolatedContext)),
            secrets,
            aiService,
        )
        val aiViewModel = AiSettingsViewModel(
            aiSettings,
            secrets,
            aiService,
            appSettings,
            reset,
            translationSettings,
        )
        val translationViewModel = TranslationSettingsViewModel(
            repository = translationSettings,
            aiRepository = aiSettings,
            translator = SentenceTranslator(isolatedContext, OkHttpClient(), translationSettings),
            settingsReset = reset,
            appSettings = appSettings,
            profiles = LanguageProfiles(prefs),
        )
        runBlocking {
            aiSettings.upsertExternalApp(
                AiExternalApp(
                    id = "ext_gone",
                    packageName = "com.example.definitely.uninstalled.app",
                    label = "Removed Assistant",
                    delivery = AiExternalDeliveryMode.AUTO,
                ),
                setDefault = true,
            )
            aiSettings.setTranslationByDefault(true)
        }

        // Selecting an external translator turns off AI default; turning AI default back on clears external translator
        translationViewModel.setExternalAppPackage("com.deepl.mobiletranslator")
        compose.waitUntil(timeoutMillis = 5_000) {
            runBlocking {
                translationSettings.current().externalAppPackage == "com.deepl.mobiletranslator" &&
                    !aiSettings.current().translationByDefault
            }
        }
        translationViewModel.setAiTranslationByDefault(true)
        compose.waitUntil(timeoutMillis = 5_000) {
            runBlocking {
                translationSettings.current().externalAppPackage == null &&
                    aiSettings.current().translationByDefault
            }
        }

        // Uninstalled external AI app displays the red "Not installed" warning in AI settings
        compose.setContent {
            ScreenlateTheme {
                AiSettingsScreen(onBack = {}, onEditScenario = {}, onNewScenario = {}, viewModel = aiViewModel)
            }
        }
        val notInstalledText = baseContext.getString(R.string.ai_external_app_not_installed)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText(notInstalledText).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(notInstalledText)
            .performScrollTo()
            .assertIsDisplayed()
    }

    private class LoopbackMockServer {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        val requestCount = AtomicInteger(0)
        @Volatile var lastAuthHeader: String? = null
        @Volatile var lastAnthropicKeyHeader: String? = null
        val capturedBodies = CopyOnWriteArrayList<String>()
        val port: Int get() = socket.localPort
        private var thread: Thread? = null

        fun start() {
            thread = Thread {
                while (running.get()) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    try {
                        client.soTimeout = 3000
                        val input = client.getInputStream()
                        val headerBuf = java.io.ByteArrayOutputStream()
                        var prev3 = 0
                        var prev2 = 0
                        var prev1 = 0
                        while (true) {
                            val b = input.read()
                            if (b < 0) break
                            headerBuf.write(b)
                            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) break
                            prev3 = prev2
                            prev2 = prev1
                            prev1 = b
                        }
                        val headerText = headerBuf.toString(Charsets.UTF_8.name())
                        val lines = headerText.split("\r\n")
                        val requestLine = lines.firstOrNull() ?: continue
                        val contentLength = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
                        lastAuthHeader = lines.firstOrNull { it.startsWith("Authorization:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        lastAnthropicKeyHeader = lines.firstOrNull { it.startsWith("x-api-key:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()
                        val bodyBytes = ByteArray(contentLength)
                        var read = 0
                        while (read < contentLength) {
                            val n = input.read(bodyBytes, read, contentLength - read)
                            if (n < 0) break
                            read += n
                        }
                        capturedBodies += String(bodyBytes, 0, read, Charsets.UTF_8)
                        requestCount.incrementAndGet()

                        val json = if (requestLine.contains("/messages")) {
                            """{"content":[{"type":"text","text":"OK"}],"stop_reason":"end_turn"}"""
                        } else {
                            """{"choices":[{"message":{"content":"Mock OpenAI reply"},"finish_reason":"stop"}]}"""
                        }
                        val bytes = json.toByteArray(Charsets.UTF_8)
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        client.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                        client.getOutputStream().write(bytes)
                        client.getOutputStream().flush()
                    } catch (_: Exception) {
                    } finally {
                        runCatching { client.close() }
                    }
                }
            }.apply { isDaemon = true; start() }
        }

        fun close() {
            running.set(false)
            runCatching { socket.close() }
            thread?.join(1000)
        }
    }
}
