package com.talegloss.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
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
        manager.updateAppWidget(name, views(facts, signedIn))
    }

    private fun tap(intent: Intent) = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun views(f: WidgetFacts, signedIn: Boolean) = RemoteViews(context.packageName, R.layout.widget_today).apply {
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
