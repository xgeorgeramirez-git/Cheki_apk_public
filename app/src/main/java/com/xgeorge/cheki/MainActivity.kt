package com.xgeorge.cheki

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.xgeorge.cheki.Ui.addAll
import com.xgeorge.cheki.Ui.box
import com.xgeorge.cheki.Ui.button
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.link
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Fmt
import java.time.LocalDate

class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var actions: LinearLayout
    private val redraw = { draw() }
    /** В буфере оказался не код сервера. */
    private var wrongCode = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.edgeToEdge(this)
        content = column()
        actions = column()
        val root = column().apply {
            setBackgroundColor(Ui.GROUND)
            setPadding(dp(20), dp(20), dp(20), dp(8))
            addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(content) }, wide(0, 1f))
            addView(actions, wide())
        }
        Ui.fit(root)
        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        Engine.listen(redraw)
        askNotifications()
        Engine.collectIfOld()
        draw()
    }

    /** Один раз, после первого входа: без разрешения не придёт «вход слетел». */
    private fun askNotifications() {
        val p = getPreferences(MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < 33 || Engine.ACCOUNTS.none { Engine.state(it).login == Login.OK } || p.getBoolean("asked", false)) return
        p.edit().putBoolean("asked", true).apply()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }
    override fun onStop() { Engine.forget(redraw); super.onStop() }

    private fun draw() {
        val states = Engine.ACCOUNTS.associateWith(Engine::state)
        val busy = Engine.isBusy()

        content.removeAllViews()
        content.addView(text("Чеки", 32f, 700).apply { setPadding(dp(4), 0, 0, dp(20)); isAccessibilityHeading = true })
        val troubles = states.values.filter { !it.busy && it.login == Login.OK }.map { it.trouble }
        when {
            Trouble.NO_CONNECTION in troubles -> note("Нет связи с сайтом ФНС", "Если включён VPN, выключите его. Собранные чеки сохранены, приложение попробует ещё раз само.")
            Trouble.REFUSED in troubles -> note("Сайт ФНС ответил ошибкой", "Собранные чеки сохранены. Нажмите «Журнал» внизу и пришлите его в чат.")
            Engine.server() == Server.FAILED && !busy -> note("Ваш сервер не ответил", "Чеки сохранены в телефоне и уйдут в следующий раз.")
        }
        if (states.values.any { it.login == Login.OK } && Engine.server() in listOf(Server.NEW, Server.DENIED)) serverCard()
        val sheet = column(24).apply {
            background = PaperDrawable(resources.displayMetrics.density)
            setPadding(dp(20), dp(24), dp(20), dp(26))
        }
        states.forEach { (a, s) ->
            if (a > 1) sheet.addView(DashView(this), wide())
            sheet.addView(account(a, s), wide())
        }
        content.addView(sheet, wide())

        actions.removeAllViews()
        actions.setPadding(0, dp(12), 0, 0)
        val any = states.values.any { it.login == Login.OK }
        when {
            busy -> actions.addView(text("Собираю…", 23f, 600, Ui.GREEN).apply {
                gravity = Gravity.CENTER
                background = box(0, 24, Ui.GREEN)
            }, wide(dp(84)))
            any -> actions.addView(button("Отправить чеки", 23f, 84, 24, Ui.GREEN).apply {
                tag = "collect"
                setOnClickListener { Engine.collect() }
            }, wide())
            else -> actions.addView(text("Войдите в каждый аккаунт один раз.", 18f).apply { setPadding(dp(4), 0, dp(4), dp(8)) }, wide())
        }
        if (any) actions.addView(text(when {
            busy && Engine.isFirstTime() -> "Первый раз это надолго, до часа.\nПриложение можно закрыть."
            busy -> "Приложение можно закрыть"
            Engine.server() == Server.NEW -> "Раз в день чеки собираются сами\nи ждут в телефоне"
            else -> "Раз в день чеки отправляются сами"
        }, 15f, 400, Ui.SOFT).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) }, wide())
        actions.addView(link("Журнал").apply { setOnClickListener { shareJournal() } }, wide())
    }

    private fun account(a: Int, s: AccountState): View = column(12).apply {
        addView(text("Аккаунт $a", 20f, 600).apply { isAccessibilityHeading = true })
        val (word, color) = when (s.login) {
            Login.OK -> "Вход в порядке" to Ui.GREEN
            Login.LOST -> "Вход слетел" to Ui.RED
            Login.NONE -> "Вход не выполнен" to Ui.SOFT
        }
        addView(row().apply {
            addView(LoginMark(context, s.login), dp(22), dp(22))
            addView(text(word, 17f, 500, color).apply { setPadding(dp(8), 0, 0, 0) })
        })
        // Сайт мог показать новое окно, на которое надо ответить: тогда помогает только повторный вход.
        if (s.login != Login.OK || (s.trouble == Trouble.REFUSED && !s.busy)) addView(
            button(if (s.login == Login.NONE) "Войти" else "Войти заново", 18f, 52, 16, if (s.login == Login.LOST) Ui.RED else Ui.GREEN).apply {
                tag = "login$a"
                contentDescription = "$text, аккаунт $a"
                setOnClickListener { startActivity(Intent(context, LoginActivity::class.java).putExtra("account", a)) }
            }, wide(),
        )
        if (s.busy) {
            if (s.total > 0) {
                addView(fact("Собираю ${s.month}", "${s.done} из ${s.total}"), wide())
                addView(BarView(context, s.done.toFloat() / s.total), wide(dp(10)))
            } else addView(text(if (s.month == null) "Проверяю, есть ли новые чеки" else "Проверяю ${s.month}", 16f, 400, Ui.SOFT))
        } else if (s.at != null) {
            addView(fact("Последний сбор", Fmt.moment(s.at, LocalDate.now())), wide())
            addView(fact("Добавилось чеков", s.added.toString()), wide())
        }
        if (s.count > 0) {
            addView(fact("Всего чеков", s.count.toString()), wide())
            if (Engine.server() != Server.NEW) addView(fact("На сервере", s.sent.toString()), wide())
            if (!s.busy) addView(link("Посмотреть чеки").apply {
                tag = "list$a"
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, 0)
                setOnClickListener { startActivity(Intent(context, ReceiptsActivity::class.java).putExtra("account", a)) }
            }, wide())
        }
    }

    private fun fact(name: String, value: String) = row().apply {
        addView(text(name, 16f, 400, Ui.SOFT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(text(value, 16f, 500))
    }

    /** Код вставляется один раз: скопировать и нажать кнопку, печатать ничего не надо. */
    private fun serverCard() = content.addView(column(6).apply {
        background = box(Ui.WHITE, 20)
        setPadding(dp(20), dp(18), dp(20), dp(20))
        addAll(
            text(if (Engine.server() == Server.DENIED) "Серверу не подошёл код" else "Подключите сервер", 20f, 600).apply { isAccessibilityHeading = true },
            text(
                if (wrongCode) "Сейчас скопировано что-то другое. Скопируйте код сервера целиком и нажмите ещё раз."
                else "Скопируйте код сервера и нажмите кнопку. Это нужно один раз.",
                16f, 400, if (wrongCode) Ui.RED else Ui.SOFT,
            ),
        )
        addView(button("Вставить код", 18f, 52, 16, Ui.GREEN).apply {
            tag = "server"
            setOnClickListener {
                val clip = getSystemService(ClipboardManager::class.java).primaryClip
                wrongCode = !Engine.connect(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString())
                draw()
            }
        }, wide().apply { topMargin = dp(10) })
    }, wide().apply { bottomMargin = dp(16) })

    private fun note(title: String, body: String) = content.addView(column(4).apply {
        background = box(Ui.NOTE, 20)
        setPadding(dp(20), dp(16), dp(20), dp(16))
        addAll(text(title, 18f, 600, Ui.NOTE_INK), text(body, 16f, 400, Ui.NOTE_INK))
    }, wide().apply { bottomMargin = dp(16) })

    private fun shareJournal() {
        val v = packageManager.getPackageInfo(packageName, 0).versionName
        val body = "Чеки $v, Android ${android.os.Build.VERSION.RELEASE}, ${android.webkit.WebView.getCurrentWebViewPackage()?.versionName}\n${Journal.text()}"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), "Журнал"))
    }
}
