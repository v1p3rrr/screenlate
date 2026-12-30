package com.vpr.screenlate.anki

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.R
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiDeck
import com.vpr.screenlate.core.anki.AnkiModel
import com.vpr.screenlate.core.anki.AnkiProblem
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.naminori.KeystoreNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriDeck
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.ThemeMode
import com.vpr.screenlate.ui.components.SettingsScaffold
import com.vpr.screenlate.ui.components.formContent
import com.vpr.screenlate.ui.theme.ScreenlateTheme
import com.vpr.screenlate.ui.verifyCredentialFieldKeyboard
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator verification for Keystore Naminori secret storage and Flashcards (Anki) multi-profile UI
 * across Light, Dark, and E-ink themes (ANK60, ANK61, ANK66).
 */
@RunWith(AndroidJUnit4::class)
class FlashcardProfilesDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var isolatedContext: ContextWrapper

    @Before
    fun setUp() {
        root = File(baseContext.cacheDir, "flashcards-device-${UUID.randomUUID()}").apply { mkdirs() }
        isolatedContext = object : ContextWrapper(baseContext) {
            override fun getNoBackupFilesDir(): File = File(root, "no-backup").apply { mkdirs() }
        }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun keystoreNaminoriSecretStoreRoundTripAndClearOnRealKeystore() {
        val secret = "nmn_device_test_secret_987654"
        val store1 = KeystoreNaminoriSecretStore(isolatedContext)
        assertThat(store1.hasToken()).isFalse()
        assertThat(store1.setToken(secret)).isTrue()
        assertThat(store1.hasToken()).isTrue()
        assertThat(store1.isCorrupted()).isFalse()

        val files = isolatedContext.noBackupFilesDir.listFiles().orEmpty()
        assertThat(files).isNotEmpty()
        files.forEach { file ->
            if (file.isFile) {
                assertThat(file.readBytes().toString(Charsets.UTF_8)).doesNotContain(secret)
            }
        }

        val store2 = KeystoreNaminoriSecretStore(isolatedContext)
        assertThat(store2.getToken()).isEqualTo(secret)

        store2.clearToken()
        assertThat(store2.hasToken()).isFalse()
        assertThat(KeystoreNaminoriSecretStore(isolatedContext).getToken()).isNull()
    }

    private enum class ScreenMode { INLINE_ANKI, PROFILE_LIST, NAMINORI_EDITOR }

    @Test
    fun flashcardProfilesUiRendersLightDarkAndEinkWithScreenshots() {
        val ankiProfile = FlashcardProfile(
            id = "anki-main",
            name = "Mining Senren",
            kind = FlashcardProfileKind.ANKI,
            deckId = 1L,
            deckName = "JP Mining",
            modelId = 10L,
            modelName = "Senren",
            fields = mapOf("Word" to "{expression}", "Reading" to "{furigana}"),
        )
        val naminoriProfile = FlashcardProfile.newNaminori(name = "Naminori").copy(
            naminori = FlashcardProfile.newNaminori().naminori.copy(
                deckId = "d-1",
                deckName = "Anime",
                tokenPreviouslyConfigured = true,
            ),
        )
        val sampleDecks = listOf(
            NaminoriDeck(id = "d-1", name = "Anime", path = "Anime", isDefault = true),
            NaminoriDeck(id = "d-2", name = "Novels", path = "Novels", isDefault = false),
        )

        var themeMode by mutableStateOf(ThemeMode.LIGHT)
        var eInk by mutableStateOf(false)
        var screenMode by mutableStateOf(ScreenMode.INLINE_ANKI)

        compose.setContent {
            ScreenlateTheme(themeMode = themeMode, eInk = eInk) {
                SettingsScaffold(
                    title = "Flashcards (Anki)",
                    onBack = {},
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .formContent(padding, LocalFocusManager.current),
                    ) {
                        when (screenMode) {
                            ScreenMode.INLINE_ANKI -> {
                                AnkiUnavailableNoticeCard(
                                    availability = AnkiAvailability.NOT_INSTALLED,
                                    isJapanese = true,
                                    onGrantPermission = {},
                                )
                                AnkiProfileEditorContent(
                                    language = Language.JAPANESE,
                                    profile = ankiProfile,
                                    fieldNames = listOf("Word", "Reading"),
                                    decks = listOf(AnkiDeck(1L, "JP Mining")),
                                    models = listOf(AnkiModel(10L, "Senren")),
                                    markers = listOf("expression", "reading", "furigana", "glossary", "sentence"),
                                    dictionaryMarkers = emptyList(),
                                    status = AnkiStatus.Ready,
                                    showProfileName = false,
                                    crossLanguageProfiles = emptyList(),
                                    showPrefillOption = false,
                                    matchingModelProfiles = emptyList(),
                                    onNameChange = {},
                                    onPrefillFrom = {},
                                    onCopyTemplatesFrom = {},
                                    onUpdateFieldList = {},
                                    onSelectDeck = {},
                                    onClearDeck = {},
                                    onSelectModel = {},
                                    onClearModel = {},
                                    onSuggestTemplates = {},
                                    onSuggestEmptyTemplates = {},
                                    onSetFieldTemplate = { _, _ -> },
                                    onSetOverwriteMode = { _, _ -> },
                                    onSetTags = {},
                                    onSetScreenshotByDefault = {},
                                    onSetDuplicateCheck = {},
                                    onSetDuplicateScope = {},
                                    onSetDuplicateAllModels = {},
                                    onSetDuplicateBehavior = {},
                                    onSetDuplicateScopeDeckOnly = {},
                                    onSetPronunciationColors = {},
                                )
                            }
                            ScreenMode.PROFILE_LIST -> {
                                AnkiUnavailableNoticeCard(
                                    availability = AnkiAvailability.NOT_INSTALLED,
                                    isJapanese = true,
                                    onGrantPermission = {},
                                )
                                ProfilesCard(
                                    profiles = listOf(ankiProfile, naminoriProfile),
                                    activeProfileId = ankiProfile.id,
                                    profileStatuses = mapOf(
                                        ankiProfile.id to AnkiStatus.Ready,
                                        naminoriProfile.id to AnkiStatus.Broken(AnkiProblem.NAMINORI_OFFLINE),
                                    ),
                                    canAddAnki = true,
                                    canAddNaminori = false,
                                    onSelectActive = {},
                                    onEdit = {},
                                    onDelete = {},
                                    onAdd = {},
                                )
                            }
                            ScreenMode.NAMINORI_EDITOR -> {
                                NaminoriProfileEditorContent(
                                    profile = naminoriProfile,
                                    offlineMode = false,
                                    corrupted = false,
                                    hasStoredToken = true,
                                    tokenInput = "nmn_test_token",
                                    onTokenInputChange = {},
                                    testState = NaminoriTestUiState.Success("Taro", 2),
                                    decks = sampleDecks,
                                    textMarkers = listOf("expression", "reading", "glossary", "sentence"),
                                    dictionaryMarkers = emptyList(),
                                    status = AnkiStatus.Ready,
                                    showProfileName = true,
                                    onTestAndLoadDecks = {},
                                    onUpdateProfile = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        // 1. Inline single-profile (Light)
        compose.waitForIdle()
        compose.onNodeWithText("JP Mining").performScrollTo().assertIsDisplayed()
        saveScreenshot("flashcards_light_inline.png")

        // 2. Two profiles list (Light)
        compose.runOnIdle { screenMode = ScreenMode.PROFILE_LIST }
        compose.waitForIdle()
        compose.onNodeWithText("Mining Senren").assertIsDisplayed()
        compose.onNodeWithText("Naminori").assertIsDisplayed()
        saveScreenshot("flashcards_light_list.png")

        // 3. Two profiles list (E-ink)
        compose.runOnIdle { eInk = true }
        compose.waitForIdle()
        compose.onNodeWithText("Mining Senren").assertIsDisplayed()
        saveScreenshot("flashcards_eink_list.png")

        // 4. Naminori editor (Dark)
        compose.runOnIdle {
            eInk = false
            themeMode = ThemeMode.DARK
            screenMode = ScreenMode.NAMINORI_EDITOR
        }
        compose.waitForIdle()
        compose.onNodeWithText("Naminori").assertIsDisplayed()
        compose.onNodeWithText("{screenshot}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("{audio}").performScrollTo().assertIsDisplayed()
        saveScreenshot("flashcards_dark_naminori.png")

        compose.verifyCredentialFieldKeyboard(baseContext.getString(R.string.naminori_token_label), "nmn_test_token")
    }

    private fun saveScreenshot(name: String) {
        compose.waitForIdle()
        Thread.sleep(250)
        val dir = File(baseContext.filesDir, "shots").apply { mkdirs() }
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val outFile = File(dir, name)
        FileOutputStream(outFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()
        assertThat(outFile.length()).isGreaterThan(0L)
    }
}
