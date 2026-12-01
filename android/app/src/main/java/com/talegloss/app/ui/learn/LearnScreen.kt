package com.talegloss.app.ui.learn

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.ui.components.SectionLabel
import com.talegloss.app.ui.components.SpeakButton
import kotlinx.coroutines.launch

val SCENARIOS = listOf(
    "free" to "Free chat",
    "restaurant" to "Restaurant",
    "shopping" to "Shopping",
    "travel" to "Travel",
    "work" to "Work",
    "friends" to "Friends",
    "dating" to "Dating",
)

val CORRECTION_MODES = listOf(
    "every" to "Every mistake",
    "important" to "Important only",
    "on_request" to "When I ask",
    "none" to "Never",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LearnScreen(onOpenChat: (String) -> Unit, vm: LearnViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var scenario by remember { mutableStateOf("free") }
    var mode by remember { mutableStateOf("important") }
    var showAllWords by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refresh() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Learn", style = MaterialTheme.typography.headlineMedium)
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Practise with your tutor", style = MaterialTheme.typography.titleLarge)
                SectionLabel("Scenario")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SCENARIOS.forEach { (k, label) ->
                        FilterChip(selected = scenario == k, onClick = { scenario = k }, label = { Text(label) })
                    }
                }
                SectionLabel("Corrections")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CORRECTION_MODES.forEach { (k, label) ->
                        FilterChip(selected = mode == k, onClick = { mode = k }, label = { Text(label) })
                    }
                }
                Button(
                    onClick = { scope.launch { vm.start(scenario, mode)?.let(onOpenChat) } },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Start conversation") }
            }
        }

        if (s.conversations.isNotEmpty()) {
            SectionLabel("Conversations")
            s.conversations.take(10).forEach { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenChat(c.id) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(c.title.ifBlank { "New conversation" }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "${SCENARIOS.toMap()[c.scenario] ?: c.scenario} · ${c.language}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { vm.deleteConversation(c.id) }) { Icon(Icons.Filled.Close, "Delete") }
                }
            }
        }

        SectionLabel("My words (${s.words.size})")
        if (s.words.isEmpty() && !s.loading) {
            Text(
                "Words you save from translations, the tutor and books appear here. Reviews arrive in Milestone 7.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val shown = if (showAllWords) s.words else s.words.take(15)
        shown.forEach { w ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${w.term}  ·  ${w.meaning}", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (w.contextSentence.isNotBlank()) {
                        Text(
                            w.contextSentence,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SpeakButton({ vm.speak(w.term, w.language) })
                IconButton(onClick = { vm.deleteWord(w.id) }) { Icon(Icons.Filled.Close, "Remove") }
            }
        }
        if (s.words.size > 15) {
            TextButton(onClick = { showAllWords = !showAllWords }) { Text(if (showAllWords) "Show fewer" else "Show all") }
        }
    }
}
