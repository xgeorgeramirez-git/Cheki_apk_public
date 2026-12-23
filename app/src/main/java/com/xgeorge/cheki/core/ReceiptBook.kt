package com.xgeorge.cheki.core

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Чеки одного аккаунта на телефоне: один чек — один файл. Ничего не удаляет. */
class ReceiptBook(private val dir: File) {
    private fun file(key: String): File {
        val h = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$h.json")
    }

    fun has(key: String) = file(key).exists()

    /** Чек сохранён вместе с товарами. Без товаров — попробуем ещё раз в следующий раз. */
    fun isComplete(key: String) = file(key).let { it.exists() && !read(it).isNull("fiscal") }

    fun put(receipt: JSONObject, fiscal: JSONObject?) {
        val f = file(receipt.getString("key"))
        if (fiscal == null && f.exists()) return
        dir.mkdirs()
        val tmp = File(dir, f.name + ".tmp")
        val text = JSONObject().put("receipt", receipt).put("fiscal", fiscal ?: JSONObject.NULL).toString()
        // Сначала на диск, потом имя: телефон, севший в эту секунду, не оставит вместо чека пустой файл.
        FileOutputStream(tmp).use { it.write(text.toByteArray()); it.fd.sync() }
        check(tmp.renameTo(f)) { "чек не записался" }
        // Дошли товары к чеку, который уже отправлен без них: его надо отправить ещё раз.
        mark(f.name).delete()
    }

    /**
     * Файлы, которые телефон не дописал: один такой останавливал бы и сбор, и отправку. Они откладываются, а не удаляются,
     * чек заново придёт из ФНС. Возвращает, сколько нашлось.
     */
    fun heal(): Int = names().map { File(dir, it) }.filterNot(::whole).onEach { it.renameTo(File(it.path + ".broken")) }.size

    private fun whole(f: File) = f.length() > 1 && RandomAccessFile(f, "r").use { it.seek(it.length() - 1); it.read() == '}'.code }

    fun all(): List<ReceiptView> = names().map { ReceiptView.of(raw(it)) }.sortedByDescending { it.date }

    fun count() = names().size
    fun sentCount() = dir.list { _, n -> n.endsWith(SENT) }.orEmpty().size

    /** Имена файлов чеков, которых ещё нет на сервере. */
    fun unsent(): List<String> = names().filter { !mark(it).exists() }
    fun markSent(name: String) { mark(name).createNewFile() }
    fun sent(): List<String> = names().filter { mark(it).exists() }
    /** Сервер потерял этот чек: пусть уйдёт ещё раз. */
    fun unmark(name: String) { mark(name).delete() }
    /** Тот же вид, что у прежней выгрузки из браузера: {count, receipts:[{receipt, fiscal}]}. */
    fun export(out: java.io.Writer): Int {
        val n = names()
        out.write("{\"count\":${n.size},\"receipts\":[")
        n.forEachIndexed { i, name -> if (i > 0) out.write(","); out.write(raw(name).toString()) }
        out.write("]}")
        return n.size
    }
    fun raw(name: String) = read(File(dir, name))

    private fun names(): List<String> = dir.list { _, n -> n.endsWith(".json") }.orEmpty().sorted()
    private fun mark(name: String) = File(dir, name.removeSuffix(".json") + SENT)

    private fun read(f: File) = JSONObject(f.readText())

    private companion object { const val SENT = ".sent" }
}

data class Item(val name: String, val quantity: Double, val sum: Double)

/** Магазин с доставкой пробивает два чека на один заказ: когда заплатили и когда отдали. */
enum class Kind(val label: String) { USUAL(""), PAID("оплата заказа"), GIVEN("выдача, оплачено раньше"), REFUND("возврат") }

data class ReceiptView(
    /** Продавец так, как он записан в чеке. */
    val shop: String,
    val date: String,
    val total: Double,
    val isRefund: Boolean,
    /** null — ФНС не отдала состав чека. */
    val items: List<Item>?,
    val key: String = "",
    val inn: String? = null,
    val kind: Kind = Kind.USUAL,
) {
    companion object {
        fun of(o: JSONObject): ReceiptView {
            val r = o.getJSONObject("receipt")
            val f = o.optJSONObject("fiscal")
            val items = f?.optJSONArray("items")
            val refund = f?.optInt("operationType") == 2
            val ways = (0 until (items?.length() ?: 0)).map { items!!.getJSONObject(it).optInt("paymentType") }
            return ReceiptView(
                shop = first(r.text("kktOwner"), f?.text("user"), f?.text("retailPlace")) ?: "Без названия",
                date = first(f?.text("dateTime"), r.text("createdDate"), r.text("receiveDate")) ?: "",
                total = f?.optDouble("totalSum")?.takeIf { !it.isNaN() } ?: r.optDouble("totalSum", 0.0),
                isRefund = refund,
                items = if (f == null) null else (0 until (items?.length() ?: 0)).map {
                    val i = items!!.getJSONObject(it)
                    Item(i.text("name")?.let(Shops::goods) ?: "Без названия", i.optDouble("quantity", 1.0), i.optDouble("sum", 0.0))
                },
                key = r.optString("key"),
                inn = first(r.text("kktOwnerInn"), f?.text("userInn")),
                kind = when {
                    refund -> Kind.REFUND
                    ways.isNotEmpty() && ways.all { it in 1..3 } -> Kind.PAID
                    (f?.optDouble("prepaidSum", 0.0) ?: 0.0) > 0 -> Kind.GIVEN
                    else -> Kind.USUAL
                },
            )
        }

        private fun JSONObject.text(k: String) = if (isNull(k)) null else optString(k).trim().ifEmpty { null }
        private fun first(vararg s: String?) = s.firstOrNull { it != null }
    }
}
