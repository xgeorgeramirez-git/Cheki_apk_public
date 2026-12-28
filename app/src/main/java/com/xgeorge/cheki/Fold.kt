package com.xgeorge.cheki

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Entry
import com.xgeorge.cheki.core.Fmt
import com.xgeorge.cheki.core.Kind
import java.time.LocalDate

/** Строка, которая раскрывается по нажатию: название слева, главное справа. */
class Fold(c: Context, private val title: String, mark: String, private val toggled: () -> Unit) : LinearLayout(c) {
    private val value = context.text("", 14.5f, 400, Ui.FAINT)
    private val arrow = ImageView(context).apply { setImageResource(R.drawable.ic_down) }
    private val head = context.row()
    val body: LinearLayout = context.column().apply { visibility = View.GONE }

    var open = false
        set(v) {
            field = v
            body.visibility = if (v) View.VISIBLE else View.GONE
            arrow.animate().rotation(if (v) 180f else 0f).setDuration(220).start()
            describe()
        }

    init {
        orientation = VERTICAL
        head.tag = mark
        head.minimumHeight = context.dp(54)
        head.isClickable = true
        head.isFocusable = true
        head.setPadding(context.dp(16), 0, context.dp(16), 0)
        head.addView(context.text(title, 16f, 600), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(value, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(12); marginEnd = context.dp(10) })
        head.addView(arrow, context.dp(18), context.dp(18))
        head.setOnClickListener { open = !open; toggled() }
        addView(head, wide())
        addView(body, wide())
    }

    fun show(s: String, green: Boolean = false) {
        if (value.text.toString() != s) value.text = s
        value.setTextColor(if (green) Ui.GREEN else Ui.FAINT)
        value.typeface = Ui.face(context, if (green) 600 else 400)
        describe()
    }

    private fun describe() { head.contentDescription = "$title, ${value.text}, ${if (open) "свернуть" else "раскрыть"}" }
}

/**
 * Чек одной строкой: магазин, сумма, под ними когда и чей.
 * [whole] — строка из полного списка: день уже в заголовке, зато видно, сколько товаров.
 */
fun Context.receiptLine(e: Entry, fresh: Boolean, whole: Boolean): LinearLayout {
    val r = e.view
    val t = Fmt.parse(r.date)
    val about = listOfNotNull(
        if (t == null) r.date.ifEmpty { null } else if (whole) Fmt.time(t) else Fmt.at(t, LocalDate.now()),
        e.accounts.joinToString(" и ") { Engine.name(it) }.takeIf { Engine.ACCOUNTS.count { a -> Engine.state(a).count > 0 } > 1 },
        if (!whole) null else r.items?.let { Fmt.count(it.size, "товар", "товара", "товаров") } ?: "товары ещё не пришли",
        r.kind.label.takeIf { r.kind != Kind.USUAL },
    ).joinToString(" · ")
    val sub = SpannableStringBuilder()
    if (fresh) sub.append("Новый", ForegroundColorSpan(Ui.GREEN), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append(" · ")
    sub.append(about)
    val top = LinearLayout(this)
    top.addView(text(Engine.shop(r.inn, r.shop), 16f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
    top.addView(text(Fmt.money(if (r.isRefund) -r.total else r.total), 16f, 600))
    val out = column(4)
    out.setPadding(dp(16), dp(11), dp(16), dp(11))
    out.addView(top, wide())
    out.addView(text(sub, 14f, 400, Ui.FAINT), wide())
    return out
}
