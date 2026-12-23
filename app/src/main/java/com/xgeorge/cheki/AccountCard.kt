package com.xgeorge.cheki

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import com.xgeorge.cheki.Ui.button
import com.xgeorge.cheki.Ui.card
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.display
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.link
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Fmt
import com.xgeorge.cheki.core.NewReceipt
import java.time.LocalDate

private typealias LP = LinearLayout.LayoutParams

/** Карточка аккаунта. Живёт, пока открыт экран: меняются только надписи, поэтому анимации не сбиваются. */
class AccountCard(private val screen: Activity, private val a: Int) : LinearLayout(screen) {
    private val mark = Mark(context)
    private val name = context.text("", 17f, 600).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val line = context.text("", 14f, 400, Ui.FAINT)
    private val plus = context.display("", 16f, Ui.WHITE).apply {
        background = GradientDrawable().apply { setColor(Ui.GREEN); cornerRadius = context.dp(12).toFloat() }
        setPadding(context.dp(11), context.dp(8), context.dp(11), context.dp(8))
        visibility = View.GONE
    }
    /** Подробности: название слева, значение справа. */
    private val facts = context.column(9).apply { setPadding(0, context.dp(14), 0, context.dp(2)) }
    private val news = context.column()
    private val login = context.button("Войти", 17f, 50, 14, Ui.CORAL).apply {
        tag = "login$a"
        setOnClickListener { screen.startActivity(Intent(screen, LoginActivity::class.java).putExtra("account", a)) }
    }
    private val open = context.row().apply {
        tag = "list$a"
        minimumHeight = context.dp(48)
        isClickable = true; isFocusable = true
        addView(context.text("Посмотреть чеки", 15f, 500, Ui.BLUE), LP(0, WRAP_CONTENT, 1f))
        addView(context.text("›", 19f, 500, Ui.BLUE))
        setOnClickListener { screen.startActivity(Intent(screen, ReceiptsActivity::class.java).putExtra("account", a)) }
    }
    private var shown: List<NewReceipt> = emptyList()
    private var fresh = 0f
    private var tint: ValueAnimator? = null

    init {
        orientation = VERTICAL
        elevation = context.dp(3).toFloat()
        outlineSpotShadowColor = 0x552E281E
        setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(4))
        val title = context.row().apply {
            minimumHeight = context.dp(32)
            isClickable = true; isFocusable = true
            tag = "name$a"
            addView(name, LP(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = context.dp(7) })
            addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_pen) }, context.dp(15), context.dp(15))
            setOnClickListener { rename() }
        }
        addView(context.row().apply {
            addView(mark, LP(context.dp(38), context.dp(38)).apply { marginEnd = context.dp(12) })
            addView(context.column().apply { addView(title); addView(line) }, LP(0, WRAP_CONTENT, 1f))
            addView(plus)
        }, wide())
        addView(facts, wide())
        addView(news, wide())
        addView(login, wide().apply { topMargin = context.dp(12); bottomMargin = context.dp(12) })
        addView(DivideLine(context), wide(context.dp(1)).apply { topMargin = context.dp(10) })
        addView(open, wide())
    }

    fun show(s: AccountState) {
        if (name.text.toString() != s.name) name.text = s.name
        (name.parent as View).contentDescription = "${s.name}, переименовать"
        mark.kind = when {
            s.busy && !s.queued -> Mark.Kind.BUSY
            s.login == Login.NONE -> Mark.Kind.NONE
            s.login == Login.LOST || s.trouble != Trouble.NONE -> Mark.Kind.BAD
            else -> Mark.Kind.OK
        }
        line.text = when {
            s.queued -> "Следующий на очереди"
            s.busy && s.month != null && s.total > 0 -> "Забираю ${s.month}: ${s.done} из ${s.total}"
            s.busy -> if (s.month == null) "Проверяю, есть ли новые" else "Проверяю ${s.month}"
            s.login == Login.NONE -> "Вход не выполнен"
            s.login == Login.LOST -> "Вход в ФНС слетел"
            s.trouble == Trouble.NO_CONNECTION -> "Нет связи с ФНС"
            s.trouble == Trouble.REFUSED -> "ФНС ответила ошибкой"
            s.at != null -> "Вход в порядке"
            else -> "Первая проверка ещё не закончена"
        }
        // Сайт мог показать новое окно, на которое надо ответить: тогда помогает только повторный вход.
        val enter = s.login != Login.OK || (s.trouble == Trouble.REFUSED && !s.busy)
        login.visibility = if (enter) View.VISIBLE else View.GONE
        login.text = if (s.login == Login.NONE) "Войти" else "Войти заново"
        login.contentDescription = "${login.text}, ${s.name}"
        val some = if (s.count > 0) View.VISIBLE else View.GONE
        open.visibility = some; getChildAt(childCount - 2).visibility = some
        open.contentDescription = "Посмотреть чеки, ${s.count}"
        details(s)
        lines(s.news)
        paint(s)
    }

    private fun details(s: AccountState) {
        val today = LocalDate.now()
        val rows = if (s.count == 0 && s.at == null) emptyList() else listOfNotNull(
            "Последняя проверка" to (s.at?.let { Fmt.moment(it, today) } ?: "ещё не закончена"),
            ("Добавилось в прошлый раз" to Fmt.count(s.added)).takeIf { s.at != null },
            "Всего чеков" to Fmt.count(s.count),
            ((if (s.sent < s.count) "На сайте, остальные ждут" else "На сайте") to Fmt.count(s.sent)).takeIf { Engine.server() != Server.NEW },
            s.latest?.let { "Последний чек" to Engine.shop(it.inn, it.shop) + ", " + (if (it.isRefund) "возврат " else "") + Fmt.money(it.total) },
            s.latest?.let { "Дата чека" to Fmt.receiptDate(it.date, today) },
        )
        facts.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        while (facts.childCount > rows.size) facts.removeViewAt(facts.childCount - 1)
        while (facts.childCount < rows.size) facts.addView(LinearLayout(context).apply {
            addView(context.text("", 15f, 400, Ui.SOFT), LP(0, WRAP_CONTENT, 1f).apply { marginEnd = context.dp(12) })
            addView(context.text("", 15f, 600).apply { gravity = Gravity.END; maxWidth = resources.displayMetrics.widthPixels * 6 / 10 })
        }, wide())
        rows.forEachIndexed { i, (name, value) ->
            val row = facts.getChildAt(i) as LinearLayout
            (row.getChildAt(0) as TextView).let { if (it.text.toString() != name) it.text = name }
            (row.getChildAt(1) as TextView).let { if (it.text.toString() != value) it.text = value }
        }
    }

    private fun lines(list: List<NewReceipt>) {
        if (list == shown) return
        val grown = list.size > shown.size && list.take(shown.size) == shown
        val from = if (grown) shown.size else 0
        val first = shown.isEmpty()
        shown = list
        plus.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        plus.text = "+${list.size}"
        plus.contentDescription = "Новых: ${list.size}"
        news.removeViews(minOf(from, news.childCount), news.childCount - minOf(from, news.childCount))
        // Сверху самые новые из показанных; длинный хвост виден в списке.
        for (i in from until list.size) if (news.childCount < MOST) news.addView(entry(list[i]).also { if (ValueAnimator.areAnimatorsEnabled()) arrive(it) }, wide())
        if (list.size > MOST) {
            news.findViewWithTag<View>("more")?.let(news::removeView)
            news.addView(context.text("и ещё ${list.size - MOST}", 15f, 400, Ui.SOFT).apply { tag = "more"; setPadding(0, context.dp(10), 0, 0) }, wide())
        }
        if (list.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()) {
            val s = if (first) 0f else .75f
            plus.scaleX = s; plus.scaleY = s
            plus.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(OvershootInterpolator(2.2f)).start()
        }
    }

    private fun entry(r: NewReceipt) = context.column().apply {
        addView(DivideLine(context, 0x3318794E), wide(context.dp(1)).apply { topMargin = context.dp(if (news.childCount == 0) 12 else 0) })
        addView(context.row().apply {
            setPadding(0, context.dp(10), 0, context.dp(10))
            addView(context.text(Engine.shop(r.inn, r.shop), 16f), LP(0, WRAP_CONTENT, 1f).apply { marginEnd = context.dp(12) })
            addView(context.text((if (r.sum < 0) "возврат " else "") + Fmt.money(kotlin.math.abs(r.sum)), 16f, 600))
        }, wide())
    }

    private fun arrive(v: View) {
        v.alpha = 0f; v.translationY = -context.dp(14).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(460).setInterpolator(DecelerateInterpolator(2.4f)).start()
    }

    /** Зелёная, пока есть непосмотренные чеки; жёлтая, если нужен вход. */
    private fun paint(s: AccountState) {
        if (s.login == Login.LOST) { tint?.cancel(); fresh = 0f; background = context.card(Ui.NOTE, Ui.NOTE_LINE); return }
        val goal = if (s.news.isEmpty()) 0f else 1f
        if (fresh == goal && background != null && tint?.isRunning != true) { background = tone(fresh); return }
        if (tint?.isRunning == true) return
        tint = ValueAnimator.ofFloat(fresh, goal).setDuration(520).apply {
            addUpdateListener { fresh = it.animatedValue as Float; background = tone(fresh) }
            start()
        }
    }

    private fun tone(t: Float): GradientDrawable {
        val e = android.animation.ArgbEvaluator()
        return context.card(e.evaluate(t, Ui.WHITE, Ui.FRESH) as Int, e.evaluate(t, Ui.LINE, Ui.FRESH_LINE) as Int)
    }

    /** Лист снизу, как на сайте: имя, подсказка, «Сохранить». */
    private fun rename() = Dialog(screen, R.style.Sheet).run {
        val edit = EditText(context).apply {
            tag = "rename"
            setText(Engine.name(a)); selectAll()
            filters = arrayOf(InputFilter.LengthFilter(24))
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Ui.face(context, 400); setTextColor(Ui.INK)
            background = context.card(Ui.WHITE, Ui.BLUE, 14)
            setPadding(context.dp(14), 0, context.dp(14), 0)
            contentDescription = "Имя аккаунта"
        }
        val keep = { Engine.rename(a, edit.text.toString()); dismiss() }
        edit.setOnEditorActionListener { _, _, _ -> keep(); true }
        setContentView(context.column(14).apply {
            background = GradientDrawable().apply { setColor(Ui.WHITE); val r = context.dp(28).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(context.dp(20), context.dp(22), context.dp(20), context.dp(22))
            addView(context.text("Имя аккаунта", 19f, 600))
            addView(edit, wide(context.dp(54)))
            addView(context.text("На сайте имя тоже поменяется", 14f, 400, Ui.FAINT))
            addView(context.button("Сохранить", 17f, 56, 18, Ui.BLUE).apply { tag = "keep"; setOnClickListener { keep() } }, wide())
            Ui.fit(this)
        })
        window!!.apply {
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        show()
        edit.requestFocus()
        Unit
    }

    private companion object { const val MOST = 6 }
}

class DivideLine(c: android.content.Context, color: Int = Ui.LINE) : View(c) { init { setBackgroundColor(color) } }
