package com.talegloss.app.ui.learn

import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark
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
import com.talegloss.app.ui.components.Button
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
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
    // Coming back from a lesson, a review or a chat: the counts and lists may have changed.
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.onShown() }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = s.refreshing,
        onRefresh = vm::pullRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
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
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            // With nothing saved there is nothing to practise, so the action only shows when it works.
            if (due > 0) Button(onClick = onReview, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) { Text("Review now") }
            else if (saved > 0) com.talegloss.app.ui.components.OutlinedButton(onClick = onReview, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) { Text("Practice anyway") }
        }
    }
}

private data class UnitColors(val face: Color, val edge: Color, val on: Color, val tint: Color)

/** Each unit gets its own colour, cycling through the language's accent and the candy set. */
@Composable
private fun unitColors(index: Int): UnitColors {
    val c = LocalCandy.current
    val white = if (LocalDark.current) c.onAccent else Color.White
    return when (index % 4) {
        0 -> UnitColors(c.accent, c.accentEdge, c.onAccent, c.accentTint)
        1 -> UnitColors(c.gem, c.gemEdge, white, c.gemTint)
        2 -> UnitColors(c.violet, c.violetEdge, white, c.violetTint)
        else -> UnitColors(c.correct, c.correctEdge, white, c.correctTint)
    }
}

// How far each stop sits from the centre line, so the path winds.
private val WIND = listOf(0, 52, 80, 52, 0, -52, -80, -52)

/**
 * The course as a winding path. Each unit is a coloured banner followed by its lessons as big
 * round keys: gold with a tick when done, the unit's colour with a star for the next one, grey
 * for later ones. Tapping a stop shows what the lesson is and a start button.
 */
@Composable
private fun CoursePath(course: CourseDto, onLesson: (String, String, Int, Int) -> Unit, modifier: Modifier = Modifier) {
    val next = course.nextLesson?.let { it.unitIndex to it.lessonIndex }
    var selected by remember(course) { mutableStateOf(next) }
    var step = 0
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        course.units.forEach { u ->
            val colors = unitColors(u.index)
            val done = u.lessons.count { it.completed }
            Chunky(face = colors.face, edge = colors.edge, radius = 20.dp, contentAlignment = Alignment.TopStart, modifier = Modifier.fillMaxWidth().padding(top = if (u.index == 0) 0.dp else 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Unit ${u.index + 1}", style = MaterialTheme.typography.labelMedium, color = colors.on.copy(alpha = 0.85f))
                        Text(u.title, style = MaterialTheme.typography.titleLarge, color = colors.on)
                        if (u.grammar.isNotBlank()) {
                            Text(u.grammar, style = MaterialTheme.typography.bodySmall, color = colors.on.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(
                        if (done == u.lessons.size && done > 0) "Done" else "$done of ${u.lessons.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.on,
                    )
                }
            }
            u.lessons.forEach { l ->
                val key = u.index to l.lessonIndex
                val isNext = key == next
                val shift = WIND[step % WIND.size]
                step++
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.padding(top = 14.dp).offset(x = shift.dp), contentAlignment = Alignment.Center) {
                        Stop(
                            number = l.lessonIndex + 1,
                            done = l.completed,
                            next = isNext,
                            colors = colors,
                            label = "${l.title}. " + if (l.completed) "Done" else if (isNext) "Next lesson" else "Not started",
                            onClick = { selected = if (selected == key) null else key },
                        )
                        // The mascot keeps you company beside the next lesson, once its art exists.
                        if (isNext && rememberArt("mascot_read") != null) {
                            Art("mascot_read", Modifier.size(92.dp).offset(x = if (shift >= 0) (-104).dp else 104.dp))
                        }
                    }
                    AnimatedVisibility(selected == key) {
                        Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(l.title, style = MaterialTheme.typography.titleMedium)
                                if (l.focus.isNotBlank()) Text(l.focus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (l.completed && l.bestScore > 0) {
                                    Text("Best score ${(l.bestScore * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = LocalCandy.current.correct)
                                }
                                Button(
                                    onClick = { onLesson(course.language, course.level, u.index, l.lessonIndex) },
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.face, contentColor = colors.on),
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                ) { Text(if (l.completed) "Practice again" else "Start lesson") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One lesson on the path: a round key that presses down. */
@Composable
private fun Stop(number: Int, done: Boolean, next: Boolean, colors: UnitColors, label: String, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val face = when { done -> candy.sun; next -> colors.face; else -> scheme.surfaceContainerHigh }
    val edge = when { done -> candy.sunEdge; next -> colors.edge; else -> scheme.surfaceContainerHighest }
    val on = when { done -> candy.onSun; next -> colors.on; else -> scheme.onSurfaceVariant }
    // The next lesson breathes a little, so the eye lands on it.
    val pulse = rememberInfiniteTransition(label = "next")
    val breath by pulse.animateFloat(1f, 1.07f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "breath")
    Box(contentAlignment = Alignment.Center) {
        if (next) {
            Box(Modifier.size(96.dp).scale(breath).clip(CircleShape).background(colors.tint))
        }
        Chunky(
            face = face, edge = edge, onClick = onClick, radius = 36.dp, lip = 6.dp,
            modifier = Modifier.size(width = 72.dp, height = 78.dp).semantics { contentDescription = label },
        ) {
            when {
                done -> Icon(Icons.Filled.Check, contentDescription = null, tint = on, modifier = Modifier.size(34.dp))
                next -> Icon(Icons.Filled.Star, contentDescription = null, tint = on, modifier = Modifier.size(36.dp))
                else -> Text("$number", style = MaterialTheme.typography.headlineSmall, color = on)
            }
        }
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
                    modifier = Modifier.width(120.dp).height(124.dp),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        // A small scene for the situation, once its artwork exists; an icon until then.
                        if (rememberArt("scene_" + sc.key) != null) Art("scene_" + sc.key, Modifier.size(60.dp))
                        else Icon(sc.icon, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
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
            com.talegloss.app.ui.components.OutlinedButton(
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
