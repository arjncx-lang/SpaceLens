package com.simple.storage

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.util.concurrent.Executors

class CleanSchedulerService : JobService() {

    companion object {
        private const val JOB_ID = 4201
        private const val PREFS = "spacelens_schedule"
        private const val KEY_MODE = "schedule_mode" // 0 = Off, 1 = Daily, 2 = Weekly
        private const val CHANNEL_ID = "spacelens_cleaner"

        fun getMode(context: Context): Int =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MODE, 0)

        fun setMode(context: Context, mode: Int) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_MODE, mode).apply()

            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (mode == 0) {
                scheduler.cancel(JOB_ID)
                return
            }

            val intervalMs = if (mode == 1) 24L * 60L * 60L * 1000L else 7L * 24L * 60L * 60L * 1000L
            val job = JobInfo.Builder(
                JOB_ID,
                ComponentName(context, CleanSchedulerService::class.java)
            )
                .setPeriodic(intervalMs)
                .setPersisted(true)
                .setRequiresBatteryNotLow(true)
                .build()
            scheduler.schedule(job)
        }
    }

    private val executor = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters?): Boolean {
        executor.execute {
            var freed = 0L
            var cleaned = 0
            try {
                val caches = StorageScanner.findExternalCaches()
                for (c in caches) {
                    val f = File(c.path)
                    if (f.exists() && f.deleteRecursively()) {
                        freed += c.sizeBytes
                        cleaned++
                    }
                }
                if (ShizukuHelper.hasPermission()) {
                    ShizukuHelper.trimAllCachesSilently()
                }
            } catch (_: Exception) {
            }
            postSummaryNotification(cleaned, freed)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        executor.shutdownNow()
        return false
    }

    private fun postSummaryNotification(cleaned: Int, freed: Long) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "SpaceLens Scheduled Clean",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
            val openIntent = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                android.app.Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                android.app.Notification.Builder(this)
            }
            val msg = if (cleaned > 0) {
                "Cleaned $cleaned external cache folders (${StorageScanner.formatBytes(freed)})"
            } else {
                "Scheduled storage check complete"
            }
            val notif = builder
                .setSmallIcon(R.drawable.ic_archive)
                .setContentTitle("SpaceLens Cleaner")
                .setContentText(msg)
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()
            nm.notify(JOB_ID, notif)
        } catch (_: Exception) {
        }
    }
}
