package com.xgeorge.cheki

import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDate
import kotlin.concurrent.thread

/**
 * Поддельный сайт ФНС внутри эмулятора: страница входа кладёт ключи в localStorage, как настоящая,
 * ключ доступа сразу просрочен, ключ продления меняется при каждом продлении.
 */
class FakeSite {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val base = "http://127.0.0.1:${socket.localPort}"
    private class Account(var access: String, var refresh: String, val receipts: Int)
    private val accounts = mutableListOf<Account>()
    @Volatile var dirtyLogins = 0
    @Volatile var delayMs = 0L
    /** Вместо ответа API — страница-заглушка защиты. */
    @Volatile var broken = false
    val badRequests = mutableListOf<String>()
    /** Свой сервер: сначала его нет. Всё принятое записывается, «~» — чек без товаров. */
    @Volatile var serverOn = false
    val accepted = mutableListOf<String>()
    /** Что приложение сообщило о каждом аккаунте: чем кончилась проверка и имя. */
    val told = mutableMapOf<Int, String>()
    /** Ещё один чек «пробили сегодня» в первом аккаунте. */
    @Volatile var extra = 0
    private fun date(n: Int, i: Int) = LocalDate.now().minusDays(if (n == 0 && i >= 12) 0 else i * (25L + n * 15))
    /** Первый чек виден в обоих аккаунтах. */
    private fun fd(n: Int, i: Int) = if (i == 0) 1000 else n * 100 + i

    init { thread(isDaemon = true) { while (!socket.isClosed) runCatching { socket.accept() }.onSuccess { s -> thread { runCatching { s.use(::serve) } } } } }

    fun stop() = socket.close()
    /** ФНС погасила вход аккаунта. */
    fun kill(n: Int) = synchronized(this) { accounts[n].access = "dead"; accounts[n].refresh = "dead" }

    private fun serve(s: Socket) {
        val input = s.getInputStream().buffered()
        fun line(): String? {
            val o = java.io.ByteArrayOutputStream()
            while (true) { val c = input.read(); if (c < 0) return null; if (c == 10) return o.toString("UTF-8").trimEnd('\r'); o.write(c) }
        }
        val (method, path) = (line() ?: return).split(" ")
        val h = generateSequence { line()?.ifEmpty { null } }.associate { it.substringBefore(":").lowercase() to it.substringAfter(": ") }
        // Длина приходит в байтах, а не в буквах.
        val body = input.readNBytes(h["content-length"]?.toInt() ?: 0).decodeToString()
        val (code, type, out) = synchronized(this) { answer(method, path, h, body) }
        val bytes = out.toByteArray()
        s.getOutputStream().apply {
            write("HTTP/1.1 $code X\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes); flush()
        }
    }

    private fun answer(method: String, path: String, h: Map<String, String>, body: String): Triple<Int, String, String> {
        fun json(code: Int, s: String) = Triple(code, "application/json", s)
        if (method == "GET") {
            if (path == "/dirty") { dirtyLogins++; return json(200, "{}") }
            if (path != "/") return json(404, "{}")
            return Triple(200, "text/html", PAGE)
        }
        if (path == "/login") {
            val n = accounts.size
            accounts += Account("fresh-$n", "refresh-$n-0", if (n == 0) 12 else 3)
            return json(200, """{"token":"expired-$n","refreshToken":"refresh-$n-0"}""")
        }
        if (path == "/server" || path == "/have") {
            if (!serverOn) return json(404, "404 page not found")
            if (h["x-cheki-key"] != SERVER_KEY) return json(403, "{}")
            if (path == "/have") {
                val u = JSONObject(body).getJSONArray("uids").let { a -> (0 until a.length()).map(a::getString) }
                return json(200, JSONObject().put("checked", u.size).put("missing", JSONArray(u.filter { it !in accepted })).put("names", JSONObject().put("7700000001", "Лавка у дома")).toString())
            }
            JSONObject(body).let { o -> if (!o.isNull("state") || !o.isNull("name")) told[o.getInt("account")] = "${o.opt("state")} ${o.opt("name")}" }
            val r = JSONObject(body).getJSONArray("receipts")
            for (i in 0 until r.length()) r.getJSONObject(i).let { accepted += it.getString("uid") + if (it.isNull("fiscal")) "~" else "" }
            return json(200, """{"accepted":${r.length()}}""")
        }
        if (delayMs > 0) Thread.sleep(delayMs)
        if (broken) return Triple(403, "text/html", "<html>Forbidden</html>")
        val b = JSONObject(body)
        if (path == "/api/v1/auth/token") {
            val a = accounts.firstOrNull { it.refresh == b.getString("refreshToken") && it.refresh != "dead" }
            if (a == null || b.getJSONObject("deviceInfo").optString("sourceDeviceId").isEmpty()) return json(422, """{"code":"authentication.failed.refresh"}""")
            a.refresh += "+"; a.access += "+"
            return json(200, """{"token":"${a.access}","refreshToken":"${a.refresh}"}""")
        }
        val n = accounts.indexOfFirst { "Bearer ${it.access}" == h["authorization"] && it.access != "dead" }
        if (n < 0) return json(422, """{"code":"authentication.failed.expired.token"}""")
        if (path == "/api/v1/receipt") {
            val from = b.getInt("offset")
            val fit = (0 until accounts[n].receipts + if (n == 0) extra else 0).filter { date(n, it).toString() in b.getString("dateFrom")..b.getString("dateTo") }
            val size = fit.size
            val list = JSONArray()
            for (i in fit.drop(from).take(10)) list.put(JSONObject().put("key", "$n-$i").put("kktOwner", SHOPS[(i + n) % 3]).put("kktOwnerInn", "770000000${(i + n) % 3}").put("totalSum", "1840.50").put("fiscalDriveNumber", "ФН").put("fiscalDocumentNumber", fd(n, i)).put("createdDate", "${date(n, i)}T1${i % 10}:05:00"))
            return json(200, JSONObject().put("receipts", list).put("hasMore", from + 10 < size).toString())
        }
        if (path == "/api/v1/receipt/fiscal_data") {
            val i = b.getString("key").substringAfter("-").toInt()
            if (n == 1 && i == 1) return json(422, """{"code":"receipt.fiscaldata.failed"}""")
            return json(200, """{"dateTime":"${date(n, i)}T1${i % 10}:05:00","fiscalDriveNumber":"ФН","fiscalDocumentNumber":${fd(n, i)},"totalSum":1840.5,"operationType":1,"prepaidSum":${if (i % 4 == 1) 1840.5 else 0.0},"items":[
              {"name":"4607001771562 Молоко 3,2% пастеризованное, 1 л","quantity":2,"sum":198},{"name":"Яблоки сезонные","quantity":1.245,"sum":242.5},{"name":"Доставка","quantity":1,"sum":1400}]}""")
        }
        badRequests += path
        return json(404, "{}")
    }

    val serverCode = "$base/server#$SERVER_KEY"

    private companion object {
        const val SERVER_KEY = "probnyi-klyuch-0123456789"
        val SHOPS = listOf("Пробный магазин", "ООО \"ПРОБНЫЕ РЕШЕНИЯ\"", "ООО «Пробная доставка продуктов на дом»")
        val PAGE = """<!doctype html><meta name=viewport content="width=device-width"><body style="font:20px sans-serif;padding:24px">
          <h2>Пробная страница входа</h2><button id=go onclick="go()" style="font-size:20px;padding:16px">Войти</button><script>
          if(localStorage.getItem('refresh.token'))fetch('/dirty');
          localStorage.setItem('app',JSON.stringify({x:{sourceDeviceId:'dev-'+Math.random(),sourceType:'WEB',appVersion:'1.0.0',metaDetails:{userAgent:navigator.userAgent}}}));
          function go(){fetch('/login',{method:'POST',body:'{}'}).then(r=>r.json()).then(j=>{localStorage.setItem('auth.token',JSON.stringify(j.token));localStorage.setItem('refresh.token',j.refreshToken)})}
          </script>"""
    }
}
