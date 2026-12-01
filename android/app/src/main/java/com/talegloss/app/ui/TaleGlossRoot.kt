package com.talegloss.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.talegloss.app.ui.auth.AuthScreen
import androidx.compose.runtime.LaunchedEffect
import com.talegloss.app.ui.home.HomeScreen
import com.talegloss.app.ui.learn.LearnScreen
import com.talegloss.app.ui.learn.LessonScreen
import com.talegloss.app.ui.learn.PracticeScreen
import com.talegloss.app.ui.learn.ReviewScreen
import com.talegloss.app.ui.learn.TutorChatScreen
import com.talegloss.app.ui.translate.TranslateScreen
import com.talegloss.app.ui.library.BookScreen
import com.talegloss.app.ui.library.CreateBookScreen
import com.talegloss.app.ui.library.LibraryScreen
import com.talegloss.app.ui.reader.ReaderScreen
import com.talegloss.app.ui.profile.ProfileScreen

@Composable
fun TaleGlossRoot(vm: AppViewModel = hiltViewModel()) {
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    when (signedIn) {
        null -> Box(Modifier.fillMaxSize()) // reading stored session; avoids flashing the sign-in screen
        false -> AuthScreen()
        true -> MainTabs()
    }
}

@Composable
private fun MainTabs(vm: AppViewModel = hiltViewModel()) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination
    val shared by vm.sharedText.collectAsStateWithLifecycle()
    // Tabs only on the five main screens; the reader draws edge to edge and handles its own insets.
    val onTopLevel = current == null || TopLevel.entries.any { tab -> current.hasRoute(tab.route::class) }
    val immersive = current?.hasRoute(ReaderRoute::class) == true

    // Text shared from another app opens the translator, which picks it up.
    LaunchedEffect(shared) {
        if (shared != null) nav.navigate(TranslateRoute) { launchSingleTop = true }
    }

    Scaffold(
        bottomBar = {
            if (onTopLevel) NavigationBar {
                TopLevel.entries.forEach { tab ->
                    val selected = current?.hierarchy?.any { it.hasRoute(tab.route::class) } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = HomeRoute, modifier = if (immersive) Modifier else Modifier.padding(padding)) {
            composable<HomeRoute> {
                HomeScreen(
                    onTranslate = { nav.navigate(TranslateRoute) },
                    onOpenBook = { id, ch -> nav.navigate(ReaderRoute(id, ch)) },
                    onReview = { nav.navigate(ReviewRoute) },
                    onLibrary = {
                        nav.navigate(LibraryRoute) {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable<LibraryRoute> {
                LibraryScreen(onOpenBook = { nav.navigate(BookRoute(it)) }, onCreate = { nav.navigate(CreateBookRoute) })
            }
            composable<CreateBookRoute> {
                CreateBookScreen(
                    onBack = { nav.popBackStack() },
                    onCreated = { id ->
                        nav.navigate(BookRoute(id)) { popUpTo(LibraryRoute) }
                    },
                )
            }
            composable<BookRoute> {
                BookScreen(onBack = { nav.popBackStack() }, onRead = { id, ch -> nav.navigate(ReaderRoute(id, ch)) })
            }
            composable<ReaderRoute> {
                ReaderScreen(onBack = { nav.popBackStack() }, onPractice = { text, lang -> nav.navigate(PracticeRoute(text, lang)) })
            }
            composable<PracticeRoute> { PracticeScreen(onBack = { nav.popBackStack() }) }
            composable<TranslateRoute> { TranslateScreen() }
            composable<LearnRoute> {
                LearnScreen(
                    onOpenChat = { nav.navigate(TutorChatRoute(it)) },
                    onReview = { nav.navigate(ReviewRoute) },
                    onLesson = { lang, level, unit, index -> nav.navigate(LessonRoute(lang, level, unit, index)) },
                )
            }
            composable<ReviewRoute> { ReviewScreen(onBack = { nav.popBackStack() }) }
            composable<LessonRoute> { LessonScreen(onClose = { nav.popBackStack() }) }
            composable<TutorChatRoute> { TutorChatScreen(onBack = { nav.popBackStack() }) }
            composable<ProfileRoute> { ProfileScreen() }
        }
    }
}
