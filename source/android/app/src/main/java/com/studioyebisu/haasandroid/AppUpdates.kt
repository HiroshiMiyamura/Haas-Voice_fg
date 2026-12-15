package com.studioyebisu.haasandroid

import android.annotation.SuppressLint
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
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object AppUpdates {
    private const val JOB = 4821
    private const val CHANNEL = "haas_releases"
    private const val NOTICES = "notices"
    private const val SUSPENDED = "suspended"
    const val CHECKED = "checked"
    val io = Executors.newSingleThreadExecutor { Thread(it, "HaasUpdates") }

    fun preferences(context: Context) = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)

    fun settings(context: Context) = UpdateSettings(
        notices = !BuildConfig.DEBUG && preferences(context).getBoolean(NOTICES, UpdateSettings().notices),
    )

    fun initialize(context: Context) {
        val prefs = preferences(context)
        if (!prefs.getBoolean("noticesOnly", false)) {
            val notices = settings(context).notices
            prefs.edit().clear().putBoolean(NOTICES, notices).putBoolean("noticesOnly", true).apply()
            context.voicePrefs.edit().remove("floatActiveVersion").apply()
            context.getSystemService(NotificationManager::class.java).cancel(4822)
            dismiss(context)
        }
        io.execute {
            File(context.cacheDir, "haas-release").listFiles()?.forEach { file ->
                if (file.isFile && file.extension == "apk") file.delete()
            }
        }
        schedule(context)
    }

    private fun schedule(context: Context): Boolean {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        return try {
            val previous = scheduler.getPendingJob(JOB)
            if (!settings(context).notices) {
                scheduler.cancel(JOB)
                true
            } else if (previous != null && !previous.isPersisted) {
                true
            } else {
                val info = JobInfo.Builder(JOB, ComponentName(context, UpdateJobService::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .setRequiresDeviceIdle(true)
                    .setPeriodic(TimeUnit.DAYS.toMillis(1))
                    .build()
                scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
            }
        } catch (_: RuntimeException) {
            false
        }
    }

    @Synchronized
    fun setNotices(context: Context, enabled: Boolean): Boolean {
        if (BuildConfig.DEBUG) return false
        val previous = settings(context).notices
        preferences(context).edit().putBoolean(NOTICES, enabled).apply()
        if (!schedule(context) && enabled) {
            preferences(context).edit().putBoolean(NOTICES, previous).apply()
            return false
        }
        if (!enabled) dismiss(context)
        return true
    }

    fun suspended(context: Context) = preferences(context).getBoolean(SUSPENDED, false)

    fun available(context: Context): AppRelease? {
        val prefs = preferences(context)
        if (suspended(context)) return null
        val release = AppRelease(prefs.getInt("code", 0), prefs.getString("name", "").orEmpty(),
            prefs.getLong("bytes", 0), prefs.getString("hash", "").orEmpty())
        return UpdatePolicy.available(release, BuildConfig.VERSION_CODE, prefs.getLong(CHECKED, 0L),
            System.currentTimeMillis())
    }

    fun check(context: Context, cancelled: () -> Boolean) {
        val release = ReleaseClient.check(cancelled)
        synchronized(this) {
            if (cancelled()) return
            val edit = preferences(context).edit()
            if (release != null) {
                edit.putInt("code", release.versionCode)
                    .putString("name", release.versionName)
                    .putLong("bytes", release.size)
                    .putString("hash", release.sha256)
            } else {
                edit.remove("code").remove("name").remove("bytes").remove("hash")
            }
            edit.putBoolean(SUSPENDED, release == null).putLong(CHECKED, System.currentTimeMillis()).apply()
            if (release == null || release.versionCode <= BuildConfig.VERSION_CODE) dismiss(context)
        }
    }

    private fun dismiss(context: Context) =
        context.getSystemService(NotificationManager::class.java).cancel(JOB)

    fun notificationsEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    fun notifyAvailable(context: Context) {
        if (!settings(context).notices || !notificationsEnabled(context)) return
        val release = available(context) ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "アプリの更新", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, JOB, Intent(context, UpdateActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Haas Voice ${release.versionName} を利用できます")
            .setContentText("タップして更新を確認")
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
        manager.notify(JOB, alert)
    }
}

class UpdateJobService : JobService() {
    private var current: AtomicBoolean? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!AppUpdates.settings(this).notices) return false
        val stop = AtomicBoolean()
        current?.set(true)
        current = stop
        val context = applicationContext
        val cancelled = { stop.get() || !AppUpdates.settings(context).notices }
        AppUpdates.io.execute {
            try {
                if (!cancelled()) AppUpdates.check(context, cancelled)
                if (!cancelled()) AppUpdates.notifyAvailable(context)
            } catch (_: Exception) {
                return@execute
            } finally {
                Handler(Looper.getMainLooper()).post {
                    if (current === stop && !stop.get()) {
                        current = null
                        jobFinished(params, false)
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        current?.set(true)
        current = null
        return false
    }
}
