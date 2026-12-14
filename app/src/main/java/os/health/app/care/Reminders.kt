package os.health.app.care

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import os.health.app.MainActivity
import os.health.app.R
import os.health.app.data.Repo
import os.health.core.care.CareSchedule
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Only approved due reminders notify. One local notification on the due date, never repeated
 * unless snoozed, with generic lock screen text. Nothing about trends, AI, missed logging or jobs.
 */
object Reminders {
    private const val CHANNEL = "reminders"
    private const val PREFS = "reminder_state" // holds only random ids and dates, no health data

    private fun key(id: String, day: String) = "fired:$id:$day"

    fun schedule(ctx: Context, repo: Repo, id: String, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val item = repo.db.care().item(id) ?: return cancel(ctx, id)
        val core = repo.toCore(item)
        val at = CareSchedule.reminderTime(core, repo.zone) ?: return cancel(ctx, id)
        val day = at.toLocalDate().toString()
        if (prefs(ctx).getBoolean(key(id, day), false)) return // already shown for this date
        val delay = maxOf(0L, at.toInstant().toEpochMilli() - ZonedDateTime.now(repo.zone).toInstant().toEpochMilli())
        val req = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("id" to id, "day" to day, "he" to (repo.vault.meta.language == "he")))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("care-$id", policy, req)
    }

    fun cancel(ctx: Context, id: String) { WorkManager.getInstance(ctx).cancelUniqueWork("care-$id") }

    /** App-open reconciliation after reboot, timezone change or restore. */
    fun reconcile(ctx: Context, repo: Repo) {
        repo.db.care().all().forEach { if (it.done) cancel(ctx, it.id) else schedule(ctx, repo, it.id, ExistingWorkPolicy.REPLACE) }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    class ReminderWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
        override fun doWork(): Result {
            val id = inputData.getString("id") ?: return Result.success()
            val day = inputData.getString("day") ?: return Result.success()
            val p = prefs(applicationContext)
            if (p.getBoolean(key(id, day), false)) return Result.success()
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(applicationContext,
                    android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return Result.success() // permission denied is respected; the item still shows in the app
            }
            val he = inputData.getBoolean("he", true)
            val nm = applicationContext.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, if (he) "תזכורות" else "Reminders", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(applicationContext, 0, Intent(applicationContext, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = if (he) "יש לך תזכורת ב־Health OS" else "You have a reminder in Health OS"
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Health OS").setContentText(text)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(NotificationCompat.Builder(applicationContext, CHANNEL).setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle("Health OS").setContentText(text).build())
                .setContentIntent(open).setAutoCancel(true).build()
            NotificationManagerCompat.from(applicationContext).notify(id.hashCode(), n)
            p.edit().putBoolean(key(id, day), true).apply()
            return Result.success()
        }
    }
}
