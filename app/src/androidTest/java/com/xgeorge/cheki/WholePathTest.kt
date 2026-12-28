package com.xgeorge.cheki

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** Весь путь на эмуляторе: вход в два аккаунта в настоящем WebView, чеки, слетевший вход, нет связи. */
@RunWith(AndroidJUnit4::class)
class WholePathTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app: Context = ins.targetContext
    private val site = FakeSite()

    @Before fun start() {
        Site.base = site.base
        shell("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        DailyJob.anyTime = true
    }
    @After fun stop() { site.stop() }

    private fun shell(c: String) = ins.uiAutomation.executeShellCommand(c).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { s -> s.readBytes().decodeToString() } }
    private fun notes() = Notify.manager(app).activeNotifications.map { it.id }

    @Test fun wholePath() {
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        until("главный экран") { top() is MainActivity }
        // Окно «Pixel Launcher не отвечает» забирает фокус, и буфер обмена не читается: чужим ошибкам на экране не место.
        ins.uiAutomation.executeShellCommand("settings put global hide_error_dialogs 1").close()
        ins.uiAutomation.executeShellCommand("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS").close()
        shot("1_start")

        login(1, "2_login")
        until("пошёл сбор за месяц") { ui { Engine.state(1).total > 0 } }
        until("сбор держит уведомление") { Notify.WORK_ID in notes() }
        shot("3_first_time")
        until("первый аккаунт собран") { ui { Engine.state(1).at != null && !Engine.isBusy() } }
        login(2, null)
        until("второй аккаунт собран") { ui { Engine.state(2).at != null && !Engine.isBusy() } }
        until("уведомление о сборе ушло") { Notify.WORK_ID !in notes() }

        assertEquals("все месяцы", 12 to 3, Engine.book(1).count() to Engine.book(2).count())
        assertEquals("чек без состава виден", 1, Engine.book(2).all().count { it.items == null })
        assertEquals("ключи перепутались", 2, Engine.knownKeys().size)
        assertTrue(site.badRequests.isEmpty())
        val stored = File(app.dataDir, "shared_prefs").walk().filter { it.isFile }.joinToString { it.readText() } + Journal.text()
        assertFalse("ключ лежит открытым текстом", "refresh-" in stored)

        assertEquals("код ещё не вставлен — это не ошибка", Server.NEW, ui { Engine.server() })
        shot("4_no_server")
        paste("случайный текст")
        assertEquals(Server.NEW, ui { Engine.server() })
        shot("4a_wrong_text")
        paste(site.serverCode)
        until("сервер молчит") { ui { Engine.server() == Server.FAILED } }
        assertFalse("карточка ушла", ui { find0("server")!!.isShown })
        Thread.sleep(2000)      // второй аккаунт тоже должен получить отказ, пока сервера нет
        site.serverOn = true
        ui { Engine.connect(site.serverCode.dropLast(1) + "0") }; pasted++
        until("код не подошёл") { ui { Engine.server() == Server.DENIED } }
        until("карточка вернулась") { ui { find0("server")!!.isShown } }
        assertEquals("по чужому коду ничего не ушло", 0, site.accepted.size)
        shot("4b_denied")
        paste(site.serverCode)
        until("после вставки всё уходит само") { ui { Engine.state(1).sent == 12 && Engine.state(2).sent == 3 } }
        val vault = File(app.dataDir, "shared_prefs").walk().filter { it.isFile }.joinToString { it.readText() } + Journal.text()
        assertFalse("код сервера лежит открытым текстом", "probnyi-klyuch" in vault)
        click("collect")
        until("чеки ушли на сервер") { ui { Engine.server() == Server.OK && !Engine.isBusy() } }
        assertEquals(12 to 3, ui { Engine.state(1).sent to Engine.state(2).sent })
        assertEquals("общий чек ушёл один раз", 14, site.accepted.size)
        assertEquals(14, site.accepted.toSet().size)
        assertEquals("повтор добавил дубли", 0 to 0, ui { Engine.state(1).added to Engine.state(2).added })
        top()!!.let { t -> ui { words(t.window.decorView) } }.let { all ->
            assertTrue("новых ноль", all[all.indexOf("новых") - 1] == "0" && "новых нет" in all)
            assertTrue("на главном экране нет ООО", all.none { "ООО" in it })
            assertTrue("итог проверки остаётся", "Новых чеков нет" in all && all.any { it.startsWith("Проверено сегодня в ") && it.endsWith("всё на сайте") })
        }
        shot("5_sent")
        assertFalse("чеки на главном свёрнуты", ui { find0("all")?.isShown ?: false })
        click("recent"); click("checks")
        until("последние чеки раскрылись") { ui { find0("all")?.isShown == true } }
        shot("5a_folds")
        click("recent"); click("checks")
        // Закрыли и открыли заново: итог на месте.
        val said = ui { Engine.checks }
        assertEquals("проверки записаны на диск", said, com.xgeorge.cheki.core.CheckLog(File(app.filesDir, "checks.json")).all())

        click("list1")
        until("список") { top() is ReceiptsActivity && find("receipts") != null }
        until("чеки нарисованы") { find("receipts")!!.let { v -> ui { words(v) } }.any { "Лавка у дома" in it } }
        assertEquals("открыт список одного аккаунта", true, ui { find0("tab1")!!.isSelected })
        assertTrue("товары свёрнуты", find("receipts")!!.let { v -> ui { words(v) } }.none { it.startsWith("Молоко") })
        click("row:0-1")
        until("товары раскрылись") { find("receipts")!!.let { v -> ui { words(v) } }.any { it.startsWith("Молоко") } }
        find("receipts")!!.let { v -> ui { words(v) } }.let { all ->
            assertTrue("штрихкод перед товаром", all.none { Regex("^\\d{6,} ").containsMatchIn(it) } && all.any { it.startsWith("Молоко") })
            assertTrue("продавец по закону — в чеке", "ООО \"ПРОБНЫЕ РЕШЕНИЯ\"" in all)
            assertTrue("вид чека", all.any { it.endsWith(" · выдача, оплачено раньше") })
        }
        shot("6_receipts")
        click("tab0")
        until("оба аккаунта") { ui { find0("tab0")!!.isSelected } }
        assertTrue("общий чек один раз и подписан обоими", find("receipts")!!.let { v -> ui { words(v) } }.count { "Аккаунт 1 и Аккаунт 2" in it } == 1)
        shot("6_all")
        assertEquals("ok null", site.told[1])
        top()!!.let { list -> ui { list.finish() } }
        until("назад") { top() is MainActivity }

        // Имя аккаунта: на экране, на сервере, после перезапуска.
        click("name1")
        until("лист с именем") { dialog("rename") != null }
        shot("6a_rename")
        ui { (dialog("rename") as android.widget.EditText).setText("  Мой   телефон ") }
        ui { dialog("keep")!!.performClick() }
        until("имя дошло до сервера") { site.told[1] == "null Мой телефон" }
        assertEquals("Мой телефон", ui { Engine.name(1) })

        // Пробили два чека: видно, как они идут, и карточка их выделяет.
        site.extra = 2; site.delayMs = 700
        click("collect")
        until("забираю") { ui { Engine.work.stage == com.xgeorge.cheki.Stage.FETCH } }
        shot("6b_fetch", 300)
        until("новые дошли") { ui { !Engine.isBusy() } }
        site.delayMs = 0
        assertEquals("новые помечены", 2 to End.NEW, ui { Engine.state(1).news.size to Engine.work.end })
        assertEquals("новые на сервере", 16, site.accepted.toSet().size)
        shot("6c_new")
        top()!!.let { t -> ui { words(t.window.decorView) } }.let { all ->
            assertTrue("везде одно число: $all", "2 новых" in all && all[all.indexOf("новых") - 1] == "2" && "Пришло 2 новых чека" in all)
        }
        click("recent"); Thread.sleep(800); shot("6c_open"); click("recent")
        // Сервер восстановили из вчерашней копии: приложение дошлёт пропавшее само.
        val lost = site.accepted.takeLast(5)
        ui { synchronized(site) { site.accepted -= lost.toSet() } }
        click("collect")
        until("пропавшие вернулись") { ui { !Engine.isBusy() } && site.accepted.containsAll(lost) }
        assertEquals("без повторов", 16 to 16, site.accepted.size to site.accepted.toSet().size)
        assertEquals("проверка без новых метку не снимает", 2, ui { Engine.state(1).news.size })
        click("list1")
        until("список с новыми") { top() is ReceiptsActivity && find("receipts") != null }
        shot("6d_new_list")
        top()!!.let { list -> ui { list.finish() } }
        until("снова главный экран") { top() is MainActivity }
        assertEquals("посмотрели, а метка осталась", 2, ui { Engine.state(1).news.size })
        site.extra = 3
        click("collect")
        until("пришёл ещё один") { ui { !Engine.isBusy() && Engine.work.found == 1 } }
        assertEquals("новый только последний", 1, ui { Engine.state(1).news.size })
        assertEquals("всё дошло", 17, site.accepted.toSet().size)

        // Работа в фоне: настройки, расписание, будильник, перезагрузка.
        assertTrue("без разрешения приложение предупреждает", ui { find0("night")!!.isShown })
        shot("6e_night")
        click("confirm")
        until("«уже включено» убирает плашку") { ui { !find0("night")!!.isShown } }
        ui { app.getSharedPreferences("state", 0).edit().remove("confirmed").commit() }
        click("settings")
        until("настройки") { top() is SettingsActivity && find("battery") != null }
        shot("6f_settings")
        shell("cmd deviceidle whitelist +${app.packageName}")
        until("телефон разрешил") { Background.allowed(app) }
        top()!!.let { t -> ui { t.recreate() } }
        until("разрешение видно") { top() is SettingsActivity && find("battery") == null && find("probe") != null }
        val was = ui { Engine.lastAuto() }
        click("probe")
        assertTrue("будильник поставлен", app.packageName in shell("dumpsys alarm"))
        app.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        until("телефон сам разбудил приложение") { Notify.PROBE_ID in notes() }
        assertTrue("отметка о работе в фоне", ui { Engine.lastAuto() } != was)
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        until("вернулись") { top() != null }
        click0("settings"); until("настройки снова") { top() is SettingsActivity }
        shot("6g_settings_ok")
        top()!!.let { t -> ui { t.finish() } }
        until("назад на главный") { top() is MainActivity }
        assertFalse("предупреждение ушло", ui { find0("night")!!.isShown })
        // Прошивка «не видит» разрешения, как на телефоне владельца: раз сработало само, не пугаем.
        shell("cmd deviceidle whitelist -${app.packageName}")
        until("телефон забыл разрешение") { !Background.allowed(app) }
        click("settings")
        until("настройки без ложной тревоги") { top() is SettingsActivity && find("probe") != null }
        assertTrue("кнопки «Разрешить» нет", find("battery") == null)
        shot("6h_proven")
        top()!!.let { t -> ui { t.finish() } }
        until("снова главный") { top() is MainActivity }
        assertFalse("плашки нет", ui { find0("night")!!.isShown })
        DailyJob.anyTime = false
        val marked = ui { Engine.lastAuto() }
        shell("cmd jobscheduler run -f ${app.packageName} ${DailyJob.ID}"); Thread.sleep(4000)
        assertEquals("сегодня уже проверяли — лишнего запроса нет", marked, ui { Engine.lastAuto() })
        DailyJob.anyTime = true

        site.kill(1)
        assertTrue("ежедневный сбор назначен", shell("cmd jobscheduler run -f ${app.packageName} ${DailyJob.ID}").contains("Running job"))
        until("сбор по расписанию") { "сбор по расписанию" in Journal.text() }
        until("второй вход слетел") { ui { Engine.state(2).login == Login.LOST && !Engine.isBusy() } }
        assertEquals("лишнего на сервер не ушло", 17, site.accepted.size)
        assertEquals("сайт знает про слетевший вход", "lost null", site.told[2])
        assertEquals("первый не задет", Login.OK, ui { Engine.state(1).login })
        assertEquals("чеки остались", 3, Engine.book(2).count())
        until("уведомление о входе") { 2 in notes() }
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        until("экран объясняет, что делать") { ui { find0("note")?.isShown == true } }
        assertTrue("сказано, куда войти", top()!!.let { t -> ui { words(t.window.decorView) } }.any { it.startsWith("Нужен вход: ") })
        shot("7_lost")
        login(2, null, "fix")
        until("вошла заново") { ui { Engine.state(2).login == Login.OK && !Engine.isBusy() } }
        assertFalse("уведомление о входе убрано", 2 in notes())
        assertEquals("чужой вход остался в браузере", 0, site.dirtyLogins)

        site.broken = true
        click("collect")
        until("сайт отвечает заглушкой") { ui { Engine.state(1).trouble == Trouble.REFUSED && !Engine.isBusy() } }
        assertEquals("заглушка — это не слетевший вход", Login.OK, ui { Engine.state(1).login })
        assertTrue("можно войти заново", ui { find0("relogin1")!!.isShown && !find0("login1")!!.isShown && find0("note")!!.isShown })
        shot("7a_refused")
        site.broken = false

        site.stop()
        click("collect")
        until("нет связи") { ui { Engine.state(1).trouble == Trouble.NO_CONNECTION && !Engine.isBusy() } }
        assertEquals("нет связи — это не слетевший вход", Login.OK, ui { Engine.state(1).login })
        assertEquals("в журнале проверок видно", End.OFFLINE.name, ui { Engine.checks.first().end })
        shot("8_offline")
        click("checks"); Thread.sleep(500); shot("8a_checks")
        Log.i("CHEKI", "journal " + Journal.text().replace("\n", " | "))
    }

    private fun login(a: Int, picture: String?, by: String = "login$a") {
        click(by)
        until("окно входа") { top() is LoginActivity }
        val w = (top() as LoginActivity).web
        until("страница входа") { ui { (w.context as LoginActivity).ready && w.progress == 100 } }
        Thread.sleep(1500)
        picture?.let(::shot)
        ui { w.evaluateJavascript("document.getElementById('go').click()", null) }
        until("окно закрылось само") { top() is MainActivity }
    }

    private fun paste(s: String) {
        ui { app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", s)) }
        click("server")
        // Эмулятор показывает поверх экрана окошко «скопировано», и буфер в этот миг не читается: нажимаем ещё раз.
        if ("#" in s) repeat(8) { n ->
            if (Journal.text().split("код сервера вставлен").size - 1 > pasted) { pasted++; return }
            Thread.sleep(1500)
            if (n < 7 && Journal.text().split("код сервера вставлен").size - 1 == pasted) ui { find0("server")?.performClick() }
        }
    }
    private var pasted = 0

    private fun top(): Activity? = ui { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull() }

    private fun dialog(tag: String): View? = android.view.inspector.WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { it.findViewWithTag<View>(tag) }
    /** Экран мог остаться на настройках: тогда нажимать нечего. */
    private fun click0(tag: String) { Thread.sleep(800); if (top() is MainActivity) click(tag) }

    private fun click(tag: String) {
        until("кнопка $tag") { find(tag) != null }
        ui { find0(tag)!!.performClick() }
    }
    private fun find(tag: String) = ui { find0(tag) }
    private fun find0(tag: String): View? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()?.window?.decorView?.findViewWithTag(tag)

    private fun <T> ui(f: () -> T): T {
        var r: Result<T>? = null
        ins.runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    private fun until(what: String, f: () -> Boolean) {
        val end = System.currentTimeMillis() + 120_000
        while (!f()) {
            check(System.currentTimeMillis() < end) { "не дождались: $what; ${Journal.text()}" }
            Thread.sleep(150)
        }
    }

    /** Снимок уходит в журнал сборки частями: файлы сборки из рабочей среды не скачать. */
    private fun words(v: android.view.View): List<String> = when (v) {
        is android.widget.TextView -> listOf(v.text.toString())
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { words(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun shot(name: String, pause: Long = 3000) {
        // Пока по экрану что-то летит, покоя не дождаться.
        if (pause > 1000 && !ui { Engine.isBusy() }) ins.waitForIdleSync()
        Thread.sleep(pause)
        val b = ins.uiAutomation.takeScreenshot()
        val small = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 540, b.height * 540 / b.width, true)
        val o = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        val parts = Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP).chunked(3000)
        parts.forEachIndexed { i, c -> Log.i("WWSHOT", "$name|$i|${parts.size}|$c"); if (i % 20 == 19) Thread.sleep(20) }
    }
}
