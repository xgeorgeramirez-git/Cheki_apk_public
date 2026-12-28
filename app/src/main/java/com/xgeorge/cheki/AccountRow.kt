package com.xgeorge.cheki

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
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.TextView
import com.xgeorge.cheki.Ui.button
import com.xgeorge.cheki.Ui.card
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.link
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Fmt
import java.time.LocalDate

private typealias LP = LinearLayout.LayoutParams

/** Аккаунт в общей карточке: имя, что с ним и три числа. Живёт, пока открыт экран, меняются только надписи. */
class AccountRow(private val screen: Activity, private val a: Int) : LinearLayout(screen) {
    private val mark = Mark(context)
    private val name = context.text("", 17f, 600).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val line = context.text("", 14f, 400, Ui.FAINT)
    private val cells = listOf("новых", "всего", "на сайте").associateWith { context.text("", 17f, 600) }
    /** Нажатие открывает чеки только этого аккаунта. */
    private val numbers = LinearLayout(context).apply {
        tag = "list$a"
        isClickable = true; isFocusable = true
        minimumHeight = context.dp(48)
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { screen.startActivity(Intent(screen, ReceiptsActivity::class.java).putExtra("account", a)) }
    }
    private val login = context.button("Войти", 17f, 50, 14, Ui.CORAL).apply {
        tag = "login$a"
        setOnClickListener { enter(screen, a) }
    }
    /** ФНС ответила ошибкой: обычно помогает повтор, но сайт мог показать окно, на которое надо ответить. */
    private val relogin = context.link("Войти заново").apply {
        tag = "relogin$a"
        setOnClickListener { enter(screen, a) }
    }

    init {
        orientation = VERTICAL
        val title = context.row().apply {
            minimumHeight = context.dp(28)
            isClickable = true; isFocusable = true
            tag = "name$a"
            addView(name, LP(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = context.dp(7) })
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_pen) }, context.dp(15), context.dp(15))
            setOnClickListener { rename() }
        }
        cells.forEach { (what, number) ->
            numbers.addView(context.column(1).apply { addView(number); addView(context.text(what, 13f, 400, Ui.FAINT)) }, LP(0, WRAP_CONTENT, 1f))
        }
        addView(DivideLine(context), wide(context.dp(1)).apply { topMargin = context.dp(12); bottomMargin = context.dp(12) })
        addView(LinearLayout(context).apply {
            addView(mark, LP(context.dp(34), context.dp(34)).apply { marginEnd = context.dp(12); topMargin = context.dp(4) })
            addView(context.column().apply {
                addView(title)
                addView(line)
                addView(numbers, wide().apply { topMargin = context.dp(4) })
            }, LP(0, WRAP_CONTENT, 1f))
        }, wide())
        addView(login, wide().apply { topMargin = context.dp(10) })
        addView(relogin, wide())
    }

    /** [told] — о входе в этот аккаунт уже сказано в карточке наверху, второй кнопки не надо. */
    fun show(s: AccountState, told: Boolean) {
        if (name.text.toString() != s.name) name.text = s.name
        (name.parent as View).contentDescription = "${s.name}, переименовать"
        mark.kind = when {
            s.busy && !s.queued -> Mark.Kind.BUSY
            s.login == Login.NONE -> Mark.Kind.NONE
            s.login == Login.LOST || s.trouble != Trouble.NONE -> Mark.Kind.BAD
            else -> Mark.Kind.OK
        }
        val good = s.at?.let { Fmt.at(it, LocalDate.now()) }
        line.text = when {
            s.queued -> "Следующий на очереди"
            s.busy && s.month != null && s.total > 0 -> "Забираю ${s.month}: ${s.done} из ${s.total}"
            s.busy -> if (s.month == null) "Проверяю, есть ли новые" else "Проверяю ${s.month}"
            s.login == Login.NONE -> "Вход не выполнен"
            s.login == Login.LOST -> "Вход в ФНС слетел"
            good == null -> "Первая проверка ещё не закончена"
            s.trouble != Trouble.NONE -> "Удачно проверен $good"
            else -> "Проверен $good"
        }
        login.visibility = if (s.login == Login.NONE || (s.login == Login.LOST && !told)) View.VISIBLE else View.GONE
        relogin.visibility = if (s.login == Login.OK && s.trouble == Trouble.REFUSED && !s.busy) View.VISIBLE else View.GONE
        relogin.contentDescription = "Войти заново, ${s.name}"
        login.text = if (s.login == Login.NONE) "Войти" else "Войти заново"
        login.contentDescription = "${login.text}, ${s.name}"

        numbers.visibility = if (s.count > 0 || s.at != null) View.VISIBLE else View.GONE
        val site = Engine.server() != Server.NEW
        put("новых", s.news.size)
        put("всего", s.count)
        put("на сайте", s.sent)
        (cells.getValue("на сайте").parent as View).visibility = if (site) View.VISIBLE else View.INVISIBLE
        cells.getValue("новых").setTextColor(if (s.news.isEmpty()) Ui.INK else Ui.GREEN)
        numbers.contentDescription = "Новых ${s.news.size}, всего ${s.count}" + (if (site) ", на сайте ${s.sent}" else "") + ". Открыть чеки"
    }

    private fun put(what: String, n: Int) { cells.getValue(what).let { v: TextView -> if (v.text.toString() != Fmt.count(n)) v.text = Fmt.count(n) } }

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

    companion object {
        fun enter(screen: Activity, a: Int) = screen.startActivity(Intent(screen, LoginActivity::class.java).putExtra("account", a))
    }
}

class DivideLine(c: android.content.Context, color: Int = Ui.LINE) : View(c) { init { setBackgroundColor(color) } }
