package com.xgeorge.cheki

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.xgeorge.cheki.Ui.button
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.display
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.link
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.tile
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Daily
import com.xgeorge.cheki.core.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Что телефон разрешает приложению, пока оно закрыто. */
object Background {
    fun allowed(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) &&
        !limited(c)
    private fun limited(c: Context) = c.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    fun trusted(c: Context) = Daily.trusted(limited(c), allowed(c), Engine.lastAuto() != null, Engine.missed(), Engine.confirmed())

    /** Системное окно «Разрешить работу в фоне?». Нет его — страница приложения в настройках. */
    fun ask(a: Activity) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}"))
        open(a, if (limited(a)) listOf(about(a), direct) else listOf(direct, about(a)))
    }

    private val MAKERS = listOf("xiaomi", "redmi", "poco", "meizu", "huawei", "honor", "oppo", "realme", "oneplus", "vivo", "iqoo", "tecno", "infinix", "itel", "samsung", "asus", "letv")
    /** У этих телефонов есть свой запрет поверх обычного Android, и узнать о нём приложение не может. */
    fun hasOwnRules() = Build.MANUFACTURER.lowercase() in MAKERS || Build.BRAND.lowercase() in MAKERS

    fun autostart(a: Activity) = open(a, listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.meizu.safe" to "com.meizu.safe.permission.SmartBGActivity",
        "com.meizu.safe" to "com.meizu.safe.permission.PermissionMainActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.oplus.safecenter" to "com.oplus.safecenter.permission.startup.StartupAppListActivity",
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
    ).map { (p, c) -> Intent().setComponent(ComponentName(p, c)) } + about(a))

    private fun about(a: Activity) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))
    private fun open(a: Activity, ways: List<Intent>) { ways.any { runCatching { a.startActivity(it) }.isSuccess } }
}

/** Настройки. Главное здесь — чтобы приложение само отправляло чеки раз в сутки. */
class SettingsActivity : Activity() {
    private lateinit var daily: LinearLayout
    private lateinit var code: LinearLayout
    private val redraw = { draw() }
    private var probing = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.edgeToEdge(this)
        probing = state?.getLong("probing") ?: 0
        daily = tile(); code = tile()
        val root = column().apply {
            background = GridDrawable(resources.displayMetrics.density)
            addView(row().apply {
                setPadding(dp(8), dp(6), dp(20), dp(6))
                addView(ImageButton(context).apply { setImageResource(R.drawable.ic_back); background = null; contentDescription = "Назад"; setOnClickListener { finish() } }, dp(48), dp(48))
                addView(display("Настройки", 21f).apply { isAccessibilityHeading = true })
            }, wide())
            addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = false; clipToPadding = false
                addView(column(14).apply {
                    clipToPadding = false
                    setPadding(dp(16), dp(8), dp(16), dp(24))
                    addView(daily, wide()); addView(code, wide())
                    addView(link("Отправить журнал").apply { tag = "journal"; setOnClickListener { shareJournal() } }, wide())
                    addView(text("Чеки ${packageManager.getPackageInfo(packageName, 0).versionName}", 14f, 400, Ui.FAINT).apply { gravity = android.view.Gravity.CENTER }, wide())
                })
            }, wide(0, 1f))
        }
        Ui.fit(root)
        setContentView(root)
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putLong("probing", probing) }
    override fun onResume() { super.onResume(); Engine.listen(redraw); draw() }
    override fun onPause() { Engine.forget(redraw); super.onPause() }

    private fun draw() {
        val today = LocalDate.now()
        val trusted = Background.trusted(this)
        // Сработало само — значит, переключатели включены, даже если прошивка об этом не говорит.
        val proven = trusted && (Engine.lastAuto() != null || Engine.confirmed())
        val why = if (Engine.lastAuto() != null) "Приложение срабатывает само" else "Вы подтвердили, что включено"
        val ready = Background.allowed(this) || proven
        val auto = Engine.lastAuto()
        daily.removeAllViews()
        daily.addView(text("Отправка раз в сутки", 18f, 600).apply { isAccessibilityHeading = true })
        val next = Engine.nextWake()?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
        daily.addView(text(when {
            next == null -> "Начнётся после входа в аккаунт"
            else -> "Следующая проверка ${if (next.toLocalDate() == today) "сегодня" else "завтра"} около ${"%02d:%02d".format(next.hour, next.minute)}. Нажимать ничего не надо."
        }, 15f, 400, Ui.SOFT), wide().apply { topMargin = dp(4) })

        item(ready, "Работа без ограничений", if (ready) (if (proven) why else "Телефон не усыпляет приложение") else "Сейчас телефон может усыпить приложение, и чеки не уйдут", if (ready) null else "Разрешить", "battery") { Background.ask(this) }
        val notes = Notify.manager(this).areNotificationsEnabled()
        item(notes, "Уведомления", if (notes) "Придут, если слетит вход в ФНС" else "Без них не узнать, что вход слетел", if (notes) null else "Включить", "notes") { askNotes() }
        if (Background.hasOwnRules()) item(if (proven) true else null, "Автозапуск", if (proven) why else "На вашем телефоне это отдельный переключатель: найдите в списке «Чеки» и включите. Приложению он не виден.", if (proven) null else "Открыть", "autostart") { Background.autostart(this) }

        if (!trusted) daily.addView(link("Всё уже включено").apply { tag = "confirm2"; setOnClickListener { Engine.confirm() } }, wide().apply { topMargin = dp(8) })

        val worked = probing > 0 && auto != null && auto.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() > probing
        item(
            if (worked || (probing == 0L && auto != null)) true else null, "Проверка на деле",
            when {
                worked -> "Сработало: ${Fmt.moment(auto!!, today)}. Чеки будут отправляться сами."
                probing > 0 -> "Закройте приложение и подождите минуту-две. Придёт уведомление «Работа в фоне включена». Не пришло — включите пункты выше."
                auto != null -> "Последний раз приложение сработало само: ${Fmt.moment(auto, today)}"
                else -> "Приложение ещё ни разу не срабатывало само"
            }, if (Engine.nextWake() == null) null else if (probing > 0 && !worked) "Ещё раз" else "Проверить", "probe",
        ) { probing = System.currentTimeMillis(); DailyJob.probe(this); draw() }

        code.removeAllViews()
        code.addView(text("Сайт", 18f, 600).apply { isAccessibilityHeading = true })
        val on = Engine.server()
        item(on == Server.OK, when (on) { Server.OK -> "Подключён"; Server.NEW -> "Не подключён"; Server.DENIED -> "Код не подошёл"; Server.FAILED -> "Не ответил в прошлый раз" },
            "Если код поменялся, скопируйте новый и нажмите", "Вставить код", "server2", code) {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            val good = Engine.connect(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString())
            Toast.makeText(this, if (good) "Код вставлен, проверяю" else "Скопировано что-то другое. Скопируйте код сервера целиком", Toast.LENGTH_LONG).show()
            draw()
        }
    }

    private fun item(ok: Boolean?, name: String, body: String, action: String?, mark: String, to: LinearLayout = daily, press: () -> Unit) {
        to.addView(DivideLine(this), wide(dp(1)).apply { topMargin = dp(14); bottomMargin = dp(14) })
        to.addView(LinearLayout(this).apply {
            addView(Mark(context).apply { kind = when (ok) { true -> Mark.Kind.OK; false -> Mark.Kind.BAD; null -> Mark.Kind.NONE } }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) })
            addView(column().apply {
                addView(text(name, 16f, 600))
                addView(text(body, 14.5f, 400, if (ok == false) Ui.NOTE_INK else Ui.FAINT), wide().apply { topMargin = dp(2) })
                if (action != null) addView(button(action, 16f, 46, 14, if (ok == false) Ui.CORAL else Ui.BLUE).apply { tag = mark; minWidth = dp(120); setPadding(dp(18), 0, dp(18), 0); setOnClickListener { press() } },
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }, wide())
    }

    private fun askNotes() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
            return requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        runCatching { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
    }

    private fun shareJournal() {
        val v = packageManager.getPackageInfo(packageName, 0).versionName
        val body = "Чеки $v, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}, фон ${if (Background.allowed(this)) "разрешён" else "ограничен"}, само: ${Engine.lastAuto() ?: "ни разу"}, ${android.webkit.WebView.getCurrentWebViewPackage()?.versionName}\n${Journal.text()}"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), "Журнал"))
    }
}
