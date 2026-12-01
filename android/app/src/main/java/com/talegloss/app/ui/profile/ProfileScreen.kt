package com.talegloss.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
fun ProfileScreen(vm: ProfileViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(s.me?.displayName ?: stringResource(R.string.tab_profile), style = MaterialTheme.typography.headlineMedium)
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        val me = s.me
        if (me != null) {
            Text(stringResource(R.string.profile_languages), style = MaterialTheme.typography.titleMedium)
            s.languages.forEach { lang ->
                val profile = me.languages.firstOrNull { it.language == lang.code }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = me.currentLanguage == lang.code,
                                onClick = { vm.setCurrent(lang.code) },
                            )
                            Column {
                                Text(lang.nativeName, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    lang.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            lang.levels.forEach { level ->
                                FilterChip(
                                    selected = profile?.cefrLevel == level,
                                    onClick = { vm.setLevel(lang.code, level) },
                                    label = { Text(level) },
                                )
                            }
                        }
                    }
                }
            }
        }

        s.usage?.let { u ->
            Text(stringResource(R.string.profile_usage), style = MaterialTheme.typography.titleMedium)
            val cost = u.costUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
            val budget = u.budgetUsd.toBigDecimalOrNull() ?: BigDecimal.ZERO
            Text(
                stringResource(
                    R.string.profile_usage_line,
                    cost.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    budget.setScale(0, RoundingMode.HALF_UP).toPlainString(),
                    u.requests,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (budget > BigDecimal.ZERO) {
                LinearProgressIndicator(
                    progress = { cost.divide(budget, 4, RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        OutlinedButton(onClick = vm::signOut, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.profile_sign_out))
        }
    }
}
