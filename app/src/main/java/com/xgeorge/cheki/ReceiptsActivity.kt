package com.xgeorge.cheki

import android.app.Activity
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.ListView
import android.widget.Toast
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.display
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.link
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Fmt
import com.xgeorge.cheki.core.Kind
import com.xgeorge.cheki.core.ReceiptView
import java.time.LocalDate
import kotlin.concurrent.thread

/** Полученные чеки одного аккаунта: сверить с сайтом, что всё пришло и товары на месте. */
class ReceiptsActivity : Activity() {
    private var account = 0
    private var fresh: Set<String> = emptySet()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.edgeToEdge(this)
        account = intent.getIntExtra("account", 0)
        val count = text("", 16f, 400, Ui.SOFT)
        val wait = text("Открываю чеки…", 17f, 400, Ui.SOFT).apply { setPadding(dp(24), dp(24), dp(24), 0) }
        val root = column().apply {
            background = GridDrawable(resources.displayMetrics.density)
            addView(row().apply {
                setPadding(dp(8), dp(4), dp(20), dp(4))
                addView(ImageButton(context).apply {
                    setImageResource(R.drawable.ic_back)
                    background = null
                    contentDescription = "Назад"
                    setOnClickListener { finish() }
                }, dp(48), dp(48))
                addView(display(Engine.name(account), 19f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(count)
            }, wide())
            addView(wait)
        }
        Ui.fit(root)
        setContentView(root)
        // Новые выделены в этот раз; список открыт — значит, их увидели.
        fresh = state?.getStringArrayList("fresh")?.toSet() ?: Engine.state(account).news.map { it.key }.toSet()
        Engine.seen(account)
        thread {
            val all = Engine.book(account).all()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                count.text = Fmt.count(all.size, "чек", "чека", "чеков")
                root.removeView(wait)
                root.addView(ListView(this).apply {
                    tag = "receipts"
                    divider = null
                    clipToPadding = false
                    setPadding(dp(16), dp(8), dp(16), dp(16))
                    setSelector(android.R.color.transparent)
                    adapter = List(all)
                }, wide(0, 1f))
                root.addView(link("Сохранить в файл").apply {
                    tag = "save"
                    setOnClickListener { startActivityForResult(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                            .putExtra(Intent.EXTRA_TITLE, "cheki_${account}_${LocalDate.now()}.json"), 1,
                    ) }
                }, wide())
            }
        }
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putStringArrayList("fresh", ArrayList(fresh)) }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val to = data?.data ?: return
        thread {
            val n = runCatching { contentResolver.openOutputStream(to, "wt")!!.bufferedWriter().use { Engine.book(account).export(it) } }
            runOnUiThread { Toast.makeText(this, n.fold({ "Сохранено: " + Fmt.count(it, "чек", "чека", "чеков") }, { "Файл не сохранился" }), Toast.LENGTH_LONG).show() }
        }
    }

    private inner class List(val all: kotlin.collections.List<ReceiptView>) : BaseAdapter() {
        override fun getCount() = all.size
        override fun getItem(i: Int) = all[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun isEnabled(i: Int) = false
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = column().apply {
            setPadding(0, 0, 0, dp(12))
            addView(card(all[i]), wide())
        }
    }

    private fun card(r: ReceiptView) = column(8).apply {
        val new = r.key in fresh
        background = PaperDrawable(resources.displayMetrics.density, if (new) Ui.FRESH else Ui.WHITE)
        setPadding(dp(18), dp(18), dp(18), dp(22))
        val title = Engine.shop(r.inn, r.shop)
        addView(pair(title, Fmt.money(r.total), 18f, 600), wide())
        val date = Fmt.receiptDate(r.date, LocalDate.now()) + if (r.kind == Kind.USUAL) "" else ", " + r.kind.label
        addView(text(if (new) "Новый · $date" else date, 15f, if (new) 600 else 400, if (new) Ui.GREEN else Ui.SOFT))
        addView(DashView(context), wide())
        if (r.items == null) addView(text("ФНС пока не отдала товары, попробую в следующий раз", 15f, 400, Ui.SOFT))
        r.items?.forEach {
            val q = if (it.quantity == 1.0) "" else " × ${Fmt.quantity(it.quantity)}"
            addView(pair(it.name + q, Fmt.money(it.sum), 15f, 400), wide())
        }
        if (title != r.shop) addView(text(r.shop, 13f, 400, Ui.FAINT).apply { setPadding(0, dp(4), 0, 0) })
    }

    private fun pair(name: String, sum: String, size: Float, weight: Int) = LinearLayout(this).apply {
        addView(text(name, size, weight).apply { setPadding(0, 0, dp(12), 0) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(text(sum, size, maxOf(weight, 500)).apply { paintFlags = paintFlags or Paint.SUBPIXEL_TEXT_FLAG })
    }
}
