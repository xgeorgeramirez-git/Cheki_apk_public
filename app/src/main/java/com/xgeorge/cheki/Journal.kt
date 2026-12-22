package com.xgeorge.cheki

import com.xgeorge.cheki.core.Secrets
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Что происходило: шаги и коды ответов. Ключей входа, телефонов и содержимого чеков здесь нет. */
object Journal {
    private const val KEEP = 300
    private val stamp = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")
    private var file: File? = null

    @Synchronized
    fun open(f: File) { file = f }

    @Synchronized
    fun add(line: String) {
        val f = file ?: return
        val old = if (f.exists()) f.readLines() else emptyList()
        f.writeText((old + "${LocalDateTime.now().format(stamp)} ${Secrets.hide(line)}").takeLast(KEEP).joinToString("\n"))
    }

    @Synchronized
    fun text(): String = file?.takeIf { it.exists() }?.readText().orEmpty()
}
