package com.talegloss.app.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
import com.talegloss.app.R
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data object LibraryRoute
/** The translator, opened over a tab from the header or by text shared from another app. */
@Serializable data object LookUpRoute
@Serializable data object TalkRoute
@Serializable data object LearnRoute
@Serializable data object ProfileRoute
@Serializable data object NotebookRoute
@Serializable data object MemoryRoute
/** A notebook entry; id "new" starts one of the given kind, optionally handwritten. */
@Serializable data class EntryRoute(val id: String, val kind: String = "journal", val handwrite: Boolean = false)
@Serializable data class TutorChatRoute(val id: String)
/** A spoken conversation; id "new" starts one with the given scenario and corrections. */
@Serializable data class LiveTalkRoute(val id: String, val scenario: String = "free", val correctionMode: String = "important")
@Serializable data class BookRoute(val id: String)
/** The form for a new story; with [sequelOf], the next book after that one. */
@Serializable data class CreateBookRoute(val sequelOf: String = "", val title: String = "")
@Serializable data object ReviewRoute
@Serializable data class PracticeRoute(val text: String, val language: String)
@Serializable data class LessonRoute(val language: String, val level: String, val unit: Int, val index: Int)
/**
 * [listen] starts the narration from the saved position as soon as the chapter opens. [sentence]
 * opens there, for a bookmark. [reread] makes this the place, although it is further back.
 */
@Serializable data class ReaderRoute(
    val bookId: String,
    val chapter: Int = -1,
    val listen: Boolean = false,
    val sentence: String = "",
    val reread: Boolean = false,
)

/** The tabs. Profile is reached from the header on every tab, not from the bar. */
enum class TopLevel(
    val route: Any,
    @StringRes val label: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    /** Which tab picture to show: art_tab_<art>. */
    val art: String,
) {
    Home(HomeRoute, R.string.tab_home, Icons.Outlined.WbSunny, Icons.Filled.WbSunny, "home"),
    Library(LibraryRoute, R.string.tab_library, Icons.AutoMirrored.Outlined.LibraryBooks, Icons.AutoMirrored.Filled.LibraryBooks, "library"),
    Learn(LearnRoute, R.string.tab_learn, Icons.Outlined.AutoStories, Icons.Filled.AutoStories, "learn"),
    Talk(TalkRoute, R.string.tab_talk, Icons.Outlined.Forum, Icons.Filled.Forum, "translate"),
    Notebook(NotebookRoute, R.string.tab_notebook, Icons.Outlined.EditNote, Icons.Filled.EditNote, "notebook"),
}
