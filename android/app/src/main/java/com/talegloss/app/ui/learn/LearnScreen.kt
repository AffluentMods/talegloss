package com.talegloss.app.ui.learn

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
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
fun LearnScreen(
    onOpenChat: (String) -> Unit,
    onReview: () -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
    vm: LearnViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var scenario by remember { mutableStateOf("free") }
    var mode by remember { mutableStateOf("important") }
    var showAllWords by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.refresh()
        vm.loadCourse()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Learn", style = MaterialTheme.typography.headlineMedium)
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        s.progress?.let { p -> ProgressCard(p, onReview) }

        CourseSection(s, onLesson)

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


@Composable
fun ProgressCard(p: com.talegloss.app.data.api.LearningProgressDto, onReview: () -> Unit) {
    androidx.compose.material3.ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("🔥 ${p.streakDays}-day streak", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${p.todayXp} / ${p.dailyGoal} XP today · ${p.wordsKnown} words known · ${p.lessonsCompleted} lessons",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LinearProgressIndicator(progress = { (p.todayXp.toFloat() / p.dailyGoal.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                val max = (p.last7Days.maxOfOrNull { it.xp } ?: 1).coerceAtLeast(1)
                p.last7Days.forEach { d ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.padding(horizontal = 4.dp)
                                .height((8 + 40 * d.xp / max).dp)
                                .fillMaxWidth()
                                .background(if (d.xp > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                        )
                        Text(d.day.takeLast(2), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Button(onClick = onReview, modifier = Modifier.fillMaxWidth()) {
                Text(if (p.reviewsDue > 0) "Review ${p.reviewsDue} words" else "Review words")
            }
        }
    }
}

@Composable
private fun CourseSection(s: LearnState, onLesson: (String, String, Int, Int) -> Unit) {
    val course = s.course
    SectionLabel(course?.let { "Course · ${it.language} · level ${it.level}" } ?: "Course")
    if (course == null) {
        if (s.courseLoading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Preparing your course…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    course.nextLesson?.let { n ->
        val unit = course.units.getOrNull(n.unitIndex)
        androidx.compose.material3.ElevatedCard(
            onClick = { onLesson(course.language, course.level, n.unitIndex, n.lessonIndex) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Next: ${n.title}", style = MaterialTheme.typography.titleLarge)
                Text("Unit ${n.unitIndex + 1} · ${unit?.title ?: ""} · ${n.focus}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    var expanded by remember { mutableStateOf<Int?>(course.nextLesson?.unitIndex) }
    course.units.forEach { u ->
        val done = u.lessons.count { it.completed }
        Row(
            Modifier.fillMaxWidth().clickable { expanded = if (expanded == u.index) null else u.index }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("${u.index + 1}. ${u.title}", style = MaterialTheme.typography.bodyLarge)
                Text("${u.grammar} · $done/${u.lessons.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (done == u.lessons.size) Text("✓", color = MaterialTheme.colorScheme.secondary)
        }
        if (expanded == u.index) {
            u.lessons.forEach { l ->
                TextButton(onClick = { onLesson(course.language, course.level, u.index, l.lessonIndex) }, modifier = Modifier.padding(start = 16.dp)) {
                    Text((if (l.completed) "✓ " else "○ ") + l.title)
                }
            }
        }
    }
}
