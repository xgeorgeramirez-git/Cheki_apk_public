package com.xgeorge.cheki.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** denied — сервер работает, но ключ ему не подошёл. */
class ServerException(message: String, val denied: Boolean = false) : Exception(message)

/** Один и тот же чек узнаётся по ФН и ФД, в каком бы аккаунте он ни был. Нет их — по ключу ФНС. */
fun uid(receipt: JSONObject, fiscal: JSONObject?): String {
    fun f(k: String) = listOfNotNull(fiscal, receipt).firstNotNullOfOrNull { o -> if (o.isNull(k)) null else o.optString(k).trim().ifEmpty { null } }
    val fn = f("fiscalDriveNumber")
    val fd = f("fiscalDocumentNumber")
    return if (fn != null && fd != null) "$fn:$fd" else "key:${receipt.getString("key")}"
}

/** Что сервер уже принял, на оба аккаунта сразу. Чек без товаров помечен «~»: придут товары — уйдёт ещё раз. */
class SentList(private val file: File) {
    private val known: MutableSet<String> by lazy { if (file.exists()) file.readLines().filter(String::isNotEmpty).toMutableSet() else mutableSetOf() }

    fun covers(uid: String, complete: Boolean) = uid in known || (!complete && "$uid~" in known)

    fun add(uids: List<Pair<String, Boolean>>) {
        val lines = uids.map { (u, complete) -> if (complete) u else "$u~" }.filter { it !in known }
        if (lines.isEmpty()) return
        FileOutputStream(file, true).use { o -> o.write(lines.joinToString("") { "$it\n" }.toByteArray()); o.fd.sync() }
        known += lines
    }
}

/** Отправляет на сервер только то, чего там ещё нет. Отметка ставится после ответа сервера, не раньше. */
class Sender(
    private val url: String,
    private val key: String,
    private val http: Transport,
    private val sent: SentList,
    private val log: (String) -> Unit = {},
) {
    /** Возвращает, сколько чеков ушло. */
    fun send(account: Int, book: ReceiptBook, stop: () -> Boolean = { false }, progress: (left: Int) -> Unit = {}): Int {
        var gone = 0
        val waiting = book.unsent()
        var left = waiting.size
        for (names in waiting.chunked(BATCH)) {
            if (stop()) throw Stopped()
            val all = names.map { n -> n to book.raw(n) }.map { (n, o) ->
                val f = o.optJSONObject("fiscal")
                Triple(n, o, uid(o.getJSONObject("receipt"), f) to (f != null))
            }
            // Этот же чек уже ушёл из другого аккаунта, или встретился в пачке дважды.
            val fresh = all.filter { (_, _, u) -> !sent.covers(u.first, u.second) }.distinctBy { it.third.first }
            if (fresh.isNotEmpty()) {
                post(account, fresh.map { (_, o, u) -> JSONObject(o.toString()).put("uid", u.first) })
                sent.add(fresh.map { it.third })
                gone += fresh.size
            }
            all.forEach { (n, _, _) -> book.markSent(n) }
            left -= names.size
            progress(left)
        }
        return gone
    }

    /** Пустая посылка: подходит ли серверу ключ. */
    fun check() = post(1, emptyList())

    private fun post(account: Int, receipts: List<JSONObject>) {
        val body = JSONObject().put("account", account).put("receipts", JSONArray(receipts)).toString()
        val a = try {
            http.post(url, mapOf("Content-Type" to "application/json;charset=UTF-8", "Accept" to "application/json", "X-Cheki-Key" to key), body)
        } catch (e: IOException) {
            throw ServerException("${e.javaClass.simpleName}: ${e.message}")
        }
        // Просто «200» мало: так ответит и чужая страница. Сервер обязан подтвердить, сколько чеков принял.
        val n = runCatching { JSONObject(a.body) }.getOrNull()?.optInt("accepted", -1)
        log("сервер: код ${a.code}, принято ${n ?: "нет ответа"} из ${receipts.size}")
        if (a.code !in 200..299 || n != receipts.size) throw ServerException("код ${a.code}, принято $n из ${receipts.size}", denied = a.code == 403)
    }

    companion object { const val BATCH = 50 }
}
