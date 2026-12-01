package com.talegloss.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ElevatedCard
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.ui.profile.ProfileViewModel

/** Greeting and current language. Continue reading, reviews and quick translate arrive in Milestones 2–3. */
@Composable
fun HomeScreen(onTranslate: () -> Unit, modifier: Modifier = Modifier, vm: ProfileViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val me = s.me
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
        Text(
            stringResource(R.string.tagline),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (me != null) {
            val current = me.languages.firstOrNull { it.language == me.currentLanguage }
            val name = s.languages.firstOrNull { it.code == me.currentLanguage }?.nativeName ?: me.currentLanguage
            Text(
                stringResource(R.string.home_greeting, me.displayName),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(top = 24.dp),
            )
            if (name != null && current != null) {
                Text(
                    stringResource(R.string.home_current_language, name, current.cefrLevel),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        ElevatedCard(onClick = onTranslate, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text(stringResource(R.string.home_translate_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.home_translate_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            stringResource(R.string.home_coming_soon),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 24.dp),
        )
    }
}
