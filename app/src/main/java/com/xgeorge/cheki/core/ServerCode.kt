package com.xgeorge.cheki.core

/**
 * Куда и с каким ключом отправлять чеки: «https://адрес/путь#ключ». Код открытый, поэтому
 * ни адреса, ни ключа в нём нет: владелец один раз вставляет их в приложение.
 */
class ServerCode private constructor(val url: String, val key: String) {
    val raw get() = "$url#$key"
    override fun toString() = "код сервера"

    companion object {
        // Без шифрования — только сам телефон: там живёт поддельный сервер проверок.
        private val SHAPE = Regex("""((?:https://[A-Za-z0-9.-]+(?::\d+)?|http://127\.0\.0\.1:\d+)/[^#@]+)#([A-Za-z0-9_-]{16,})""")

        /** При копировании в код попадают пробелы и переносы строк. */
        fun parse(text: String?): ServerCode? = SHAPE.matchEntire(text.orEmpty().filterNot(Char::isWhitespace))
            ?.destructured?.let { (url, key) -> ServerCode(url, key) }
    }
}
