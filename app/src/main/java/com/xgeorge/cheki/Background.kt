package com.xgeorge.cheki

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.TaskStackBuilder
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager

/** Уведомления: «вход слетел» и тихая строка, пока идёт сбор. */
object Notify {
    private const val LOGIN = "login"
    private const val WORK = "work"
    const val WORK_ID = 100

    fun channels(c: Context) = manager(c).createNotificationChannels(listOf(
        NotificationChannel(LOGIN, "Слетел вход", NotificationManager.IMPORTANCE_HIGH),
        NotificationChannel(WORK, "Идёт сбор чеков", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
    ))

    fun loginLost(c: Context, a: Int) {
        val open = TaskStackBuilder.create(c)
            .addNextIntent(Intent(c, MainActivity::class.java))
            .addNextIntent(Intent(c, LoginActivity::class.java).putExtra("account", a))
            .getPendingIntent(a, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val other = Engine.ACCOUNTS.first { it != a }
        manager(c).notify(a, base(c, LOGIN).setContentTitle("Аккаунт $a: вход слетел")
            .setContentText("Нажмите, чтобы войти заново. Аккаунт $other это не затронуло.")
            .setContentIntent(open).setAutoCancel(true).build())
    }

    fun loginBack(c: Context, a: Int) = manager(c).cancel(a)

    fun work(c: Context): Notification {
        val s = Engine.ACCOUNTS.map(Engine::state).firstOrNull { it.busy && it.month != null }
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return base(c, WORK).setContentTitle("Собираю чеки")
            .setContentText(s?.let { "${it.month}: ${it.done} из ${it.total}" } ?: "Проверяю, есть ли новые")
            .setProgress(s?.total ?: 0, s?.done ?: 0, (s?.total ?: 0) == 0)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()
    }

    fun manager(c: Context): NotificationManager = c.getSystemService(NotificationManager::class.java)
    private fun base(c: Context, channel: String) =
        Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_note).setColor(Ui.GREEN)
}

/** Держит приложение живым, пока идёт сбор, начатый с экрана: первый раз это десятки минут. */
class CollectService : Service() {
    private var lock: PowerManager.WakeLock? = null
    private var shown = 0L
    private val follow = {
        if (!Engine.isBusy()) stopSelf()
        else if (System.currentTimeMillis() - shown > 2000) {
            shown = System.currentTimeMillis()
            Notify.manager(this).notify(Notify.WORK_ID, Notify.work(this))
        }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        startForeground(Notify.WORK_ID, Notify.work(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (lock == null) {
            lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cheki:collect")
                .apply { acquire(3 * 60 * 60 * 1000L) }
            Engine.listen(follow)
        }
        if (!Engine.isBusy()) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Engine.forget(follow)
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        fun start(c: Context) {
            try {
                c.startForegroundService(Intent(c, CollectService::class.java))
            } catch (e: IllegalStateException) {
                // Приложение уже свернули: сбор всё равно идёт, просто система может его прервать.
                Journal.add("фон: ${e.javaClass.simpleName}")
            }
        }
    }
}

/** Раз в день, само. Нет сети — система подождёт её и повторит позже. */
class DailyJob : JobService() {
    private var params: JobParameters? = null
    private val follow = { if (!Engine.isBusy()) finish() }

    override fun onStartJob(p: JobParameters): Boolean {
        Journal.add("сбор по расписанию")
        if (Engine.isBusy() || !Engine.enqueue()) return false
        params = p
        Engine.listen(follow)
        return true
    }

    private fun finish() {
        Engine.forget(follow)
        val p = params ?: return
        params = null
        val again = Engine.ACCOUNTS.map(Engine::state).any { it.login == Login.OK && it.trouble == Trouble.NO_CONNECTION } ||
            Engine.server() == Server.FAILED
        jobFinished(p, again)
    }

    /** Система просит закончить: собранное сохранено, остальное — в следующий раз. */
    override fun onStopJob(p: JobParameters): Boolean {
        Engine.forget(follow)
        params = null
        Engine.stop()
        return true
    }

    companion object {
        const val ID = 1
        private const val HOUR = 60 * 60 * 1000L

        fun plan(c: Context) {
            val s = c.getSystemService(JobScheduler::class.java)
            if (s.getPendingJob(ID) != null || Engine.ACCOUNTS.all { Engine.state(it).login == Login.NONE }) return
            s.schedule(JobInfo.Builder(ID, ComponentName(c, DailyJob::class.java))
                .setPeriodic(24 * HOUR, 8 * HOUR)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(HOUR / 2, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true).build())
        }
    }
}
