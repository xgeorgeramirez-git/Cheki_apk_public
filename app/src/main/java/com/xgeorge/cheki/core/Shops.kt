package com.xgeorge.cheki.core

import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Как называть магазин. Имена приходят с сайта по ИНН продавца; нет имени — название из чека без «ООО» и кавычек. */
class Shops(private val file: File) {
    @Volatile private var names: Map<String, String>? = null

    fun title(inn: String?, legal: String): String = inn?.let { load()[it] } ?: plain(legal)
    fun isEmpty() = load().isEmpty()

    /** Пустой или странный ответ прежних имён не стирает. */
    fun save(o: JSONObject?): Boolean {
        val m = o?.keys()?.asSequence()?.associateWith { o.optString(it).trim() }?.filterValues(String::isNotEmpty).orEmpty()
        if (m.isEmpty() || m == load()) return false
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject(m).toString())
        check(tmp.renameTo(file)) { "имена магазинов не записались" }
        names = m
        return true
    }

    private fun load() = names ?: runCatching { JSONObject(file.readText()).let { o -> o.keys().asSequence().associateWith(o::getString) } }.getOrDefault(emptyMap()).also { names = it }

    companion object {
        private const val EDGE = "(?<![\\p{L}\\d])"
        private val FORM = Regex(
            EDGE + "(?:ООО|ОАО|ЗАО|ПАО|НАО|АО|АНО|НКО|МКК|ГУП|МУП|ФГУП|ФГБУ|ФГАУ|ГБУЗ|ГБУ|ГАУ|МБУ|МАУ|ГКУ|общество с ограниченной ответственностью|" +
                "(?:публичное |непубличное |закрытое |открытое )?акционерное общество|группа компаний)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
        private val PERSON = Regex("^\\s*(?:ИП|индивидуальный предприниматель)\\s+([\\p{L}-]+)(?:\\s+[\\p{L}-]+){1,3}\\s*$", RegexOption.IGNORE_CASE)
        private val WORD = Regex("\\p{L}+")
        private val MARK = Regex("^(?:\\[[MМ][+-]?]|[+*?#=-]{2,})\\s*")
        private val CODE = Regex("^(?:\\d{6,14}(?:\\s+-)?|\\d{5,}-\\d{4,}|\\d{3,14}\\s+-)\\s+(?=.*[A-Za-zА-Яа-яЁё])")

        /** «Огурцы,шт» — приписка кассы. «Банан, шт» — цена за штуку, её с килограммом не путать. */
        private val TAIL = Regex("(?<=\\S),(?:шт|кг)\\.?$")

        fun plain(legal: String): String {
            PERSON.find(legal)?.let { return "ИП " + it.groupValues[1].name() }
            val s = legal.replace(FORM, " ").replace(Regex("[«»\"“”']"), " ").replace(Regex("\\s+"), " ").trim(' ', ',', '.', '-')
            if (s.isEmpty()) return legal.trim()
            return if (s == s.uppercase(RU)) WORD.replace(s) { it.value.name() } else s
        }

        /** Касса ставит перед товаром штрихкод и свои отметки: на экране они не нужны. */
        fun goods(name: String): String = name.trim().replace(MARK, "").replace(CODE, "").replace(TAIL, "")

        private val RU = Locale("ru")
        private fun String.name() = lowercase(RU).replaceFirstChar { it.titlecase(RU) }
    }
}
