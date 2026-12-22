package com.talegloss.app.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.talegloss.app.MainActivity
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.api.LearningProgressDto
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.reminderStore: DataStore<Preferences> by preferencesDataStore("reminder")

data class ReminderPrefs(val on: Boolean = false, val hour: Int = 19, val minute: Int = 0)

/** How long until the next [hour]:[minute] on the clock of [now], always in the future. */
internal fun untilNext(now: ZonedDateTime, hour: Int, minute: Int): Duration {
    val today = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
    val next = if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(now.zone)
    return Duration.between(now, next)
}

/** Nobody needs reminding on a day whose goal is already reached. Old numbers say nothing about today. */
internal fun worthReminding(p: LearningProgressDto?, current: Boolean): Boolean =
    p == null || !current || p.dailyGoal <= 0 || p.todayXp < p.dailyGoal

/** One quiet reminder a day, at a time the learner picks. Off until they turn it on. */
@Singleton
class Reminder @Inject constructor(@ApplicationContext private val context: Context) {
    val prefs: Flow<ReminderPrefs> = context.reminderStore.data.map { ReminderPrefs(it[ON] ?: false, it[HOUR] ?: 19, it[MINUTE] ?: 0) }

    suspend fun set(prefs: ReminderPrefs) {
        context.reminderStore.edit {
            it[ON] = prefs.on
            it[HOUR] = prefs.hour
            it[MINUTE] = prefs.minute
        }
        schedule(prefs)
    }

    fun schedule(prefs: ReminderPrefs) {
        val work = WorkManager.getInstance(context)
        if (!prefs.on) {
            work.cancelUniqueWork(NAME)
            return
        }
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(untilNext(ZonedDateTime.now(), prefs.hour, prefs.minute))
            .build()
        work.enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /** Whether Android would show it. */
    fun allowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    @android.annotation.SuppressLint("MissingPermission") // allowed() is checked first
    fun show(progress: LearningProgressDto?, reading: String?) {
        if (!allowed()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.reminder_title), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val due = progress?.reviewsDue ?: 0
        val lines = listOfNotNull(
            reading?.let { context.getString(R.string.reminder_reading, it) },
            if (due > 0) context.resources.getQuantityString(R.plurals.lang_due, due, due) + "." else null,
        )
        val open = if (reading == null && due > 0) MainActivity.openReview(context) else MainActivity.openApp(context)
        val note = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(if ((progress?.streakDays ?: 0) > 1) R.string.reminder_streak else R.string.reminder_time, progress?.streakDays ?: 0))
            .setContentText(lines.joinToString(" ").ifEmpty { context.getString(R.string.reminder_plain) })
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID, note)
    }

    private companion object {
        const val NAME = "reminder"
        const val CHANNEL = "reminder"
        const val ID = 41
        val ON = booleanPreferencesKey("on")
        val HOUR = intPreferencesKey("hour")
        val MINUTE = intPreferencesKey("minute")
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Needs {
        fun reminder(): Reminder
        fun account(): AccountRepository
        fun books(): BooksRepository
    }

    override suspend fun doWork(): Result {
        val needs = EntryPointAccessors.fromApplication(applicationContext, Needs::class.java)
        val reminder = needs.reminder()
        val prefs = reminder.prefs.first()
        if (!prefs.on) return Result.success()
        if (needs.account().signedIn()) {
            val language = needs.account().currentLanguage()
            val progress = runCatching { needs.books().learningProgress(language) }.getOrNull()
            if (worthReminding(progress, current = !needs.account().offline.value)) {
                val reading = needs.books().savedBooks().filter { it.language == language && it.progress != null && !it.progress.atEnd }
                    .maxByOrNull { it.progress?.updatedAt.orEmpty() }?.title
                reminder.show(progress, reading)
            }
        }
        reminder.schedule(prefs) // tomorrow's
        return Result.success()
    }
}
