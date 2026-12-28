package com.xgeorge.cheki.core

import org.json.JSONObject
import java.io.IOException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.net.ssl.SSLPeerUnverifiedException

class Answer(val code: Int, val body: String)

fun interface Transport {
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String): Answer
}

sealed class FnsException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** ФНС не продлила вход: нужно войти заново. */
    class LoginLost(why: String) : FnsException(why)
    /** До сайта не достучаться: нет сети или мешает VPN. */
    class NoConnection(cause: IOException) : FnsException("${cause.javaClass.simpleName}: ${cause.message}", cause) {
        /** Сайт ответил, но телефон не верит его сертификату. Обрыв посреди рукопожатия сюда не относится. */
        val untrusted = cause is SSLPeerUnverifiedException || generateSequence<Throwable>(cause) { it.cause }.take(8).any { it is CertificateException || it is CertPathValidatorException }
    }
    /** Сайт ответил, но не тем, что нужно. Вход при этом цел. */
    class Refused(val code: Int, why: String) : FnsException(why)
}

/** Не чаще одного запроса в секунду на оба аккаунта сразу. */
class Pace(
    private val gapMs: Long = 1100,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private var last: Long? = null

    @Synchronized
    fun turn() {
        last?.let { val wait = it + gapMs - now(); if (wait > 0) sleep(wait) }
        last = now()
    }

    fun pause(ms: Long) = sleep(ms)
}

/** API «Мои чеки онлайн». Неофициальное: любой неожиданный ответ — [FnsException.Refused], а не «вход слетел». */
class FnsClient(
    private val base: String,
    private val http: Transport,
    private val pace: Pace,
    private var session: Session,
    /** Вызывается сразу после продления: новый ключ сохраняется раньше любого следующего запроса. */
    private val save: (Session) -> Unit,
    private val log: (String) -> Unit = {},
) {
    fun list(from: String, to: String): List<JSONObject> {
        val out = LinkedHashMap<String, JSONObject>()
        gather(from, to, out)
        return out.values.toList()
    }

    /**
     * ФНС расставляет чеки с одинаковым временем на каждой странице по-разному: на стыке страниц один чек приходит
     * дважды, а соседний не приходит вовсе. Строк в списке всегда верное число, поэтому повтор означает пропажу.
     * Тогда период делится пополам, пока чеки не поместятся на одну страницу или не найдутся все.
     */
    private fun gather(from: String, to: String, out: MutableMap<String, JSONObject>) {
        val seen = HashSet<String>()
        val rows = pages(from, to, 0, seen, out)
        if (seen.size >= rows) return
        val a = runCatching { LocalDate.parse(from) }.getOrNull()
        val b = runCatching { LocalDate.parse(to) }.getOrNull()
        val days = if (a != null && b != null) ChronoUnit.DAYS.between(a, b) else 0
        if (days > 1) {
            val mid = a!!.plusDays(days / 2).toString()
            gather(from, mid, out)
            gather(mid, to, out)
            return
        }
        // Меньше дня не поделить: сдвигаем границы страниц.
        for (shift in listOf(5, 3, 7, 1, 9, 2, 8, 4, 6)) {
            pages(from, to, shift, seen, out)
            if (seen.size >= rows) return
        }
        log("список $from: не хватает ${rows - seen.size}")
    }

    /** Проходит все страницы с [start] и возвращает число строк вместе с повторами. */
    private fun pages(from: String, to: String, start: Int, seen: MutableSet<String>, out: MutableMap<String, JSONObject>): Int {
        var offset = start
        for (page in 0 until MAX_PAGES) {
            val a = call(
                "receipt",
                JSONObject().put("limit", PAGE).put("offset", offset).put("dateFrom", from).put("dateTo", to)
                    .put("orderBy", "CREATED_DATE:DESC").put("inn", JSONObject.NULL).put("kktOwner", ""),
                tries = 4,
            )
            val r = a.optJSONArray("receipts") ?: throw FnsException.Refused(200, "в ответе нет списка чеков")
            for (i in 0 until r.length()) r.getJSONObject(i).let {
                seen += it.getString("key")
                out.putIfAbsent(it.getString("key"), it)
            }
            offset += r.length()
            if (r.length() < PAGE || !a.optBoolean("hasMore", true)) return offset - start
        }
        throw FnsException.Refused(200, "список чеков не кончается")
    }

    fun fiscal(key: String): JSONObject = call("receipt/fiscal_data", JSONObject().put("key", key), tries = 2)

    private fun call(path: String, body: JSONObject, tries: Int): JSONObject {
        var renewed = false
        var failed = 0
        while (true) {
            val a = send(path, body, session.access)
            if (a.code in 200..299) return json(a) ?: throw FnsException.Refused(a.code, "$path: ответ не JSON")
            if (a.code == 401 || needsRenewal(a)) {
                if (renewed) throw FnsException.Refused(a.code, "$path: ФНС не приняла свежий ключ")
                renew()
                renewed = true
                continue
            }
            if (a.code == 429 || a.code >= 500) {
                if (++failed < tries) { pace.pause(5000L * failed); continue }
            }
            throw FnsException.Refused(a.code, "$path: ${reason(a)}")
        }
    }

    private fun renew() {
        val a = send(
            "auth/token",
            JSONObject().put("refreshToken", session.refresh).put("deviceInfo", JSONObject(session.device)),
            access = null,
        )
        val j = json(a)
        if (a.code in 200..299) {
            val access = j?.optString("token").orEmpty()
            if (access.isEmpty()) throw FnsException.Refused(a.code, "auth/token: в ответе нет ключа")
            session = session.copy(access = access, refresh = j!!.optString("refreshToken").ifEmpty { session.refresh })
            save(session)
            return
        }
        // Страница-заглушка вместо JSON — это защита сайта или VPN, а не отказ во входе.
        if (j != null && a.code in setOf(400, 401, 403, 404, 422) && "captcha" !in a.body)
            throw FnsException.LoginLost("auth/token: код ${a.code}, ${reason(a)}")
        throw FnsException.Refused(a.code, "auth/token: ${reason(a)}")
    }

    private fun send(path: String, body: JSONObject, access: String?): Answer {
        pace.turn()
        val headers = buildMap {
            put("Content-Type", "application/json;charset=UTF-8")
            put("Accept", "application/json")
            put("User-Agent", session.userAgent)
            put("Origin", base)
            put("Referer", "$base/")
            if (access != null) put("Authorization", "Bearer $access")
        }
        val a = try {
            http.post("$base/api/v1/$path", headers, body.toString())
        } catch (e: IOException) {
            log("$path: ${e.javaClass.simpleName} ${e.message}")
            throw FnsException.NoConnection(e)
        }
        log(if (a.code in 200..299) "$path: ${a.code}" else "$path: ${a.code} ${reason(a)}")
        return a
    }

    private fun needsRenewal(a: Answer): Boolean {
        if (a.code !in 400..499) return false
        val code = json(a)?.optString("code").orEmpty()
        return code.startsWith("authentication") || "expired" in code
    }

    private fun json(a: Answer): JSONObject? = try { JSONObject(a.body) } catch (e: Exception) { null }

    private fun reason(a: Answer): String =
        json(a)?.let { listOf(it.optString("code"), it.optString("message")).filter(String::isNotEmpty).joinToString(" ") }
            ?.ifEmpty { null } ?: a.body.replace(Regex("\\s+"), " ").take(120)

    companion object {
        const val PAGE = 10
        const val MAX_PAGES = 200
    }
}
