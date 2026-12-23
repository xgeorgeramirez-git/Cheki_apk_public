package com.xgeorge.cheki.core

import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth

data class Collected(val added: Int, val withoutItems: Int)

/** Сбор остановила система: не ошибка, продолжим позже с того же места. */
class Stopped : Exception("остановлено")

object Months {
    /** 2026 — первый год учёта. */
    val FIRST: YearMonth = YearMonth.of(2026, 1)
    /** Чеки доходят до ФНС с опозданием, поэтому последние недели проверяются каждый раз. */
    private const val RECHECK_DAYS = 35L

    /**
     * Что проверить сейчас: от нового месяца к старому. Старые, уже собранные целиком, пропускаются.
     * Окно считается от последней удачной проверки [last]: приложение могло молчать дольше месяца.
     */
    fun todo(today: LocalDate, done: Set<String>, last: LocalDate? = null): List<YearMonth> {
        val fresh = minOf(today, last ?: today).minusDays(RECHECK_DAYS)
        return generateSequence(YearMonth.from(today)) { it.minusMonths(1) }.takeWhile { it >= FIRST }
            .filter { it.toString() !in done || it.atEndOfMonth() >= fresh }.toList()
    }

    /** «По» — первое число следующего месяца: последний день не выпадет, а повторы отсеются по ключу чека. */
    fun range(m: YearMonth): Pair<String, String> = m.atDay(1).toString() to m.plusMonths(1).atDay(1).toString()

    private val AT = listOf("январь", "февраль", "март", "апрель", "май", "июнь", "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь")
    fun name(m: YearMonth, today: LocalDate) = AT[m.monthValue - 1] + if (m.year == today.year) "" else " ${m.year}"
}

/**
 * Забирает чеки за период. Каждый чек сохраняется сразу, поэтому обрыв посередине ничего не теряет:
 * следующий запуск продолжит с того же места.
 */
fun collect(
    client: FnsClient,
    book: ReceiptBook,
    from: String,
    to: String,
    stop: () -> Boolean = { false },
    found: (ReceiptView) -> Unit = {},
    progress: (done: Int, total: Int) -> Unit = { _, _ -> },
): Collected {
    fun check() { if (stop()) throw Stopped() }
    check()
    val todo = client.list(from, to).filter { !book.isComplete(it.getString("key")) }
    var added = 0
    var empty = 0
    var inRow = 0
    progress(0, todo.size)
    todo.forEachIndexed { i, r ->
        check()
        val key = r.getString("key")
        val fiscal = try {
            client.fiscal(key).also { inRow = 0 }
        } catch (e: FnsException.Refused) {
            if (e.code == 429) throw e
            // Один чек ФНС может не отдать. Если несколько подряд — проверяем, жив ли сам сайт:
            // список либо ответит, и дело в самих чеках, либо упадёт, и сбор остановится.
            if (++inRow % 3 == 0) client.list(from, to)
            null
        }
        val new = !book.has(key)
        book.put(r, fiscal)
        if (new) { added++; found(ReceiptView.of(JSONObject().put("receipt", r).put("fiscal", fiscal ?: JSONObject.NULL))) }
        if (fiscal == null) empty++
        progress(i + 1, todo.size)
    }
    // Чеки сохранены, но без товаров почти все: это сбой ФНС, а не сами чеки. Месяц не считается собранным.
    if (empty > 3 && empty * 2 > todo.size) throw FnsException.Refused(0, "$empty из ${todo.size} чеков без товаров")
    return Collected(added, empty)
}
