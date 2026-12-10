package com.kisaanmadad.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kisaanmadad.app.MainActivity
import com.kisaanmadad.app.R
import com.kisaanmadad.app.data.remote.ApiException
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.Session
import java.util.concurrent.TimeUnit

/**
 * Background price-alert check. Every [Session.alertIntervalHours] (while connected) it asks the
 * server for notifications, which makes the server evaluate the user's alert rules against the
 * latest AMIS reports, and shows each new one as an Android notification exactly once.
 */
class AlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        Session.init(applicationContext)
        KisaanApi.init(applicationContext)
        if (!Session.isSignedIn || !Session.notificationsEnabled) return Result.success()
        val items = try {
            Sync.loadNotifications()
        } catch (e: ApiException) {
            return if (e.code == "NETWORK") Result.retry() else Result.success()
        }
        if (AppState.servedFromCache) return Result.retry()
        val shown = Session.shownNotificationIds
        val fresh = items.filter { !it.read && it.id.toString() !in shown }
        fresh.forEach { show(applicationContext, it.id.toInt(), it.title, it.body) }
        Session.shownNotificationIds = shown + fresh.map { it.id.toString() }
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "price_alerts"
        private const val PERIODIC = "price-alert-check"
        val Intervals = listOf(6, 12, 24)

        fun label(hours: Int) = "Every $hours hours"

        /** (Re)schedules the periodic check with the current interval. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<AlertWorker>(Session.alertIntervalHours.toLong(), TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Runs one check now (used after sign-in and when a rule is added). */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "price-alert-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<AlertWorker>().build(),
            )
        }

        private fun show(context: Context, id: Int, title: String, body: String) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Price alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Alerts from your mandi price rules"
                    },
                )
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(id, notification)
        }
    }
}
