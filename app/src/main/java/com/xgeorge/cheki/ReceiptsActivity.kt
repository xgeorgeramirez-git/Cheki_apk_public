package com.xgeorge.cheki

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.xgeorge.cheki.Ui.box
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.display
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.link
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Entry
import com.xgeorge.cheki.core.Fmt
import com.xgeorge.cheki.core.ReceiptBook
import java.time.LocalDate
import kotlin.concurrent.thread

/** Все чеки по дням, сразу из обоих аккаунтов или из одного. Нажатие на чек показывает товары. */
class ReceiptsActivity : Activity() {
    /** 0 — оба аккаунта. */
    private var account = 0
    private var all: List<Entry> = emptyList()
    private var marked: Set<String> = emptySet()
    private val opened = mutableSetOf<String>()
    private lateinit var count: TextView
    private lateinit var tabs: LinearLayout
    private val days = Days()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.edgeToEdge(this)
        account = state?.getInt("account") ?: intent.getIntExtra("account", 0)
        state?.getStringArrayList("opened")?.let(opened::addAll)
        marked = Engine.ACCOUNTS.flatMap { Engine.state(it).news }.map { it.key }.toSet()
        count = text("", 16f, 400, Ui.SOFT)
        tabs = LinearLayout(this).apply {
            background = box(0xFFE9E5DA.toInt(), 14)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            visibility = View.GONE
        }
        val wait = text("Открываю чеки…", 17f, 400, Ui.SOFT).apply { setPadding(dp(24), dp(24), dp(24), 0) }
        val root = column()
        root.background = GridDrawable(resources.displayMetrics.density)
        root.addView(row().apply {
            setPadding(dp(8), dp(4), dp(20), dp(4))
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_back)
                background = null
                contentDescription = "Назад"
                setOnClickListener { finish() }
            }, dp(48), dp(48))
            addView(display("Все чеки", 20f).apply { isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(count)
        }, wide())
        root.addView(tabs, wide().apply { marginStart = dp(16); marginEnd = dp(16); topMargin = dp(4) })
        root.addView(wait)
        Ui.fit(root)
        setContentView(root)
        thread {
            val list = Engine.entries()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                all = list
                root.removeView(wait)
                root.addView(ListView(this).apply {
                    tag = "receipts"
                    divider = null
                    clipToPadding = false
                    setPadding(dp(16), 0, dp(16), dp(16))
                    setSelector(android.R.color.transparent)
                    adapter = days
                }, wide(0, 1f))
                root.addView(link("Сохранить в файл").apply {
                    tag = "save"
                    setOnClickListener { startActivityForResult(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                            .putExtra(Intent.EXTRA_TITLE, "cheki_${if (account == 0) "vse" else account.toString()}_${LocalDate.now()}.json"), 1,
                    ) }
                }, wide())
                choose(account)
            }
        }
    }

    override fun onSaveInstanceState(o: Bundle) {
        super.onSaveInstanceState(o)
        o.putInt("account", account)
        o.putStringArrayList("opened", ArrayList(opened))
    }

    /** Переключатель «Все» и по имени на аккаунт. Чеки только в одном — выбирать нечего. */
    private fun choose(a: Int) {
        account = a
        val some = Engine.ACCOUNTS.filter { n -> all.any { n in it.accounts } }
        tabs.visibility = if (some.size > 1) View.VISIBLE else View.GONE
        tabs.removeAllViews()
        for (n in listOf(0) + some) tabs.addView(text(if (n == 0) "Все" else Engine.name(n), 15f, 500).apply {
            tag = "tab$n"
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = dp(44)
            setPadding(dp(8), 0, dp(8), 0)
            isSelected = n == a
            if (n == a) background = box(Ui.WHITE, 11)
            isClickable = true
            isFocusable = true
            setOnClickListener { choose(n) }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val mine = if (a == 0) all else all.filter { a in it.accounts }
        count.text = Fmt.count(mine.size)
        count.contentDescription = Fmt.count(mine.size, "чек", "чека", "чеков")
        days.show(mine)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val to = data?.data ?: return
        val books = (if (account == 0) Engine.ACCOUNTS else listOf(account)).map(Engine::book)
        thread {
            val n = runCatching { contentResolver.openOutputStream(to, "wt")!!.bufferedWriter().use { ReceiptBook.export(books, it) } }
            runOnUiThread { Toast.makeText(this, n.fold({ "Сохранено: " + Fmt.count(it, "чек", "чека", "чеков") }, { "Файл не сохранился" }), Toast.LENGTH_LONG).show() }
        }
    }

    private class Line(val entry: Entry, val first: Boolean, val last: Boolean)

    /** Строки списка: заголовок дня или чек. Чеки одного дня лежат на общем белом листе. */
    private inner class Days : BaseAdapter() {
        private var items: List<Any> = emptyList()

        fun show(list: List<Entry>) {
            val today = LocalDate.now()
            items = list.groupBy { e -> Fmt.parse(e.view.date)?.let { Fmt.day(it.toLocalDate(), today) } ?: "Без даты" }
                .flatMap { (day, l) -> listOf<Any>(day) + l.mapIndexed { i, e -> Line(e, i == 0, i == l.size - 1) } }
            notifyDataSetChanged()
        }

        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun isEnabled(i: Int) = false
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = when (val item = items[i]) {
            is Line -> sheet(item)
            else -> text(item.toString(), 16f, 600).apply { setPadding(dp(4), dp(18), dp(4), dp(8)); isAccessibilityHeading = true }
        }
    }

    private fun sheet(l: Line): View {
        val e = l.entry
        val new = e.keys.any { it in marked }
        val open = e.view.uid in opened
        val r = dp(20).toFloat()
        val top = if (l.first) r else 0f
        val low = if (l.last) r else 0f
        val out = column()
        out.background = GradientDrawable().apply { setColor(if (new) Ui.FRESH else Ui.WHITE); cornerRadii = floatArrayOf(top, top, top, top, low, low, low, low) }
        if (!l.first) out.addView(DivideLine(this), wide(dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
        val line = receiptLine(e, new, whole = true)
        line.tag = "row:${e.view.key}"
        line.isClickable = true
        line.isFocusable = true
        line.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, if (open) "скрыть товары" else "показать товары"))
            }
        }
        line.setOnClickListener {
            if (!opened.remove(e.view.uid)) opened += e.view.uid
            days.notifyDataSetChanged()
        }
        out.addView(line, wide())
        if (open) out.addView(goods(e), wide())
        return out
    }

    private fun goods(e: Entry): View {
        val v = e.view
        val out = column(8)
        out.setPadding(dp(16), dp(2), dp(16), dp(14))
        out.addView(DashView(this), wide())
        val items = v.items
        if (items == null) out.addView(text("ФНС пока не отдала товары, попробую в следующий раз", 15f, 400, Ui.SOFT), wide())
        items?.forEach {
            val q = if (it.quantity == 1.0) "" else " × ${Fmt.quantity(it.quantity)}"
            out.addView(LinearLayout(this).apply {
                addView(text(it.name + q, 15f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
                addView(text(Fmt.money(it.sum), 15f, 500))
            }, wide())
        }
        if (Engine.shop(v.inn, v.shop) != v.shop) out.addView(text(v.shop, 13f, 400, Ui.FAINT), wide())
        return out
    }
}
