package com.xgeorge.cheki.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Раз в сутки: пора ли проверять и когда разбудить телефон в следующий раз. Время — в миллисекундах. */
object Daily {
    const val HOUR = 3_600_000L
    /** Чуть меньше суток, чтобы время проверки не уползало на следующий день. */
    private const val ENOUGH = 20 * HOUR

    /** [last] — последние удачные проверки аккаунтов, в которые выполнен вход; null — ещё не было ни одной. */
    fun due(now: Long, last: List<Long?>) = last.any { it == null || it > now || now - it >= ENOUGH }

    /** Сутки после самой давней проверки. Срок уже прошёл, а проверка не удалась — ещё раз через три часа. */
    fun next(now: Long, last: List<Long?>): Long? = when {
        last.isEmpty() -> null
        due(now, last) -> now + 3 * HOUR
        else -> last.minOf { it!! } + 24 * HOUR
    }

    /** Проверка должна была пройти сама ещё шесть часов назад, но её не было: телефон не дал. */
    fun missed(now: Long, last: List<Long?>) = last.any { it != null && now - it >= 30 * HOUR }

    /**
     * Можно ли надеяться на работу в фоне. Прошивки прячут свои переключатели от приложений, поэтому
     * главное — дело: сработало само и с тех пор не пропускало — значит, всё включено.
     * Владелец сказал «уже включено» — верим, пока проверка не пропадёт.
     */
    fun trusted(limited: Boolean, allowed: Boolean, worked: Boolean, missed: Boolean, confirmed: Boolean = false) =
        !missed && (confirmed || !limited && (allowed || worked))
}

data class NewReceipt(val key: String, val shop: String, val sum: Double, val inn: String? = null)

/** Чеки с меткой «Новый». Живут, пока не придут следующие: просмотр списка их не стирает. */
class NewList(private val file: File) {
    fun all(): List<NewReceipt> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map { NewReceipt(it.getString("k"), it.getString("n"), it.getDouble("s"), it.optString("i").ifEmpty { null }) }
    }.getOrDefault(emptyList())

    fun add(r: ReceiptView) = write(all().filter { it.key != r.key } + NewReceipt(r.key, r.shop, if (r.isRefund) -r.total else r.total, r.inn))
    fun clear() { file.delete() }

    private fun write(l: List<NewReceipt>) {
        val tmp = File(file.path + ".tmp")
        tmp.parentFile?.mkdirs()
        tmp.writeText(JSONArray(l.takeLast(KEEP).map { JSONObject().put("k", it.key).put("n", it.shop).put("s", it.sum).put("i", it.inn) }).toString())
        tmp.renameTo(file)
    }

    private companion object { const val KEEP = 200 }
}

/** Одна проверка: когда закончилась, сколько пришло и чем кончилась. */
data class Check(val at: Long, val found: Int, val end: String)

/** Журнал проверок, новые сверху. Результат последней виден на экране и после перезапуска. */
class CheckLog(private val file: File) {
    fun all(): List<Check> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map { Check(it.getLong("t"), it.getInt("n"), it.getString("e")) }
    }.getOrDefault(emptyList())

    fun add(c: Check) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONArray((listOf(c) + all()).take(KEEP).map { JSONObject().put("t", it.at).put("n", it.found).put("e", it.end) }).toString())
        tmp.renameTo(file)
    }

    private companion object { const val KEEP = 30 }
}
