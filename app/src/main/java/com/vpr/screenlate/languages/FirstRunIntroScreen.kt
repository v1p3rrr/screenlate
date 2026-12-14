package com.vpr.screenlate.languages

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vpr.screenlate.R
import com.vpr.screenlate.anki.AnkiHelpButton
import com.vpr.screenlate.settings.WelcomeIllustration
import com.vpr.screenlate.settings.WelcomeIllustrationBox
import com.vpr.screenlate.ui.theme.AccentDefaults

data class FirstRunIntroItem(
    @param:StringRes val titleRes: Int,
    @param:StringRes val bodyRes: Int,
    val illustration: WelcomeIllustration,
)

/** Four compact points introducing Screenlate's pop-up dictionary workflow before language setup. */
object FirstRunIntroCatalog {
    fun items(): List<FirstRunIntroItem> = listOf(
        FirstRunIntroItem(
            titleRes = R.string.first_run_intro_popup_title,
            bodyRes = R.string.first_run_intro_popup_body,
            illustration = WelcomeIllustration.POPUP_DICTIONARY,
        ),
        FirstRunIntroItem(
            titleRes = R.string.first_run_intro_bubble_title,
            bodyRes = R.string.first_run_intro_bubble_body,
            illustration = WelcomeIllustration.PULL_SCAN,
        ),
        FirstRunIntroItem(
            titleRes = R.string.first_run_intro_dicts_title,
            bodyRes = R.string.first_run_intro_dicts_body,
            illustration = WelcomeIllustration.DICTIONARIES,
        ),
        FirstRunIntroItem(
            titleRes = R.string.first_run_intro_anki_title,
            bodyRes = R.string.first_run_intro_anki_body,
            illustration = WelcomeIllustration.OFFLINE_ANKI,
        ),
    )
}

/** Shown once on a fresh install before language selection. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirstRunIntroScreen(onContinue: () -> Unit) {
    val items = FirstRunIntroCatalog.items()
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_title)) }) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Button(
                        onClick = onContinue,
                        modifier = Modifier.fillMaxWidth(),
                        colors = AccentDefaults.buttonColors(),
                    ) {
                        Text(stringResource(R.string.first_run_continue), textAlign = TextAlign.Center)
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.first_run_intro_title), style = MaterialTheme.typography.headlineSmall)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items.forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider()
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(vertical = 4.dp),
                        ) {
                            WelcomeIllustrationBox(item.illustration)
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (item.illustration == WelcomeIllustration.OFFLINE_ANKI) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(stringResource(item.titleRes), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                        AnkiHelpButton()
                                    }
                                } else {
                                    Text(stringResource(item.titleRes), style = MaterialTheme.typography.titleSmall)
                                }
                                Text(
                                    stringResource(item.bodyRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
