package com.talegloss.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import com.talegloss.app.data.AppLink
import com.talegloss.app.ui.player.MiniPlayer
import com.talegloss.app.ui.player.PlayerSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.auth.AuthScreen
import com.talegloss.app.ui.components.AppActions
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.LanguageSheet
import com.talegloss.app.ui.components.LanguagesViewModel
import com.talegloss.app.ui.components.LocalAppActions
import com.talegloss.app.ui.components.pageWidth
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.components.upToScale
import com.talegloss.app.ui.home.HomeScreen
import com.talegloss.app.ui.learn.LearnScreen
import com.talegloss.app.ui.learn.LessonScreen
import com.talegloss.app.ui.learn.LiveTalkScreen
import com.talegloss.app.ui.learn.PracticeScreen
import com.talegloss.app.ui.learn.ReviewScreen
import com.talegloss.app.ui.learn.TalkScreen
import com.talegloss.app.ui.learn.TutorChatScreen
import com.talegloss.app.ui.library.BookScreen
import com.talegloss.app.ui.library.CreateBookScreen
import com.talegloss.app.ui.library.LibraryScreen
import com.talegloss.app.ui.notebook.EntryScreen
import com.talegloss.app.ui.notebook.NotebookScreen
import com.talegloss.app.ui.profile.MemoryScreen
import com.talegloss.app.ui.profile.ProfileScreen
import com.talegloss.app.ui.reader.ReaderScreen
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.TaleGlossTheme
import com.talegloss.app.ui.translate.TranslateScreen

@Composable
fun TaleGlossRoot(vm: AppViewModel = hiltViewModel()) {
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    val language by vm.language.collectAsStateWithLifecycle()
    TaleGlossTheme(language = language) {
        // Surface supplies the theme's background and content colour to every screen.
        Surface(color = MaterialTheme.colorScheme.background) {
            when (signedIn) {
                // Reading the stored session: the mascot waits in the middle instead of a blank
                // frame, and the sign-in screen never flashes.
                null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Art("mascot_wave", Modifier.size(160.dp))
                }
                false -> AuthScreen()
                true -> MainTabs()
            }
        }
    }
}

private fun NavHostController.toTab(route: Any) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun MainTabs(vm: AppViewModel = hiltViewModel(), languages: LanguagesViewModel = hiltViewModel()) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination
    val shared by vm.sharedText.collectAsStateWithLifecycle()
    val me by languages.me.collectAsStateWithLifecycle()
    val catalog by languages.catalog.collectAsStateWithLifecycle()
    val busy by languages.busy.collectAsStateWithLifecycle()
    val langError by languages.error.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf(false) }

    val onTopLevel = current == null || TopLevel.entries.any { tab -> current.hasRoute(tab.route::class) }
    val immersive = current?.hasRoute(ReaderRoute::class) == true || current?.hasRoute(BookRoute::class) == true

    // Text shared from another app opens Look up, which picks it up. An open one is reused.
    LaunchedEffect(shared) {
        if (shared != null) nav.navigate(LookUpRoute) { launchSingleTop = true }
    }

    val link by vm.link.collectAsStateWithLifecycle()
    val playing by vm.player.collectAsStateWithLifecycle()
    var player by rememberSaveable { mutableStateOf(false) }
    // The narration's own controls are out of the way where the screen has its own sound or microphone.
    val quiet = current != null && listOf(ReaderRoute::class, LiveTalkRoute::class, PracticeRoute::class, LessonRoute::class, ReviewRoute::class, TutorChatRoute::class).any { current.hasRoute(it) }
    LaunchedEffect(link, current == null) {
        if (current == null) return@LaunchedEffect // the graph isn't there yet
        when (val l = link) {
            is AppLink.Book -> nav.navigate(ReaderRoute(l.id)) { launchSingleTop = true; popUpTo<ReaderRoute> { inclusive = true } }
            AppLink.Review -> nav.navigate(ReviewRoute) { launchSingleTop = true }
            AppLink.Playing -> if (playing.book != null && !quiet) player = true
            null -> return@LaunchedEffect
        }
        vm.linkFollowed()
    }
    val level = me?.languages?.firstOrNull { it.language == me?.language }?.cefrLevel
    val actions = AppActions(
        openLanguages = { languages.load(); sheet = true },
        openProfile = { nav.navigate(ProfileRoute) { launchSingleTop = true } },
        currentLevel = level,
        openLookUp = { nav.navigate(LookUpRoute) { launchSingleTop = true } },
        initials = me?.displayName?.split(' ')?.filter { it.isNotBlank() }?.take(2)?.joinToString("") { it.take(1).uppercase() }.orEmpty(),
    )

    CompositionLocalProvider(LocalAppActions provides actions) {
        Scaffold(
            bottomBar = {
                Column {
                    if (playing.book != null && !quiet) {
                        MiniPlayer(playing, vm::togglePlay, { player = true }, vm::stopPlaying, if (onTopLevel) Modifier else Modifier.navigationBarsPadding())
                    }
                    AnimatedVisibility(
                        onTopLevel,
                        enter = slideInVertically { it } + fadeIn(),
                        exit = slideOutVertically { it } + fadeOut(),
                    ) {
                        TabBar(
                            isSelected = { tab -> current?.hierarchy?.any { it.hasRoute(tab.route::class) } == true },
                            onSelect = { nav.toTab(it.route) },
                        )
                    }
                }
            },
        ) { padding ->
            // On a tablet the pages stay a readable width, in the middle. The book page sees to its own.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                NavHost(
                    nav,
                    startDestination = HomeRoute,
                    // Pushed screens still add their own system bar padding; consuming what the
                    // Scaffold already applied keeps those calls from doubling the gap.
                    modifier = when {
                        !immersive -> Modifier.padding(padding).consumeWindowInsets(padding).pageWidth().fillMaxHeight()
                        // The book page runs under the status bar but ends above the mini player.
                        playing.book != null && !quiet -> PaddingValues(bottom = padding.calculateBottomPadding()).let { Modifier.padding(it).consumeWindowInsets(it) }
                        else -> Modifier
                    },
                ) {
                    composable<HomeRoute> {
                        HomeScreen(
                            onOpenBook = { id, ch -> nav.navigate(ReaderRoute(id, ch)) },
                            onListen = { id, ch -> nav.navigate(ReaderRoute(id, ch, listen = true)) },
                            onBookDetails = { nav.navigate(BookRoute(it)) },
                            onReview = { nav.navigate(ReviewRoute) },
                            onLesson = { lang, lvl, unit, index -> nav.navigate(LessonRoute(lang, lvl, unit, index)) },
                            onLibrary = { nav.toTab(LibraryRoute) },
                            onCreate = { nav.navigate(CreateBookRoute()) },
                            onTalk = { nav.toTab(TalkRoute) },
                            onOpenChat = { nav.navigate(TutorChatRoute(it)) },
                        )
                    }
                    composable<LibraryRoute> {
                        LibraryScreen(
                            onOpenBook = { nav.navigate(BookRoute(it)) },
                            onRead = { id, ch -> nav.navigate(ReaderRoute(id, ch)) },
                            onCreate = { nav.navigate(CreateBookRoute()) },
                        )
                    }
                    composable<CreateBookRoute> {
                        CreateBookScreen(
                            onBack = { nav.popBackStack() },
                            // The form leaves the back stack, so Back from the new book never returns to it.
                            onCreated = { id -> nav.navigate(BookRoute(id)) { popUpTo<CreateBookRoute> { inclusive = true } } },
                        )
                    }
                    composable<BookRoute> {
                        BookScreen(
                            onBack = { nav.popBackStack() },
                            onRead = { nav.navigate(it) },
                            onSequel = { b -> nav.navigate(CreateBookRoute(b.id, b.title)) },
                        )
                    }
                    composable<ReaderRoute> {
                        ReaderScreen(onBack = { nav.popBackStack() }, onPractice = { text, lang -> nav.navigate(PracticeRoute(text, lang)) })
                    }
                    composable<PracticeRoute> { PracticeScreen(onBack = { nav.popBackStack() }) }
                    composable<LookUpRoute> {
                        TranslateScreen(onBack = { nav.popBackStack() }, onPractice = { text, lang -> nav.navigate(PracticeRoute(text, lang)) })
                    }
                    composable<LearnRoute> {
                        LearnScreen(
                            onReview = { nav.navigate(ReviewRoute) },
                            onLesson = { lang, lvl, unit, index -> nav.navigate(LessonRoute(lang, lvl, unit, index)) },
                        )
                    }
                    composable<TalkRoute> {
                        TalkScreen(
                            onOpenChat = { nav.navigate(TutorChatRoute(it)) },
                            onTalk = { scenario, mode -> nav.navigate(LiveTalkRoute("new", scenario, mode)) },
                        )
                    }
                    composable<ReviewRoute> { ReviewScreen(onBack = { nav.popBackStack() }) }
                    composable<LessonRoute> {
                        LessonScreen(
                            onClose = { nav.popBackStack() },
                            onNext = { lang, lvl, unit, index ->
                                nav.navigate(LessonRoute(lang, lvl, unit, index)) { popUpTo<LessonRoute> { inclusive = true } }
                            },
                        )
                    }
                    composable<TutorChatRoute> {
                        TutorChatScreen(
                            onBack = { nav.popBackStack() },
                            onTalk = { id -> nav.navigate(LiveTalkRoute(id)) { popUpTo<TutorChatRoute> { inclusive = true } } },
                        )
                    }
                    composable<LiveTalkRoute> {
                        LiveTalkScreen(
                            onEnd = { nav.popBackStack() },
                            onType = { id -> nav.navigate(TutorChatRoute(id)) { popUpTo<LiveTalkRoute> { inclusive = true } } },
                        )
                    }
                    composable<ProfileRoute> {
                        ProfileScreen(
                            onBack = { nav.popBackStack() },
                            onLanguages = actions.openLanguages,
                            onMemory = { nav.navigate(MemoryRoute) },
                        )
                    }
                    composable<MemoryRoute> { MemoryScreen(onBack = { nav.popBackStack() }) }
                    composable<NotebookRoute> {
                        NotebookScreen(
                            onOpen = { nav.navigate(EntryRoute(it)) },
                            onNew = { kind, hand -> nav.navigate(EntryRoute("new", kind, hand)) },
                        )
                    }
                    composable<EntryRoute> {
                        EntryScreen(
                            onBack = { nav.popBackStack() },
                            onOpen = { id -> nav.navigate(EntryRoute(id)) },
                        )
                    }
                }
            }
        }

        if (player) PlayerSheet(onDismiss = { player = false }, onRead = { id, ch -> nav.navigate(ReaderRoute(id, ch)) })
        if (sheet) {
            LanguageSheet(
                me = me,
                catalog = catalog,
                busy = busy,
                error = langError,
                // Closed only once the change went through, so a failure stays visible in the sheet.
                onSwitch = { code -> languages.switchTo(code) { sheet = false } },
                onAdd = { code, level -> languages.add(code, level) { sheet = false } },
                onDismiss = { sheet = false },
            )
        }
    }
}

/**
 * The tab bar: small pictures in grey, and the open tab's in colour with a line under its name.
 */
@Composable
private fun TabBar(isSelected: (TopLevel) -> Boolean, onSelect: (TopLevel) -> Unit) {
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    // Five names share the width of the phone, so they stop growing before they get cut off.
    val label = MaterialTheme.typography.labelSmall.upToScale(1.15f)
    Column(Modifier.background(MaterialTheme.colorScheme.background), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalDivider(color = candy.line)
        Row(Modifier.pageWidth().navigationBarsPadding().selectableGroup().padding(horizontal = 4.dp)) {
            TopLevel.entries.forEach { tab ->
                val selected = isSelected(tab)
                val name = "tab_" + tab.art
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) })
                        .padding(top = 8.dp, bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val pop by animateFloatAsState(if (selected) 1f else 0.94f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium), label = "tab")
                    if (rememberArt(name) != null) Art(name, Modifier.size(30.dp).scale(pop).alpha(if (selected) 1f else 0.75f), grey = !selected)
                    else Icon(
                        if (selected) tab.selectedIcon else tab.icon,
                        contentDescription = null,
                        tint = if (selected) candy.accentText else soft,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        stringResource(tab.label),
                        style = label,
                        color = if (selected) candy.accentText else soft,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .drawBehind {
                                if (selected) drawRect(candy.accentText, topLeft = Offset(0f, size.height + 1.dp.toPx()), size = Size(size.width, 2.dp.toPx()))
                            }
                            .padding(bottom = 1.dp),
                    )
                }
            }
        }
    }
}
