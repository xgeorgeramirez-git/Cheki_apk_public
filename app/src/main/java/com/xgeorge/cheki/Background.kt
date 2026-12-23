package com.xgeorge.cheki

import android.app.AlarmManager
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
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PersistableBundle
import android.os.PowerManager

/** Уведомления: «вход слетел» и тихая строка, пока идёт сбор. */
object Notify {
    private const val LOGIN = "login"
    private const val WORK = "work"
    private const val PROBE = "probe"
    const val WORK_ID = 100
    const val PROBE_ID = 101

    fun channels(c: Context) = manager(c).createNotificationChannels(listOf(
        NotificationChannel(LOGIN, "Слетел вход", NotificationManager.IMPORTANCE_HIGH),
        NotificationChannel(PROBE, "Проверка работы в фоне", NotificationManager.IMPORTANCE_DEFAULT),
        NotificationChannel(WORK, "Идёт сбор чеков", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
    ))

    fun loginLost(c: Context, a: Int) {
        val open = TaskStackBuilder.create(c)
            .addNextIntent(Intent(c, MainActivity::class.java))
            .addNextIntent(Intent(c, LoginActivity::class.java).putExtra("account", a))
            .getPendingIntent(a, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val other = Engine.ACCOUNTS.first { it != a }
        manager(c).notify(a, base(c, LOGIN).setContentTitle("${Engine.name(a)}: вход слетел")
            .setContentText("Нажмите, чтобы войти заново. «${Engine.name(other)}» это не затронуло.")
            .setContentIntent(open).setAutoCancel(true).build())
    }

    fun loginBack(c: Context, a: Int) = manager(c).cancel(a)

    /** Ответ на «Проверить» в настройках: приложение закрыто, а телефон всё равно дал ему поработать. */
    fun probe(c: Context) = manager(c).notify(PROBE_ID, base(c, PROBE).setContentTitle("Работа в фоне включена")
        .setContentText("Приложение само проверило чеки. Так будет каждый день.")
        .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build())

    fun work(c: Context): Notification {
        val s = Engine.ACCOUNTS.map(Engine::state).firstOrNull { it.busy && it.month != null }
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return base(c, WORK).setContentTitle(if (Engine.work.stage == Stage.SEND) "Отправляю чеки на сайт" else "Собираю чеки")
            .setContentText(s?.let { "${it.month}: ${it.done} из ${it.total}" } ?: "Проверяю, есть ли новые")
            .setProgress(s?.total ?: 0, s?.done ?: 0, (s?.total ?: 0) == 0)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).build()
    }

    fun manager(c: Context): NotificationManager = c.getSystemService(NotificationManager::class.java)
    private fun base(c: Context, channel: String) =
        Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_note).setColor(Ui.CORAL)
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

/**
 * Раз в сутки, само. Телефоны любят глушить фоновую работу, поэтому поводов проверить три:
 * расписание каждые 6 часов, будильник через сутки после прошлой проверки и включение телефона.
 * Сегодня уже проверяли — повод пропускается, к ФНС лишних запросов нет.
 */
class DailyJob : JobService() {
    private var params: JobParameters? = null
    private val follow = { if (!Engine.isBusy()) finish() }

    override fun onStartJob(p: JobParameters): Boolean {
        plan(this)
        val probe = p.extras.getBoolean(PROBE)
        if (!probe && !anyTime && !Engine.due()) { wake(this); return false }
        Journal.add(if (probe) "проверка работы в фоне" else "сбор по расписанию")
        Engine.wentAuto()
        if (Engine.isBusy() || !Engine.enqueue()) { if (probe) Notify.probe(this); return false }
        params = p
        Engine.listen(follow)
        return true
    }

    private fun finish() {
        Engine.forget(follow)
        val p = params ?: return
        params = null
        if (p.extras.getBoolean(PROBE)) Notify.probe(this)
        // Не вышло — разбудит будильник через три часа или расписание, у срочной работы повтора нет.
        jobFinished(p, false)
    }

    /** Система просит закончить: собранное сохранено, остальное — в следующий раз. */
    override fun onStopJob(p: JobParameters): Boolean {
        Engine.forget(follow)
        params = null
        Engine.stop()
        Journal.add("телефон прервал работу в фоне")
        return false
    }

    companion object {
        const val ID = 1
        private const val NOW = 2
        private const val PROBE = "probe"
        private const val HOUR = 60 * 60 * 1000L
        /** Только для проверок: не смотреть, проверяли ли уже сегодня. */
        @Volatile var anyTime = false

        private fun jobs(c: Context) = c.getSystemService(JobScheduler::class.java)
        private fun job(c: Context, id: Int) = JobInfo.Builder(id, ComponentName(c, DailyJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)

        fun plan(c: Context) {
            if (Engine.ACCOUNTS.all { Engine.state(it).login == Login.NONE }) return
            // До 0.3.0 расписание было раз в сутки: оно меняется на частое.
            if (jobs(c).getPendingJob(ID)?.intervalMillis == 6 * HOUR) return
            jobs(c).schedule(job(c, ID).setPeriodic(6 * HOUR).setPersisted(true).build())
        }

        /** Будильник на следующую проверку. */
        fun wake(c: Context) {
            val at = Engine.nextWake() ?: return
            c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, WakeUp.intent(c, false))
        }

        /** Проверка из настроек: через минуту, как будто наступило время. */
        fun probe(c: Context) = c.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60_000, WakeUp.intent(c, true))

        fun now(c: Context, probe: Boolean) {
            jobs(c).schedule(job(c, NOW).setExpedited(true).setExtras(PersistableBundle().apply { putBoolean(PROBE, probe) }).build())
        }
    }
}

/** Будильник, включение телефона и обновление приложения. */
class WakeUp : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        DailyJob.plan(c)
        val probe = i.action == PROBE
        if (probe || Engine.due()) DailyJob.now(c, probe)
        if (!probe) DailyJob.wake(c)
    }

    companion object {
        private const val DAILY = "com.xgeorge.cheki.DAILY"
        private const val PROBE = "com.xgeorge.cheki.PROBE"
        fun intent(c: Context, probe: Boolean): PendingIntent = PendingIntent.getBroadcast(
            c, 0, Intent(c, WakeUp::class.java).setAction(if (probe) PROBE else DAILY), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
