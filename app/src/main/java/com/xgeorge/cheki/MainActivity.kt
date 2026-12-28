package com.xgeorge.cheki

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import android.widget.TextView
import com.xgeorge.cheki.Ui.button
import com.xgeorge.cheki.Ui.card
import com.xgeorge.cheki.Ui.chip
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.display
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.link
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.tile
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Fmt

class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var road: Road
    private lateinit var big: TextView
    private lateinit var sub: TextView
    private lateinit var go: GoButton
    private lateinit var under: TextView
    private lateinit var server: LinearLayout
    private lateinit var serverTitle: TextView
    private lateinit var serverText: TextView
    private lateinit var site: View
    private lateinit var night: View
    private lateinit var nightTitle: TextView
    private lateinit var nightText: TextView
    private lateinit var nightOk: TextView
    private lateinit var cards: Map<Int, AccountCard>
    private val main = Handler(Looper.getMainLooper())
    private val redraw = { draw() }
    /** В буфере оказался не код сервера. */
    private var wrongCode = false
    private var was = Work()
    /** Что из этого экрана сейчас видно: поменялось — карточки раздвигаются плавно. */
    private var layout: List<Any> = emptyList()
    /** «Готово» на кнопке держится несколько секунд. */
    private var done = false
    private val calmDown = Runnable { done = false; draw() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.edgeToEdge(this)
        was = Engine.work
        content = column(14).apply { setPadding(dp(16), dp(12), dp(16), dp(24)) }
        val root = column().apply {
            background = GridDrawable(resources.displayMetrics.density)
            addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; clipToPadding = false; addView(content) }, wide(0, 1f))
        }
        content.clipToPadding = false
        site = chip("Открыть сайт").apply { tag = "site"; setOnClickListener { openSite() } }
        content.addView(row().apply {
            minimumHeight = dp(52)
            addView(display("Чеки", 27f).apply { setPadding(dp(4), 0, 0, 0); isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(site, LinearLayout.LayoutParams(WRAP_CONTENT, dp(44)).apply { marginEnd = dp(8) })
            addView(ImageButton(context).apply {
                tag = "settings"
                setImageResource(R.drawable.ic_settings)
                background = card(Ui.WHITE, Ui.LINE, 14)
                contentDescription = "Настройки"
                setOnClickListener { startActivity(Intent(context, SettingsActivity::class.java)) }
            }, dp(44), dp(44))
        }, wide())

        road = Road(this)
        big = display("", 21f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        sub = text("", 14.5f, 400, Ui.FAINT)
        go = GoButton(this).apply { tag = "collect"; setOnClickListener { press() } }
        under = text("", 14f, 400, Ui.FAINT).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        content.addView(tile().apply {
            addView(road, wide())
            addView(big, wide().apply { topMargin = dp(12); marginStart = dp(4); marginEnd = dp(4) })
            addView(sub, wide().apply { topMargin = dp(3); bottomMargin = dp(14); marginStart = dp(4); marginEnd = dp(4) })
            addView(go, wide())
            addView(under, wide())
        }, wide())

        serverTitle = text("", 18f, 600).apply { isAccessibilityHeading = true }
        serverText = text("", 15.5f, 400, Ui.SOFT)
        server = tile().apply {
            addView(serverTitle)
            addView(serverText, wide().apply { topMargin = dp(4) })
            addView(button("Вставить код", 17f, 52, 16, Ui.BLUE).apply { tag = "server"; setOnClickListener { pasteCode() } }, wide().apply { topMargin = dp(12) })
        }
        content.addView(server, wide())

        nightTitle = text("", 17f, 600, Ui.NOTE_INK)
        nightText = text("", 15f, 400, Ui.NOTE_INK)
        night = tile(Ui.NOTE, Ui.NOTE_LINE).apply {
            tag = "night"
            addView(nightTitle)
            addView(nightText, wide().apply { topMargin = dp(4) })
            addView(button("Настроить", 17f, 50, 14, Ui.BLUE).apply { setOnClickListener { startActivity(Intent(context, SettingsActivity::class.java)) } }, wide().apply { topMargin = dp(12) })
            nightOk = link("").apply { tag = "confirm"; setOnClickListener { Engine.confirm() } }
            addView(nightOk, wide().apply { topMargin = dp(4) })
        }
        content.addView(night, wide())

        cards = Engine.ACCOUNTS.associateWith { a -> AccountCard(this, a).also { content.addView(it, wide()) } }
        Ui.fit(root)
        setContentView(root)
        if (state == null) enter()
    }

    /** Карточки поднимаются по очереди, один раз при открытии. */
    private fun enter() {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        for (i in 0 until content.childCount) content.getChildAt(i).apply {
            alpha = 0f; translationY = dp(26).toFloat()
            animate().alpha(1f).translationY(0f).setStartDelay(40L + i * 55).setDuration(480).setInterpolator(DecelerateInterpolator(2.2f)).start()
        }
    }

    override fun onStart() {
        super.onStart()
        Engine.listen(redraw)
        askNotifications()
        Engine.noteMissed()
        Engine.collectIfOld()
        draw()
    }
    override fun onStop() { Engine.forget(redraw); super.onStop() }
    override fun onDestroy() { main.removeCallbacks(calmDown); super.onDestroy() }

    /** Один раз, после первого входа: без разрешения не придёт «вход слетел». */
    private fun askNotifications() {
        val p = getPreferences(MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < 33 || Engine.ACCOUNTS.none { Engine.state(it).login == Login.OK } || p.getBoolean("asked", false)) return
        p.edit().putBoolean("asked", true).apply()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun press() {
        if (Engine.isBusy()) return
        main.removeCallbacks(calmDown); done = false
        go.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        Engine.collect()
    }

    private fun draw() {
        val states = Engine.ACCOUNTS.associateWith(Engine::state)
        val w = Engine.work
        val any = states.values.any { it.login == Login.OK }
        val fresh = states.values.sumOf { it.news.size }
        val code = Engine.server()
        val askCode = any && code in listOf(Server.NEW, Server.DENIED)
        val askNight = any && !Engine.isBusy() && !Background.trusted(this)

        val now = listOf(askCode, askNight, any, states.values.map { listOf(it.news.size.coerceAtMost(7), it.login, it.count > 0, it.trouble == Trouble.REFUSED && !it.busy) })
        if (layout.isNotEmpty() && layout != now && ValueAnimator.areAnimatorsEnabled()) TransitionManager.beginDelayedTransition(content, AutoTransition().setDuration(240).setOrdering(TransitionSet.ORDERING_TOGETHER))
        layout = now

        // Каждый забранный или отправленный чек пролетает по дороге.
        if (w.stage == Stage.FETCH && w.done > (if (was.stage == Stage.FETCH && was.total == w.total) was.done else 0)) road.fly(0)
        if (w.stage == Stage.SEND && w.done > was.done) repeat(minOf(4, w.done - was.done)) { road.fly(1) }
        if (w.end != null && w.number != was.number) {
            done = w.end == End.NEW || w.end == End.NONE
            main.removeCallbacks(calmDown); main.postDelayed(calmDown, 3500)
            go.performHapticFeedback(if (done) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
        }
        was = w
        road.stage = if (Engine.isBusy() && w.stage == Stage.IDLE) Stage.ASK else w.stage
        head(w, states.values.toList(), any, fresh)

        site.visibility = if (code == Server.NEW) View.GONE else View.VISIBLE
        server.visibility = if (askCode) View.VISIBLE else View.GONE
        serverTitle.text = if (code == Server.DENIED) "Серверу не подошёл код" else "Подключите сервер"
        serverText.text = if (wrongCode) "Сейчас скопировано что-то другое. Скопируйте код сервера целиком и нажмите ещё раз."
            else "Скопируйте код сервера и нажмите кнопку. Это нужно один раз."
        serverText.setTextColor(if (wrongCode) Ui.RED else Ui.SOFT)
        night.visibility = if (askNight) View.VISIBLE else View.GONE
        nightTitle.text = if (Engine.missed()) "Вчера приложение само не сработало" else "Разрешите работу в фоне"
        nightText.text = if (Engine.missed()) "Чеки не пропали, сейчас всё догоню. Проверьте разрешения, чтобы это не повторилось."
            else "Тогда чеки будут отправляться раз в сутки сами."
        nightOk.text = if (Engine.missed()) "Понятно, скрыть" else "Уже включено, скрыть"
        cards.forEach { (a, c) -> c.show(states.getValue(a)) }
    }

    /** Заголовок, пояснение и кнопка всегда говорят об одном. */
    private fun head(w: Work, s: List<AccountState>, any: Boolean, fresh: Int) {
        val all = s.sumOf { it.count }
        val waiting = s.sumOf { it.count - it.sent }
        val first = Engine.isFirstTime()
        val word = { n: Int -> Fmt.count(n, "новый чек", "новых чека", "новых чеков") }
        go.visibility = if (any) View.VISIBLE else View.GONE
        under.visibility = go.visibility
        fun say(t: String, d: String, color: Int = Ui.INK) {
            if (big.text.toString() != t) {
                big.text = t
                if (ValueAnimator.areAnimatorsEnabled()) { big.alpha = 0f; big.translationY = dp(9).toFloat(); big.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start() }
            }
            big.setTextColor(color)
            sub.text = d
        }
        under.text = when {
            Engine.isBusy() && first -> "Первый раз это надолго, до часа. Приложение можно закрыть"
            Engine.isBusy() -> "Приложение можно закрыть"
            w.end == End.OFFLINE -> "Проверьте, есть ли интернет"
            w.end == End.UNTRUSTED -> "Обычно помогает новая версия приложения"
            else -> "Раз в сутки чеки отправляются сами"
        }
        when (road.stage) {
            Stage.ASK -> { say("Спрашиваю ФНС", if (w.found > 0) "Найдено новых: ${w.found}" else "Есть ли новые чеки"); go.show(GoButton.Look.FETCH, "Проверяю ФНС", w.part); return }
            Stage.FETCH -> { say("Забираю чеки", if (w.found > 0) "Найдено новых: ${w.found}" else "Есть что забрать"); go.show(GoButton.Look.FETCH, "Забираю ${w.done} из ${w.total}", w.part); return }
            Stage.SEND -> { say("Отправляю на сайт", if (w.total > 0) "Осталось немного" else "Сверяюсь, всё ли на месте"); go.show(GoButton.Look.SEND, if (w.total > 0) "Отправляю ${w.done} из ${w.total}" else "Сверяюсь с сайтом", if (w.total > 0) w.part else .5f); return }
            Stage.IDLE -> Unit
        }
        val home = if (Engine.server() == Server.NEW) "Пока ждут в телефоне" else if (waiting > 0) "На сайт уйдут при следующей проверке" else "Уже на сайте"
        val bad = when {
            s.any { it.login == Login.LOST } -> "Нужен вход" to "Чеки не пропадут, они лежат в ФНС"
            s.any { it.login == Login.OK && it.trouble == Trouble.UNTRUSTED } -> "Телефон не узнал сайт ФНС" to "У сайта новый сертификат. Чеки не пропадут, они лежат в ФНС"
            s.any { it.login == Login.OK && it.trouble == Trouble.NO_CONNECTION } -> "Нет связи с ФНС" to "Чеки не пропадут, проверка повторится сама"
            s.any { it.login == Login.OK && it.trouble == Trouble.REFUSED } -> "ФНС ответила ошибкой" to "Чеки не пропадут, проверка повторится сама"
            Engine.server() == Server.FAILED -> "Сайт не ответил" to "Чеки сохранены в телефоне и уйдут позже"
            else -> null
        }
        when {
            !any -> say("Войдите в аккаунты", "Это нужно один раз, дальше всё само")
            bad != null -> say(bad.first, if (fresh > 0) "${word(fresh)}. ${bad.second}" else bad.second)
            fresh > 0 -> say(word(fresh), home, Ui.GREEN)
            w.end == End.NEW -> say(word(w.found), home, Ui.GREEN)
            done -> say("Новых чеков нет", if (waiting == 0 && Engine.server() == Server.OK) "Всё, что было, уже на сайте" else home)
            else -> say(if (waiting == 0 && all > 0) "Всё на сайте" else Fmt.count(all, "чек", "чека", "чеков"), if (waiting == 0 && all > 0) Fmt.count(all, "чек", "чека", "чеков") + " всего" else home)
        }
        when {
            bad != null && s.none { it.login == Login.LOST } -> go.show(GoButton.Look.WARN, "Проверить ещё раз")
            done -> go.show(GoButton.Look.DONE, if (w.end == End.NEW) "Готово" else "Проверено")
            else -> go.show(GoButton.Look.IDLE, "Забрать чеки")
        }
    }

    private fun openSite() {
        val home = Engine.home() ?: return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(home))) }
    }

    /** Код вставляется один раз: скопировать и нажать кнопку, печатать ничего не надо. */
    private fun pasteCode() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        wrongCode = !Engine.connect(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString())
        draw()
    }
}
