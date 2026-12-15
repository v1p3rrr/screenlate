package com.vpr.screenlate.audio

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vpr.screenlate.MainViewModel
import com.vpr.screenlate.overlay.OverlayIntents
import com.vpr.screenlate.ui.theme.ScreenlateTheme
import dagger.hilt.android.AndroidEntryPoint

/** Presents first-start guidance above the task the user returns to. */
@AndroidEntryPoint
class SentenceAudioGuideActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var firstStart by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { viewModel.theme.value == null }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        firstStart = intent.getBooleanExtra(OverlayIntents.EXTRA_FIRST_START, true)
        setContent {
            val theme = viewModel.theme.collectAsStateWithLifecycle().value ?: return@setContent
            ScreenlateTheme(themeMode = theme.mode, eInk = theme.eInk, paletteConfig = theme.paletteConfig) {
                SentenceAudioGuideScreen(onClose = ::finish, firstStart = firstStart)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        firstStart = intent.getBooleanExtra(OverlayIntents.EXTRA_FIRST_START, true)
    }
}
