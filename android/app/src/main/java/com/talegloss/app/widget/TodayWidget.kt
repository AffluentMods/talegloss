package com.talegloss.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.talegloss.app.MainActivity
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.AppScope
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.ui.theme.LanguageLook
import com.talegloss.app.ui.theme.Languages
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.launch

/** What the home-screen widget says. */
internal data class WidgetFacts(
    val bookId: String?,
    val title: String?,
    val chapter: Int,
    val chapters: Int,
    val percent: Int,
    val due: Int,
    val streak: Int,
)

internal fun widgetFacts(books: List<BookDto>, progress: LearningProgressDto?, language: String?): WidgetFacts {
    val book = books
        .filter { (language == null || it.language == language) && it.status == "ready" && it.progress != null && !it.progress.atEnd }
        .maxByOrNull { it.progress?.updatedAt.orEmpty() }
    return WidgetFacts(
        bookId = book?.id,
        title = book?.title,
        chapter = (book?.progress?.chapterIndex ?: 0) + 1,
        chapters = book?.chapterCount ?: 0,
        percent = ((book?.progress?.percent ?: 0f) * 100).toInt(),
        due = progress?.reviewsDue ?: 0,
        streak = progress?.streakDays ?: 0,
    )
}

/** The least height, in dp, for the title with the buttons, and for everything. */
internal data class WidgetHeights(val buttons: Float, val whole: Float)

/** Padding, bar and buttons keep their size; the lines of text grow with the phone's text size. */
internal fun widgetHeights(fontScale: Float) = WidgetHeights(buttons = 90f + 23f * fontScale, whole = 106f + 41f * fontScale)

/** Draws the widget from what is saved on the phone, so it never waits for the server. */
@Singleton
class TodayWidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val account: AccountRepository,
    private val books: BooksRepository,
    private val app: AppScope,
) {
    fun refresh() {
        app.launch { draw() }
    }

    suspend fun draw() {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val name = ComponentName(context, TodayWidget::class.java)
        if (manager.getAppWidgetIds(name).isEmpty()) return
        val signedIn = account.signedIn()
        val language = if (signedIn) account.currentLanguage() else null
        val facts = if (signedIn) widgetFacts(books.savedBooks(), books.savedProgress(language), language) else widgetFacts(emptyList(), null, null)
        val look = Languages.look(language)
        val whole = views(facts, signedIn, look)
        if (Build.VERSION.SDK_INT < 31) return manager.updateAppWidget(name, whole)
        // The launcher picks the tallest one that fits: a landscape home screen leaves little height.
        val heights = widgetHeights(context.resources.configuration.fontScale)
        fun size(height: Float) = SizeF(100f, height)
        manager.updateAppWidget(
            name,
            RemoteViews(
                mapOf(
                    size(1f) to views(facts, signedIn, look).apply { setViewVisibility(R.id.widget_buttons, View.GONE) },
                    size(heights.buttons) to views(facts, signedIn, look).apply {
                        setInt(R.id.widget_title, "setMaxLines", 1)
                        setViewVisibility(R.id.widget_note, View.GONE)
                        setViewVisibility(R.id.widget_progress, View.GONE)
                    },
                    size(heights.whole) to whole,
                ),
            ),
        )
    }

    private fun tap(intent: Intent) = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** The accent of the language being learned, as in the app. */
    @RequiresApi(31)
    private fun RemoteViews.paint(look: LanguageLook) {
        fun tint(id: Int, method: String, light: Color, dark: Color) =
            setColorStateList(id, method, ColorStateList.valueOf(light.toArgb()), ColorStateList.valueOf(dark.toArgb()))
        tint(R.id.widget_read, "setBackgroundTintList", look.light, look.dark)
        tint(R.id.widget_review, "setBackgroundTintList", look.lightTint, look.darkTint)
        tint(R.id.widget_progress, "setProgressTintList", look.light, look.dark)
        tint(R.id.widget_progress, "setProgressBackgroundTintList", look.lightTint, look.darkTint)
    }

    private fun views(f: WidgetFacts, signedIn: Boolean, look: LanguageLook) = RemoteViews(context.packageName, R.layout.widget_today).apply {
        if (Build.VERSION.SDK_INT >= 31) paint(look) // older launchers keep the plain blue
        val res = context.resources
        setTextViewText(R.id.widget_title, f.title ?: context.getString(if (signedIn) R.string.widget_no_book else R.string.widget_signed_out))
        setViewVisibility(R.id.widget_progress, if (f.bookId != null) View.VISIBLE else View.GONE)
        setProgressBar(R.id.widget_progress, 100, f.percent, false)
        val facts = listOfNotNull(
            if (f.bookId != null) context.getString(R.string.reader_chapter_of, f.chapter, f.chapters) else null,
            if (f.streak > 0) context.getString(R.string.widget_day, f.streak) else null,
        )
        setTextViewText(R.id.widget_note, facts.joinToString(", "))
        setViewVisibility(R.id.widget_note, if (facts.isEmpty()) View.GONE else View.VISIBLE)
        setTextViewText(R.id.widget_read, context.getString(if (f.bookId != null) R.string.home_keep_reading else R.string.widget_open))
        setViewVisibility(R.id.widget_review, if (f.due > 0) View.VISIBLE else View.GONE)
        setTextViewText(R.id.widget_review, res.getQuantityString(R.plurals.home_review_count, f.due, f.due))
        val read = tap(f.bookId?.let { MainActivity.openBook(context, it) } ?: MainActivity.openApp(context))
        setOnClickPendingIntent(R.id.widget_root, read)
        setOnClickPendingIntent(R.id.widget_read, read)
        setOnClickPendingIntent(R.id.widget_review, tap(MainActivity.openReview(context)))
    }
}

/** The home-screen widget: the book you are in, and the words waiting. */
class TodayWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val work = OneTimeWorkRequestBuilder<TodayWidgetWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork("widget", ExistingWorkPolicy.REPLACE, work)
        val fresh = OneTimeWorkRequestBuilder<TodayWidgetWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .addTag(TodayWidgetWorker.FRESH)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("widget-fresh", ExistingWorkPolicy.REPLACE, fresh)
    }
}

/** Draws at once from the phone; tagged [FRESH], asks the server first. */
class TodayWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Needs {
        fun updater(): TodayWidgetUpdater
        fun account(): AccountRepository
        fun books(): BooksRepository
    }

    override suspend fun doWork(): Result {
        val needs = EntryPointAccessors.fromApplication(applicationContext, Needs::class.java)
        if (FRESH in tags && needs.account().signedIn()) {
            runCatching {
                needs.books().books()
                needs.books().learningProgress(needs.account().currentLanguage())
            }
        }
        needs.updater().draw()
        return Result.success()
    }

    companion object {
        const val FRESH = "fresh"
    }
}
