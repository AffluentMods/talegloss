package com.talegloss.app.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.ui.graphics.vector.ImageVector
import com.talegloss.app.R
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data object LibraryRoute
@Serializable data object TranslateRoute
@Serializable data object LearnRoute
@Serializable data object ProfileRoute
@Serializable data class TutorChatRoute(val id: String)
@Serializable data class BookRoute(val id: String)
@Serializable data object CreateBookRoute
@Serializable data object ReviewRoute
@Serializable data class PracticeRoute(val text: String, val language: String)
@Serializable data class LessonRoute(val language: String, val level: String, val unit: Int, val index: Int)
@Serializable data class ReaderRoute(val bookId: String, val chapter: Int = -1)

enum class TopLevel(
    val route: Any,
    @StringRes val label: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    /** Milestone in which the screen becomes real. Shown on its placeholder. */
    val arrives: Int,
) {
    Home(HomeRoute, R.string.tab_home, Icons.Outlined.Home, Icons.Filled.Home, 1),
    Library(LibraryRoute, R.string.tab_library, Icons.AutoMirrored.Outlined.MenuBook, Icons.AutoMirrored.Filled.MenuBook, 3),
    Translate(TranslateRoute, R.string.tab_translate, Icons.Outlined.Translate, Icons.Filled.Translate, 2),
    Learn(LearnRoute, R.string.tab_learn, Icons.Outlined.School, Icons.Filled.School, 7),
    Profile(ProfileRoute, R.string.tab_profile, Icons.Outlined.Person, Icons.Filled.Person, 1),
}
