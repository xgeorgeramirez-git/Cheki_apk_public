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
import android.widget.Button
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
import com.xgeorge.cheki.core.Entry
import com.xgeorge.cheki.core.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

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
    /** Дорога и кнопка. Когда что-то не вышло, их место занимает [note]. */
    private lateinit var calm: View
    private lateinit var note: View
    private lateinit var noteTitle: TextView
    private lateinit var noteText: TextView
    private lateinit var fix: Button
    private lateinit var again: Button
    private lateinit var folds: LinearLayout
    private lateinit var recent: Fold
    private lateinit var checks: Fold
    private lateinit var rows: Map<Int, AccountRow>
    private val loader = Executors.newSingleThreadExecutor()
    /** Что сейчас в списке последних чеков: поменялось — читаем заново. */
    private var loaded: Any? = null
    private var logged: Any? = null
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
        calm = tile().apply {
            addView(road, wide())
            addView(big, wide().apply { topMargin = dp(12); marginStart = dp(4); marginEnd = dp(4) })
            addView(sub, wide().apply { topMargin = dp(3); bottomMargin = dp(14); marginStart = dp(4); marginEnd = dp(4) })
            addView(go, wide())
            addView(under, wide())
        }
        content.addView(calm, wide())

        noteTitle = display("", 19f, Ui.NOTE_INK).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        noteText = text("", 15f, 400, Ui.NOTE_INK)
        fix = button("", 17f, 52, 16, Ui.BLUE).apply { tag = "fix" }
        again = link("Проверить ещё раз").apply { tag = "again"; setOnClickListener { press() } }
        note = tile(Ui.NOTE, Ui.NOTE_LINE).apply {
            tag = "note"
            addView(noteTitle)
            addView(noteText, wide().apply { topMargin = dp(6) })
            addView(fix, wide().apply { topMargin = dp(14) })
            addView(again, wide().apply { topMargin = dp(4) })
        }
        content.addView(note, wide())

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

        recent = Fold(this, "Последние чеки", "recent") { draw() }
        checks = Fold(this, "Проверки", "checks") { draw() }
        checks.body.setPadding(0, 0, 0, dp(6))
        folds = tile(pad = 0).apply {
            clipToOutline = true
            addView(recent, wide())
            addView(DivideLine(context), wide(dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
            addView(checks, wide())
        }
        content.addView(folds, wide())
        recent.body.addView(text("Открываю чеки…", 15f, 400, Ui.FAINT).apply { setPadding(dp(16), dp(4), dp(16), dp(16)) }, wide())
        state?.let { recent.open = it.getBoolean("recent"); checks.open = it.getBoolean("checks") }

        rows = Engine.ACCOUNTS.associateWith { a -> AccountRow(this, a) }
        content.addView(tile().apply {
            addView(text("Аккаунты", 16f, 600).apply { isAccessibilityHeading = true })
            rows.values.forEach { addView(it, wide()) }
        }, wide())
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
    override fun onStop() { Engine.forget(redraw); Engine.looked(); super.onStop() }
    override fun onDestroy() { main.removeCallbacks(calmDown); loader.shutdown(); super.onDestroy() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putBoolean("recent", recent.open); o.putBoolean("checks", checks.open) }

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
        Engine.looked()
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

        val wrong = if (any && !Engine.isBusy()) problem(states) else null

        val now = listOf(askCode, askNight, any, wrong?.title ?: "", recent.open, checks.open, Engine.checks.isEmpty(), states.values.map { listOf(it.login, it.count > 0, it.trouble == Trouble.REFUSED && !it.busy) })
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
        calm.visibility = if (wrong == null) View.VISIBLE else View.GONE
        note.visibility = if (wrong == null) View.GONE else View.VISIBLE
        if (wrong != null) show(wrong)
        head(w, states.values.toList(), any)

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
        rows.forEach { (a, row) -> row.show(states.getValue(a), told = wrong?.account == a) }

        val all = states.values.sumOf { it.count }
        folds.visibility = if (all > 0 || Engine.checks.isNotEmpty()) View.VISIBLE else View.GONE
        recent.show(if (fresh == 0) "новых нет" else Fmt.count(fresh, "новый", "новых", "новых"), green = fresh > 0)
        checks.visibility = if (Engine.checks.isEmpty()) View.GONE else View.VISIBLE
        folds.getChildAt(1).visibility = checks.visibility
        val last = Engine.checks.firstOrNull()
        checks.show(when {
            Engine.isBusy() -> "идёт сейчас"
            last == null -> ""
            last.end in FINE -> moment(last.at)
            else -> "${moment(last.at)}, не вышло"
        })
        // Первый сбор кладёт сотни чеков подряд: пока он идёт, список не перечитывается.
        if (!Engine.isBusy() || fresh > 0) reload(listOf(all, fresh, states.values.map { it.name }, w.number))
        if (logged != Engine.checks) { logged = Engine.checks; fillChecks() }
    }

    private fun reload(what: Any) {
        if (loaded == what) return
        loaded = what
        loader.execute {
            val list = Engine.entries().take(RECENT)
            runOnUiThread { if (!isDestroyed) fillRecent(list) }
        }
    }

    private fun fillRecent(list: List<Entry>) = recent.body.run {
        removeAllViews()
        val marked = Engine.ACCOUNTS.flatMap { Engine.state(it).news }.map { it.key }.toSet()
        list.forEach { e ->
            val new = e.keys.any { it in marked }
            addView(DivideLine(context), wide(dp(1)).apply { if (!new) { marginStart = dp(16); marginEnd = dp(16) } })
            addView(receiptLine(e, new, whole = false).apply { if (new) setBackgroundColor(Ui.FRESH) }, wide())
        }
        addView(DivideLine(context), wide(dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
        addView(link("Все чеки").apply { tag = "all"; setOnClickListener { startActivity(Intent(context, ReceiptsActivity::class.java)) } }, wide())
    }

    private fun fillChecks() = checks.body.run {
        removeAllViews()
        Engine.checks.take(CHECKS).forEach { c ->
            addView(DivideLine(context), wide(dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
            addView(row().apply {
                setPadding(dp(16), dp(10), dp(16), dp(10))
                addView(Mark(context).apply { kind = if (c.end in FINE) Mark.Kind.OK else Mark.Kind.BAD }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
                addView(text(moment(c.at).replaceFirstChar(Char::uppercase), 15.5f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                val why = when (c.end) {
                    End.LOGIN.name -> "слетел вход"
                    End.OFFLINE.name -> "нет связи"
                    End.UNTRUSTED.name -> "не узнал сайт"
                    End.REFUSED.name -> "ошибка ФНС"
                    End.SERVER.name -> "сайт не ответил"
                    End.STOPPED.name -> "прервана"
                    else -> null
                }
                val came = if (c.found > 0) Fmt.count(c.found, "новый", "новых", "новых") else if (why == null) "новых нет" else null
                addView(text(listOfNotNull(came, why).joinToString(", "), 14.5f, 400, Ui.FAINT))
            }, wide())
        }
    }

    private fun moment(at: Long) = Fmt.at(LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault()), LocalDate.now())

    /** Что не вышло, цело ли всё и какая кнопка помогает. [account] — в какой аккаунт просит войти. */
    private class Problem(val title: String, val text: String, val button: String, val more: Boolean = false, val account: Int? = null, val act: () -> Unit)

    private fun problem(s: Map<Int, AccountState>): Problem? {
        val ready = s.values.filter { it.login == Login.OK }
        val lost = s.entries.firstOrNull { it.value.login == Login.LOST }
        return when {
            lost != null -> Problem("Нужен вход: ${lost.value.name}", "ФНС просит войти заново. Чеки целы, они лежат в ФНС и придут после входа.", "Войти заново", ready.isNotEmpty(), lost.key) { AccountRow.enter(this, lost.key) }
            ready.any { it.trouble == Trouble.UNTRUSTED } -> Problem("Телефон не узнал сайт ФНС", "У сайта новый сертификат. Чеки целы, они лежат в ФНС и придут позже.", "Скачать новую версию", true) { open(UPDATE) }
            ready.any { it.trouble == Trouble.NO_CONNECTION } -> Problem("Нет связи с ФНС", "Проверьте, есть ли интернет. Чеки целы, проверка повторится сама.", "Проверить ещё раз") { press() }
            ready.any { it.trouble == Trouble.REFUSED } -> Problem("ФНС ответила ошибкой", "Чеки целы, проверка повторится сама. Если ошибка не проходит, войдите заново.", "Проверить ещё раз") { press() }
            Engine.server() == Server.FAILED -> Problem("Сайт не ответил", "Чеки сохранены в телефоне и уйдут на сайт позже сами.", "Проверить ещё раз") { press() }
            else -> null
        }
    }

    private fun show(p: Problem) {
        if (noteTitle.text.toString() != p.title) noteTitle.text = p.title
        noteText.text = p.text
        fix.text = p.button
        fix.setOnClickListener { p.act() }
        again.visibility = if (p.more) View.VISIBLE else View.GONE
    }

    /** Заголовок, пояснение и кнопка всегда говорят об одном. Итог последней проверки остаётся, пока не пройдёт следующая. */
    private fun head(w: Work, s: List<AccountState>, any: Boolean) {
        val all = s.sumOf { it.count }
        val waiting = s.sumOf { it.count - it.sent }
        val first = Engine.isFirstTime()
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
        val next = Engine.nextWake()?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
        under.text = when {
            Engine.isBusy() && first -> "Первый раз это надолго, до часа. Приложение можно закрыть"
            Engine.isBusy() -> "Приложение можно закрыть"
            next == null || !Background.trusted(this) -> "Чеки проверяются раз в сутки"
            else -> "Следующая проверка ${Fmt.next(next, LocalDate.now())}"
        }
        val two = Engine.server() != Server.NEW
        when (road.stage) {
            Stage.ASK -> { say("Спрашиваю ФНС", if (w.found > 0) "Найдено новых: ${w.found}" else "Есть ли новые чеки"); go.show(GoButton.Look.FETCH, "Проверяю ФНС", w.part); return }
            Stage.FETCH -> { say("Забираю чеки из ФНС", if (two) "Шаг 1 из 2. Потом отправлю на сайт" else "Найдено новых: ${w.found}"); go.show(GoButton.Look.FETCH, "Забираю ${w.done} из ${w.total}", w.part); return }
            Stage.SEND -> { say("Отправляю на сайт", if (w.total > 0) "Шаг 2 из 2. Осталось немного" else "Шаг 2 из 2. Сверяюсь, всё ли на месте"); go.show(GoButton.Look.SEND, if (w.total > 0) "Отправляю ${w.done} из ${w.total}" else "Сверяюсь с сайтом", if (w.total > 0) w.part else .5f); return }
            Stage.IDLE -> Unit
        }
        val last = Engine.checks.firstOrNull()
        val home = if (!two) "пока ждут в телефоне" else if (waiting > 0) "на сайт уйдут при следующей проверке" else null
        when {
            !any -> say("Войдите в аккаунты", "Это нужно один раз, дальше всё само")
            last == null -> say(if (waiting == 0 && all > 0) "Всё на сайте" else Fmt.count(all, "чек", "чека", "чеков"), if (waiting == 0 && all > 0) Fmt.count(all, "чек", "чека", "чеков") + " всего" else home?.replaceFirstChar(Char::uppercase) ?: "Проверка ещё не проходила")
            last.found > 0 -> say(Fmt.arrived(last.found), "${moment(last.at).replaceFirstChar(Char::uppercase)}, ${home ?: if (last.found == 1) "уже на сайте" else "все уже на сайте"}", Ui.GREEN)
            last.end == End.STOPPED.name -> say("Проверка прервана", "Телефон остановил её ${moment(last.at)}. Продолжится сама")
            else -> say("Новых чеков нет", "Проверено ${moment(last.at)}, ${home?.let { "чеки $it" } ?: "всё на сайте"}")
        }
        if (done) go.show(GoButton.Look.DONE, if (w.end == End.NEW) "Готово" else "Проверено") else go.show(GoButton.Look.IDLE, "Проверить сейчас")
    }

    private fun openSite() {
        open(Engine.home() ?: return)
    }

    private fun open(address: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) } }

    /** Код вставляется один раз: скопировать и нажать кнопку, печатать ничего не надо. */
    private fun pasteCode() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        wrongCode = !Engine.connect(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString())
        draw()
    }

    private companion object {
        const val RECENT = 5
        const val CHECKS = 7
        const val UPDATE = "https://github.com/xgeorgeramirez-git/Cheki_apk_public/releases/latest"
        /** Проверка удалась. */
        val FINE = setOf(End.NEW.name, End.NONE.name)
    }
}
