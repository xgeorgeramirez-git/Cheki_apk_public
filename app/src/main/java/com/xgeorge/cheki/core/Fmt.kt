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

    /** Дата из чека: «2026-12-20T18:05:00», с часовым поясом или без. */
    fun receiptDate(s: String, today: LocalDate): String {
        val t = runCatching { LocalDateTime.parse(s) }
            .recoverCatching { OffsetDateTime.parse(s).toLocalDateTime() }
            .getOrNull() ?: return s
        return moment(t, today)
    }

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
