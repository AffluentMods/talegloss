package com.talegloss.app.ui.learn

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.CourseDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.UnitDto
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ProgressTrack
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.launch

data class Scenario(val key: String, val label: String, val icon: ImageVector)

val SCENARIOS = listOf(
    Scenario("free", "Free chat", Icons.Outlined.Forum),
    Scenario("restaurant", "At a restaurant", Icons.Outlined.Restaurant),
    Scenario("shopping", "At the market", Icons.Outlined.ShoppingBasket),
    Scenario("travel", "Travelling", Icons.Outlined.Flight),
    Scenario("work", "At work", Icons.Outlined.Work),
    Scenario("friends", "With friends", Icons.Outlined.Coffee),
    Scenario("dating", "On a date", Icons.Outlined.Favorite),
)

val CORRECTION_MODES = listOf(
    "every" to "Every mistake",
    "important" to "Important ones",
    "on_request" to "When I ask",
    "none" to "Never",
)

@Composable
fun LearnScreen(
    onOpenChat: (String) -> Unit,
    onTalk: (scenario: String, correctionMode: String) -> Unit,
    onReview: () -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
    vm: LearnViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val look = LocalLanguage.current
    var showAllWords by rememberSaveable { mutableStateOf(false) }
    val course = s.course
    val lessons = course?.units?.sumOf { it.lessons.size } ?: 0
    val done = course?.units?.sumOf { u -> u.lessons.count { it.completed } } ?: 0

    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    androidx.compose.runtime.LaunchedEffect(s.undo) {
        val (label, key) = s.undo ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(label, actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Short)
        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) vm.undo(key)
    }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            ScreenHeader(
                "Learn",
                subtitle = course?.let { "Your ${look.englishName} course at level ${it.level}: $done of $lessons lessons done." },
            )
        }
        item { ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry = { vm.refresh(); vm.loadCourse() }) }
        item { ReviewCard(s.progress, s.words.size, onReview, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }

        if (course != null || s.courseLoading) item { SectionHeader("Course", Modifier.padding(horizontal = 20.dp)) }
        when {
            course != null -> item { CoursePath(course, onLesson, Modifier.padding(horizontal = 20.dp)) }
            s.courseLoading -> item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        "Planning your ${look.englishName} course. This takes a few seconds the first time.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item { SectionHeader("Talk with the tutor", Modifier.padding(horizontal = 20.dp)) }
        item { TutorStarter(vm, onOpenChat, onTalk) }
        if (s.conversations.isNotEmpty()) {
            item {
                Text(
                    "Recent conversations",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp),
                )
            }
            items(s.conversations.take(8), key = { it.id }) { c ->
                val scenario = SCENARIOS.firstOrNull { it.key == c.scenario }
                Surface(onClick = { onOpenChat(c.id) }, color = Color.Transparent) {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(scenario?.icon ?: Icons.Outlined.Forum, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(c.title.ifBlank { "New conversation" }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(scenario?.label ?: c.scenario, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { vm.deleteConversation(c.id) }) {
                            Icon(Icons.Outlined.Close, "Delete conversation", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        item { SectionHeader("Your words", Modifier.padding(horizontal = 20.dp)) }
        if (s.words.isEmpty() && !s.loading) {
            item {
                Text(
                    "Tap any word while reading and choose Save word. Saved words come back for review just before you'd forget them.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        val shown = if (showAllWords) s.words else s.words.take(12)
        items(shown, key = { it.id }) { w ->
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(w.term, style = TaleType.bookTitleSmall.copy(localeList = look.locale), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(w.meaning, stateLabel(w.state)).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { vm.speak(w.term, w.language) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Say ${w.term}") }
                IconButton(onClick = { vm.deleteWord(w.id) }) { Icon(Icons.Outlined.Close, "Remove ${w.term}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            HorizontalDivider(Modifier.padding(start = 20.dp, end = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (s.words.size > 12) {
            item {
                TextButton(onClick = { showAllWords = !showAllWords }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(if (showAllWords) "Show fewer words" else "Show all ${s.words.size} words")
                }
            }
        }
    }
    androidx.compose.material3.SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

private fun stateLabel(state: String) = when (state) {
    "new" -> "new"
    "learning", "relearning" -> "learning"
    "review" -> "known"
    else -> ""
}

@Composable
private fun ReviewCard(p: LearningProgressDto?, saved: Int, onReview: () -> Unit, modifier: Modifier = Modifier) {
    val due = p?.reviewsDue ?: 0
    Tile(onClick = null, tonal = due > 0, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (due > 0) "$due ${if (due == 1) "word" else "words"} to review" else "Reviews are done for now",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    buildList {
                        if (saved > 0) add("$saved saved")
                        if ((p?.wordsKnown ?: 0) > 0) add("${p?.wordsKnown} known")
                        if ((p?.streakDays ?: 0) > 0) add("${p?.streakDays}-day streak")
                    }.joinToString(" · ").ifBlank { "Save words while you read to start reviewing." },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (due > 0) Button(onClick = onReview, modifier = Modifier.heightIn(min = 48.dp)) { Text("Review") }
            else TextButton(onClick = onReview) { Text("Practice anyway") }
        }
    }
}

/**
 * The course as a path: units stacked, each lesson a numbered stop. Done stops are filled, the
 * next one is highlighted with a start button, later ones are quiet.
 */
@Composable
private fun CoursePath(course: CourseDto, onLesson: (String, String, Int, Int) -> Unit, modifier: Modifier = Modifier) {
    val next = course.nextLesson
    var open by remember(course) { mutableStateOf(next?.unitIndex ?: 0) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        course.units.forEach { u ->
            UnitCard(
                u,
                expanded = open == u.index,
                nextKey = next?.let { it.unitIndex to it.lessonIndex },
                onToggle = { open = if (open == u.index) -1 else u.index },
                onLesson = { l -> onLesson(course.language, course.level, u.index, l) },
            )
        }
    }
}

@Composable
private fun UnitCard(u: UnitDto, expanded: Boolean, nextKey: Pair<Int, Int>?, onToggle: () -> Unit, onLesson: (Int) -> Unit) {
    val done = u.lessons.count { it.completed }
    val colors = MaterialTheme.colorScheme
    Tile(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Unit ${u.index + 1}", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    Text(u.title, style = MaterialTheme.typography.titleMedium)
                    if (u.grammar.isNotBlank()) {
                        Text(u.grammar, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    if (done == u.lessons.size && done > 0) "Done" else "$done of ${u.lessons.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (done == u.lessons.size && done > 0) colors.primary else colors.onSurfaceVariant,
                )
            }
            if (!expanded) {
                ProgressTrack(if (u.lessons.isEmpty()) 0f else done.toFloat() / u.lessons.size, Modifier.padding(top = 10.dp), height = 3)
                return@Column
            }
            Column(Modifier.padding(top = 12.dp)) {
                u.lessons.forEachIndexed { i, l ->
                    val isNext = nextKey == (u.index to l.lessonIndex)
                    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                        // The path: a stop, with a line to the next stop.
                        Box(Modifier.width(36.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                            if (i < u.lessons.lastIndex) {
                                Box(Modifier.padding(top = 30.dp).width(2.dp).fillMaxHeight().background(if (l.completed) colors.primary else colors.outlineVariant))
                            }
                            Stop(i + 1, l.completed, isNext)
                        }
                        Surface(
                            onClick = { onLesson(l.lessonIndex) },
                            shape = MaterialTheme.shapes.small,
                            color = if (isNext) colors.primaryContainer else Color.Transparent,
                            modifier = Modifier.weight(1f).padding(start = 8.dp, bottom = 8.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(l.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (l.focus.isNotBlank()) {
                                        Text(l.focus, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (isNext) Text("Start", style = MaterialTheme.typography.labelLarge, color = colors.primary)
                                else if (l.completed && l.bestScore > 0) {
                                    Text("${(l.bestScore * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Stop(n: Int, done: Boolean, next: Boolean) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier
            .padding(top = 6.dp)
            .size(28.dp)
            .clip(CircleShape)
            .then(
                when {
                    done -> Modifier.background(c.primary)
                    next -> Modifier.background(c.surfaceContainerLowest).border(2.dp, c.primary, CircleShape)
                    else -> Modifier.background(c.surfaceContainerHigh)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (done) Icon(Icons.Filled.Check, contentDescription = "Done", tint = c.onPrimary, modifier = Modifier.size(16.dp))
        else Text("$n", style = MaterialTheme.typography.labelMedium, color = if (next) c.primary else c.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TutorStarter(vm: LearnViewModel, onOpenChat: (String) -> Unit, onTalk: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var scenario by rememberSaveable { mutableStateOf("free") }
    var mode by rememberSaveable { mutableStateOf("important") }
    var starting by remember { mutableStateOf(false) }
    Column {
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(SCENARIOS, key = { it.key }) { sc ->
                val selected = scenario == sc.key
                Surface(
                    onClick = { scenario = sc.key },
                    shape = MaterialTheme.shapes.medium,
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier.width(112.dp).height(96.dp),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Icon(sc.icon, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(sc.label, style = MaterialTheme.typography.labelLarge, maxLines = 2)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Corrections", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CORRECTION_MODES.forEach { (k, label) -> ChoiceChip(selected = mode == k, onClick = { mode = k }, label = { Text(label) }) }
            }
            Button(
                onClick = { onTalk(scenario, mode) },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 52.dp),
            ) {
                Icon(androidx.compose.material.icons.Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                Text("Talk out loud", modifier = Modifier.padding(start = 8.dp))
            }
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    starting = true
                    scope.launch { vm.start(scenario, mode)?.let(onOpenChat); starting = false }
                },
                enabled = !starting,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
            ) { Text("Chat by text") }
        }
    }
}
