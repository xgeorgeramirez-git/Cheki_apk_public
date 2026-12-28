package com.xgeorge.cheki.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

object Fmt {
    private val MONTHS = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря",
    )

    fun moment(t: LocalDateTime, today: LocalDate): String {
        val time = "%02d:%02d".format(t.hour, t.minute)
        return when (ChronoUnit.DAYS.between(t.toLocalDate(), today)) {
            0L -> "сегодня, $time"
            1L -> "вчера, $time"
            else -> {
                val year = if (t.year == today.year) "" else " ${t.year}"
                "${t.dayOfMonth} ${MONTHS[t.monthValue - 1]}$year, $time"
            }
        }
    }

    /** То же внутри фразы: «сегодня в 13:32». */
    fun at(t: LocalDateTime, today: LocalDate) = moment(t, today).replace(", ", " в ")

    fun time(t: LocalDateTime) = "%02d:%02d".format(t.hour, t.minute)

    /** Когда будет следующая проверка: «завтра около 13:30». */
    fun next(t: LocalDateTime, today: LocalDate) = when (ChronoUnit.DAYS.between(today, t.toLocalDate())) {
        0L -> "сегодня"
        1L -> "завтра"
        else -> "${t.dayOfMonth} ${MONTHS[t.monthValue - 1]}"
    } + " около " + time(t)

    /** Заголовок дня в списке. */
    fun day(d: LocalDate, today: LocalDate) = when (ChronoUnit.DAYS.between(d, today)) {
        0L -> "Сегодня"
        1L -> "Вчера"
        else -> "${d.dayOfMonth} ${MONTHS[d.monthValue - 1]}" + if (d.year == today.year) "" else " ${d.year}"
    }

    /** Дата из чека: «2026-12-20T18:05:00», с часовым поясом или без. */
    fun parse(s: String): LocalDateTime? = runCatching { LocalDateTime.parse(s) }
        .recoverCatching { OffsetDateTime.parse(s).toLocalDateTime() }.getOrNull()

    fun receiptDate(s: String, today: LocalDate): String = parse(s)?.let { moment(it, today) } ?: s

    /** «Пришёл 21 новый чек», «Пришло 3 новых чека». */
    fun arrived(n: Int) = (if (n % 10 == 1 && n % 100 != 11) "Пришёл " else "Пришло ") + count(n, "новый чек", "новых чека", "новых чеков")

    fun money(v: Double): String {
        val k = (abs(v) * 100).roundToLong()
        val rub = (k / 100).toString().reversed().chunked(3).joinToString("\u00A0").reversed()
        val sign = if (v < 0 && k > 0) "−" else ""
        return if (k % 100 == 0L) "$sign$rub\u00A0₽" else "$sign$rub,%02d\u00A0₽".format(k % 100)
    }

    fun quantity(q: Double): String =
        if (q == q.toLong().toDouble()) q.toLong().toString()
        else "%.3f".format(java.util.Locale.ROOT, q).trimEnd('0').replace('.', ',')

    fun count(n: Int): String = n.toString().reversed().chunked(3).joinToString("\u00A0").reversed()

    fun count(n: Int, one: String, few: String, many: String): String {
        val w = when {
            n % 100 in 11..14 -> many
            n % 10 == 1 -> one
            n % 10 in 2..4 -> few
            else -> many
        }
        return "${count(n)} $w"
    }
}

object Secrets {
    /** Из журнала убираются длинные ключи и номера телефонов. Коды ошибок (строчные слова с точками) остаются. */
    fun hide(s: String): String = s
        .replace(Regex("[A-Za-z0-9_\\-.+/=]{25,}")) { m -> if (m.value.any { it.isDigit() || it.isUpperCase() }) "•••" else m.value }
        .replace(Regex("\\+?\\d[\\d\\s()\\-]{8,}\\d"), "•••")
}
