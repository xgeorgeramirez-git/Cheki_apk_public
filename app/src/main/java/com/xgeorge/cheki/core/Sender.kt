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

    /** Файл подменяется целиком: обрыв посередине не испортит учёт. */
    fun drop(uids: Set<String>) {
        if (uids.none { it in known }) return
        known -= uids
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { o -> o.write(known.joinToString("") { "$it\n" }.toByteArray()); o.fd.sync() }
        check(tmp.renameTo(file)) { "учёт не записался" }
    }
}

/** Отправляет на сервер только то, чего там ещё нет. Отметка ставится после ответа сервера, не раньше. */
class Sender(
    private val url: String,
    private val key: String,
    private val http: Transport,
    private val sent: SentList,
    /** Сервер прислал имена магазинов, ИНН → имя. */
    private val names: (JSONObject) -> Unit = {},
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

    /**
     * Пустая посылка: подходит ли серверу ключ. Заодно говорит, чем кончилась проверка аккаунта в ФНС
     * ([state]: ok, lost, refused) и как владелец его назвал: по этому сайт видит, что чеки не замолчали.
     */
    fun check(account: Int = 1, state: String? = null, name: String? = null) =
        post(account, emptyList(), JSONObject().put("state", state).put("name", name?.ifBlank { null }))

    /**
     * Сверка: сервер могли восстановить из вчерашней копии, и сегодняшних чеков на нём нет.
     * Чего нет — снова считается неотправленным. Старый сервер сверяться не умеет, это не ошибка.
     */
    fun reconcile(book: ReceiptBook): Int {
        val names = book.sent().associateWith { n ->
            val o = book.raw(n); val f = o.optJSONObject("fiscal")
            uid(o.getJSONObject("receipt"), f) + if (f == null) "~" else ""
        }
        if (names.isEmpty()) return 0
        val uids = names.values.toSet()
        val a = try { send("${url.substringBeforeLast('/')}/have", JSONObject().put("uids", JSONArray(uids)).toString()) } catch (e: ServerException) { return 0 }
        val o = runCatching { JSONObject(a.body) }.getOrNull()
        if (a.code == 200) o?.optJSONObject("names")?.let(this.names)
        val list = o?.optJSONArray("missing")
        if (a.code != 200 || list == null || o.optInt("checked", -1) != uids.size) return 0
        val gone = (0 until list.length()).map(list::getString).toSet() intersect uids
        sent.drop(gone)
        names.filterValues { it in gone }.keys.forEach(book::unmark)
        if (gone.isNotEmpty()) log("сверка: на сервере нет ${gone.size}, отправлю снова")
        return gone.size
    }

    private fun send(to: String, body: String): Answer = try {
        http.post(to, mapOf("Content-Type" to "application/json;charset=UTF-8", "Accept" to "application/json", "X-Cheki-Key" to key), body)
    } catch (e: IOException) {
        throw ServerException("${e.javaClass.simpleName}: ${e.message}")
    }

    private fun post(account: Int, receipts: List<JSONObject>, more: JSONObject = JSONObject()) {
        val body = more.put("account", account).put("receipts", JSONArray(receipts)).toString()
        val a = send(url, body)
        // Просто «200» мало: так ответит и чужая страница. Сервер обязан подтвердить, сколько чеков принял.
        val n = runCatching { JSONObject(a.body) }.getOrNull()?.optInt("accepted", -1)
        log("сервер: код ${a.code}, принято ${n ?: "нет ответа"} из ${receipts.size}")
        if (a.code !in 200..299 || n != receipts.size) throw ServerException("код ${a.code}, принято $n из ${receipts.size}", denied = a.code == 403)
    }

    companion object { const val BATCH = 50 }
}
