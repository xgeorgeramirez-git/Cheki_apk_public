package com.xgeorge.cheki.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.LocalDate
import java.time.LocalDateTime
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.xml.parsers.DocumentBuilderFactory

/** Поддельная ФНС: ключ доступа истекает, ключ продления меняется при каждом продлении. */
class FakeFns(val receipts: Int = 23) : Transport {
    var access = "a1"
    var refresh = "r1"
    var renewals = 0
    val calls = mutableListOf<String>()
    var before: (String) -> Answer? = { null }

    override fun post(url: String, headers: Map<String, String>, body: String): Answer {
        val path = url.substringAfter("/api/v1/")
        calls += path
        before(path)?.let { return it }
        val b = JSONObject(body)
        if (path == "auth/token") {
            if ("Authorization" in headers) return Answer(400, "{}")
            if (b.getString("refreshToken") != refresh || b.getJSONObject("deviceInfo").getString("sourceDeviceId") != "dev")
                return Answer(422, """{"code":"authentication.failed.invalid.refresh.token"}""")
            renewals++
            access = "a${renewals + 1}"; refresh = "r${renewals + 1}"
            return Answer(200, """{"token":"$access","refreshToken":"$refresh"}""")
        }
        if (headers["Authorization"] != "Bearer $access")
            return Answer(422, """{"code":"authentication.failed.expired.token"}""")
        if (path == "receipt") {
            val from = b.getInt("offset")
            val a = JSONArray()
            for (i in from until minOf(from + 10, receipts)) a.put(JSONObject().put("key", "k$i").put("fiscalDriveNumber", "ФН").put("fiscalDocumentNumber", i).put("kktOwner", "Лавка").put("totalSum", "10.50").put("createdDate", "2026-12-20T10:00:00"))
            return Answer(200, JSONObject().put("receipts", a).put("hasMore", from + 10 < receipts).toString())
        }
        return Answer(200, """{"dateTime":"2026-12-20T10:00:00","totalSum":10.5,"operationType":1,"items":[{"name":"Хлеб","quantity":2,"sum":10.5}]}""")
    }
}

class CoreTest {
    private val waits = mutableListOf<Long>()
    private var clock = 0L
    private fun pace() = Pace(1000, { clock }, { waits += it; clock += it })
    private val saved = mutableListOf<Session>()
    private fun client(f: Transport, access: String = "a1") =
        FnsClient("https://fns", f, pace(), Session(access, "r1", """{"sourceDeviceId":"dev"}""", "UA"), { saved += it })

    private fun dir() = File.createTempFile("book", "").let { it.delete(); it.mkdirs(); it }

    @Test fun `забирает все страницы и товары`() {
        val book = ReceiptBook(dir())
        val steps = mutableListOf<String>()
        val r = collect(client(FakeFns()), book, "2026-12-15", "2026-12-23") { d, t -> steps += "$d/$t" }
        assertEquals(Collected(23, 0), r)
        assertEquals("0/23", steps.first())
        assertEquals("23/23", steps.last())
        val v = book.all().first()
        assertEquals("Лавка", v.shop)
        assertEquals(10.5, v.total, 0.0)
        assertEquals(listOf(Item("Хлеб", 2.0, 10.5)), v.items)
    }

    @Test fun `недописанный файл не останавливает сбор, чек приходит заново`() {
        val d = dir(); val book = ReceiptBook(d)
        fun r(k: String) = JSONObject().put("key", k)
        listOf("a", "b", "c").forEach { book.put(r(it), JSONObject().put("totalSum", 1)); }
        book.unsent().forEach(book::markSent)
        val (one, two) = d.listFiles { _, n -> n.endsWith(".json") }!!.sorted()
        one.writeText(""); two.writeBytes(ByteArray(40))
        assertEquals(2, book.heal())
        assertEquals(1, book.count()); assertEquals(1, book.all().size); assertEquals(0, book.heal())
        assertEquals("не удалены, а отложены", 2, d.list()!!.count { it.endsWith(".broken") })
        val lost = listOf("a", "b", "c").filter { !book.isComplete(it) }
        assertEquals(2, lost.size)
        lost.forEach { book.put(r(it), JSONObject().put("totalSum", 1)) }
        assertEquals("заново пришедшие проверятся перед отправкой", 2, book.unsent().size)
    }

    @Test fun `обычная проверка — текущий и прошлый месяц, в любой день года`() {
        val all = Months.todo(LocalDate.of(2027, 12, 31), emptySet()).toSet()
        var d = LocalDate.of(2026, 3, 8)
        while (d.year < 2028) {
            val now = java.time.YearMonth.from(d)
            val got = Months.todo(d, all.filter { it < now }.map { it.toString() }.toSet(), d.minusDays(1))
            assertEquals("$d", listOf(now, now.minusMonths(1)), got)
            d = d.plusDays(1)
        }
    }

    @Test fun `повтор ничего не добавляет и не качает товары заново`() {
        val f = FakeFns(3)
        val book = ReceiptBook(dir())
        collect(client(f), book, "a", "b")
        f.calls.clear()
        assertEquals(Collected(0, 0), collect(client(f), book, "a", "b"))
        assertEquals(listOf("receipt"), f.calls)
    }

    @Test fun `обрыв посередине — сохранённое остаётся, потом докачивает остальное`() {
        val f = FakeFns(5)
        val book = ReceiptBook(dir())
        var n = 0
        f.before = { if (it == "receipt/fiscal_data" && ++n == 3) throw IOException("нет сети") else null }
        try { collect(client(f), book, "a", "b"); fail() } catch (e: FnsException.NoConnection) { }
        assertEquals(2, book.all().size)
        f.before = { null }
        assertEquals(Collected(3, 0), collect(client(f), book, "a", "b"))
    }

    /** Телефон не узнал сертификат сайта: интернет есть, и «нет связи» было бы неправдой. */
    @Test fun `недоверие к сертификату отличается от отсутствия связи`() {
        fun untrusted(e: IOException): Boolean {
            val f = FakeFns(1)
            f.before = { throw e }
            try { client(f).list("a", "b") } catch (x: FnsException.NoConnection) { return x.untrusted }
            throw AssertionError("ошибка потерялась")
        }
        val chain = CertificateException("java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.")
        assertTrue(untrusted(SSLHandshakeException("Trust anchor for certification path not found.").apply { initCause(chain) }))
        assertTrue("чужое имя в сертификате", untrusted(SSLPeerUnverifiedException("Hostname mco.nalog.ru not verified")))
        assertFalse("обрыв посреди рукопожатия", untrusted(SSLHandshakeException("Connection closed by peer")))
        assertFalse("сеть пропала", untrusted(SSLException("Read error: Connection reset by peer")))
        assertFalse(untrusted(IOException("нет сети")))
    }

    /** Дополнительные сертификаты действуют только для nalog.ru, каждый сверен с отпечатком издателя. */
    @Test fun `доверие расширено только для сайта ФНС и только известным сертификатам`() {
        val known = mapOf(
            "globalsign_root_r46" to "4fa3126d8d3a11d1c4855a4f807cbad6cf919d3a5a88b03bea2c6372d93c40c9",
            "globalsign_dv_2025" to "b59410f367b986e98e53a9789a6580553a74be515211d9f6ecb6e8a11e83aeaa",
            "globalsign_dv_e46_2025" to "216d556d2f305606357a52f311cb825abbb7227571b3522df0f823600007d2ed",
            "globalsign_dv_2020" to "762538439509c411c437d3c567563e1378671281fc4a1464add031870843676e",
            "globalsign_dv_2018" to "9e898ed03fa46969690dad73c7296675045ff9b5a0100a399beb8435a98f5185",
            "mincifry_root" to "d26d2d0231b7c39f92cc738512ba54103519e4405d68b5bd703e9788ca8ecf31",
        )
        fun xml(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).documentElement
        fun org.w3c.dom.Element.all(tag: String) = getElementsByTagName(tag).let { l -> (0 until l.length).map { l.item(it) as org.w3c.dom.Element } }
        val x = xml("src/main/res/xml/network_security.xml")
        assertEquals("общих послаблений нет", 0, x.all("base-config").size + x.all("debug-overrides").size)
        val zone = x.all("domain-config").single()
        assertEquals(listOf("nalog.ru"), zone.all("domain").map { it.textContent.trim() })
        assertEquals("false", zone.getAttribute("cleartextTrafficPermitted"))
        val from = zone.all("certificates").map { it.getAttribute("src") }
        assertEquals(listOf("system") + known.keys.map { "@raw/$it" }, from)
        assertTrue("обход закрепления не нужен", zone.all("certificates").none { it.hasAttribute("overridePins") })
        known.forEach { (name, sha) ->
            val c = CertificateFactory.getInstance("X.509").generateCertificates(File("src/main/res/raw/$name.pem").inputStream()).single() as X509Certificate
            assertEquals(name, sha, MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString("") { "%02x".format(it) })
        }
        assertTrue("@xml/network_security" in File("src/main/AndroidManifest.xml").readText())
        // Пробная сборка доверяет тем же сертификатам, иначе проверки на эмуляторе смотрят не на то.
        assertEquals(from, xml("src/debug/res/xml/local_http.xml").all("certificates").map { it.getAttribute("src") })
    }

    @Test fun `истёкший ключ продлевается один раз, новый ключ сразу сохраняется`() {
        val f = FakeFns(1)
        assertEquals(1, client(f, access = "старый").list("a", "b").size)
        assertEquals(listOf("receipt", "auth/token", "receipt"), f.calls)
        assertEquals("a2" to "r2", saved.single().let { it.access to it.refresh })
    }

    @Test fun `ФНС не продлила вход — вход слетел`() {
        val f = FakeFns(1).apply { refresh = "другой" }
        try { client(f, access = "старый").list("a", "b"); fail() } catch (e: FnsException.LoginLost) { }
        assertTrue(saved.isEmpty())
    }

    @Test fun `страница-заглушка, капча и ошибка сервера — это не слетевший вход`() {
        for (a in listOf(Answer(403, "<html>Forbidden</html>"), Answer(422, """{"code":"blocked.captcha"}"""), Answer(500, ""), Answer(200, "<html>"))) {
            val f = FakeFns(1).apply { before = { if (it == "auth/token") a else null } }
            try { client(f, access = "старый").list("a", "b"); fail() } catch (e: FnsException.Refused) { }
        }
    }

    @Test fun `свежий ключ не принят — не крутится по кругу`() {
        val f = FakeFns(1).apply { before = { if (it == "receipt") Answer(401, "{}") else null } }
        try { client(f).list("a", "b"); fail() } catch (e: FnsException.Refused) { }
        assertEquals(1, f.renewals)
    }

    @Test fun `чек без состава сохраняется и докачивается в следующий раз`() {
        val f = FakeFns(3)
        val book = ReceiptBook(dir())
        var n = 0
        f.before = { if (it == "receipt/fiscal_data" && ++n == 2) Answer(422, """{"code":"receipt.fiscaldata.failed"}""") else null }
        assertEquals(Collected(3, 1), collect(client(f), book, "a", "b"))
        assertEquals(1, book.all().count { it.items == null })
        f.before = { null }
        assertEquals(Collected(0, 0), collect(client(f), book, "a", "b"))
        assertEquals(0, book.all().count { it.items == null })
    }

    @Test fun `не чаще запроса в секунду, даже на два аккаунта`() {
        val p = pace()
        repeat(3) { p.turn() }
        clock += 400
        p.turn()
        assertEquals(listOf(1000L, 1000L, 600L), waits)
    }

    private fun page(o: String) = JSONObject.quote(o)

    @Test fun `узнаёт вход на странице`() {
        val dev = """{"sourceDeviceId":"x"}"""
        assertEquals(Probe.NotYet, Probe.parse("null", "UA"))
        assertEquals(Probe.NotYet, Probe.parse(page("""{"access":"","refresh":"","device":null,"names":[]}"""), "UA"))
        assertEquals(Probe.NotYet, Probe.parse(page("""{"access":"a","refresh":"","device":$dev,"names":[]}"""), "UA"))
        assertEquals(Probe.NoDevice(listOf("auth.token")), Probe.parse(page("""{"access":"a","refresh":"r","device":null,"names":["auth.token"]}"""), "UA"))
        val s = (Probe.parse(page("""{"access":"a","refresh":"r","device":$dev,"names":[]}"""), "UA") as Probe.Done).session
        assertEquals("r", s.refresh)
        assertEquals(s, Session.fromJson(s.toJson()))
        assertFalse(s.toString().contains("r1"))
    }

    @Test fun `даты, деньги, склонения`() {
        val d = LocalDate.of(2026, 12, 22)
        assertEquals("сегодня, 09:05", Fmt.moment(LocalDateTime.of(2026, 12, 22, 9, 5), d))
        assertEquals("вчера, 23:59", Fmt.moment(LocalDateTime.of(2026, 12, 21, 23, 59), d))
        assertEquals("2 января, 10:00", Fmt.moment(LocalDateTime.of(2026, 1, 2, 10, 0), d))
        assertEquals("31 декабря 2025, 10:00", Fmt.moment(LocalDateTime.of(2025, 12, 31, 10, 0), d))
        assertEquals("20 декабря, 18:05", Fmt.receiptDate("2026-12-20T18:05:00", d))
        assertEquals("20 декабря, 18:05", Fmt.receiptDate("2026-12-20T18:05:00+03:00", d))
        assertEquals("1\u00A0234\u00A0567,80\u00A0₽", Fmt.money(1234567.8))
        assertEquals("990\u00A0₽", Fmt.money(990.0))
        assertEquals("0,5" to "2", Fmt.quantity(0.5) to Fmt.quantity(2.0))
        assertEquals(listOf("1 чек", "2 чека", "5 чеков", "11 чеков", "21 чек"), listOf(1, 2, 5, 11, 21).map { Fmt.count(it, "чек", "чека", "чеков") })
    }

    @Test fun `в журнале нет ключей и телефонов, а коды ошибок видны`() {
        assertEquals("ключ ••• тел •••", Secrets.hide("ключ eyJhbGciOiJIUzI1NiJ9.abcdefghijk тел +7 (999) 123-45-67"))
        assertEquals("422 authentication.failed.expired.token", Secrets.hide("422 authentication.failed.expired.token"))
    }

    @Test fun `чек без магазина и без состава не ломает список`() {
        val v = ReceiptView.of(JSONObject("""{"receipt":{"key":"k","kktOwner":null,"totalSum":"5"},"fiscal":null}"""))
        assertEquals("Без названия", v.shop)
        assertEquals(5.0, v.total, 0.0)
        assertNull(v.items)
    }

    @Test fun `месяцы — от нового к старому, собранные старые пропускаются`() {
        val d = LocalDate.of(2026, 12, 22)
        val all = Months.todo(d, emptySet()).map { it.toString() }
        assertEquals(12, all.size)
        assertEquals("2026-12" to "2026-01", all.first() to all.last())
        assertEquals("недавние проверяются всегда", listOf("2026-12", "2026-11"), Months.todo(d, all.toSet()).map { it.toString() })
        assertEquals("2026-12-01" to "2027-01-01", Months.range(java.time.YearMonth.of(2026, 12)))
        assertEquals(listOf("2027-01", "2026-12"), Months.todo(LocalDate.of(2027, 1, 10), all.toSet()).map { it.toString() })
        assertEquals("молчало с 10 декабря до марта — декабрь дочитывается", listOf("2027-03", "2027-02", "2027-01", "2026-12"),
            Months.todo(LocalDate.of(2027, 3, 1), all.toSet(), LocalDate.of(2026, 12, 10)).map { it.toString() })
        assertEquals("часы телефона спешили", 2, Months.todo(d, all.toSet(), LocalDate.of(2030, 1, 1)).size)
        assertEquals("декабрь 2026", Months.name(java.time.YearMonth.of(2026, 12), LocalDate.of(2027, 1, 3)))
    }

    @Test fun `несколько плохих чеков подряд не останавливают сбор, пока сайт жив`() {
        val f = FakeFns(20)
        var n = 0
        f.before = { if (it == "receipt/fiscal_data" && ++n in 3..8) Answer(422, """{"code":"x"}""") else null }
        val book = ReceiptBook(dir())
        assertEquals(Collected(20, 6), collect(client(f), book, "a", "b"))
    }

    @Test fun `товары не отдаёт сама ФНС — месяц не считается собранным, чеки сохранены`() {
        val f = FakeFns(12).apply { before = { if (it == "receipt/fiscal_data") Answer(422, """{"code":"x"}""") else null } }
        val book = ReceiptBook(dir())
        try { collect(client(f), book, "a", "b"); fail() } catch (e: FnsException.Refused) { }
        assertEquals(12, book.count())
    }

    @Test fun `слишком часто — останавливаемся, а не пишем чеки без товаров`() {
        val f = FakeFns(5).apply { before = { if (it == "receipt/fiscal_data") Answer(429, "") else null } }
        val book = ReceiptBook(dir())
        try { collect(client(f), book, "a", "b"); fail() } catch (e: FnsException.Refused) { }
        assertEquals(0, book.count())
    }

    @Test fun `остановка системой сохраняет собранное`() {
        val book = ReceiptBook(dir())
        try { collect(client(FakeFns(9)), book, "a", "b", stop = { book.count() == 4 }); fail() } catch (e: Stopped) { }
        assertEquals(4, book.count())
    }

    /** Сервер: принимает пачки и помнит всё, что пришло. */
    private class FakeServer : Transport {
        val got = mutableListOf<String>()
        var answer: (Int) -> Answer = { Answer(200, """{"ok":true,"accepted":$it}""") }
        var have = true
        var told = ""
        var names: JSONObject? = null
        override fun post(url: String, headers: Map<String, String>, body: String): Answer {
            assertEquals("секрет", headers["X-Cheki-Key"])
            if (url.endsWith("/have")) {
                if (!have) return Answer(404, "404 page not found")
                val u = JSONObject(body).getJSONArray("uids").let { a -> (0 until a.length()).map(a::getString) }
                return Answer(200, JSONObject().put("checked", u.size).put("missing", JSONArray(u.filter { it !in got && it.removeSuffix("~") !in got })).put("names", names).toString())
            }
            JSONObject(body).let { told = "${it.opt("account")} ${it.opt("state")} ${it.opt("name")}" }
            val r = JSONObject(body).getJSONArray("receipts")
            val a = answer(r.length())
            if (a.code == 200) for (i in 0 until r.length()) r.getJSONObject(i).let { got += it.getString("uid") + if (it.isNull("fiscal")) "~" else "" }
            return a
        }
    }

    @Test fun `каждый чек уходит один раз, из двух аккаунтов — тоже`() {
        val s = FakeServer(); val file = File(dir(), "sent.txt")
        fun sender() = Sender("u", "секрет", s, SentList(file))
        val one = ReceiptBook(dir()); val two = ReceiptBook(dir())
        collect(client(FakeFns(60)), one, "a", "b")
        collect(client(FakeFns(63)), two, "a", "b")
        assertEquals(60, sender().send(1, one))
        assertEquals("общие 60 не повторяются", 3, sender().send(2, two))
        assertEquals("повторный запуск молчит", 0, sender().send(1, one) + sender().send(2, two))
        assertEquals(63, s.got.size)
        assertEquals(63, s.got.toSet().size)
        assertEquals(60 to 63, one.sentCount() to two.sentCount())
    }

    @Test fun `сервер не подтвердил — чеки ждут и уходят в следующий раз`() {
        val s = FakeServer(); val book = ReceiptBook(dir()); val file = File(dir(), "sent.txt")
        collect(client(FakeFns(4)), book, "a", "b")
        for (bad in listOf(Answer(200, "<html>"), Answer(200, """{"ok":true,"accepted":3}"""), Answer(500, ""), Answer(403, "{}"))) {
            s.answer = { bad }
            try { Sender("u", "секрет", s, SentList(file)).send(1, book); fail() } catch (e: ServerException) { }
            assertEquals(4 to 0, book.unsent().size to book.sentCount())
        }
        s.got.clear(); s.answer = { Answer(200, """{"accepted":$it}""") }
        assertEquals(4, Sender("u", "секрет", s, SentList(file)).send(1, book))
    }

    @Test fun `чек ушёл без товаров, товары дошли — уходит ещё раз, уже полный`() {
        val s = FakeServer(); val book = ReceiptBook(dir()); val file = File(dir(), "sent.txt")
        val f = FakeFns(2); var n = 0
        f.before = { if (it == "receipt/fiscal_data" && ++n == 1) Answer(422, """{"code":"x"}""") else null }
        collect(client(f), book, "a", "b")
        Sender("u", "секрет", s, SentList(file)).send(1, book)
        f.before = { null }
        collect(client(f), book, "a", "b")
        assertEquals(1, Sender("u", "секрет", s, SentList(file)).send(1, book))
        assertEquals(listOf("ФН:0", "ФН:0~", "ФН:1"), s.got.sorted())
        assertEquals(0, Sender("u", "секрет", s, SentList(file)).send(1, book))
    }

    @Test fun `сервер восстановили из копии — пропавшие чеки уходят снова, остальные нет`() {
        val s = FakeServer(); val book = ReceiptBook(dir()); val file = File(dir(), "sent.txt")
        fun sender() = Sender("https://x/api/receipts", "секрет", s, SentList(file))
        collect(client(FakeFns(9)), book, "a", "b")
        assertEquals(9, sender().send(1, book))
        assertEquals("всё на месте", 0, sender().reconcile(book))
        val lost = s.got.takeLast(3); s.got -= lost.toSet()
        s.have = false
        assertEquals("старый сервер не умеет сверяться", 0 to 9, sender().reconcile(book) to book.sentCount())
        s.have = true
        assertEquals(3 to 6, sender().reconcile(book) to book.sentCount())
        assertEquals("после перезапуска помнит", 3, sender().send(1, book))
        assertEquals(9 to 9, s.got.toSet().size to s.got.size)
        assertEquals(0 to 0, sender().reconcile(book) to sender().send(1, book))
    }

    @Test fun `имена магазинов приходят с сайта и переживают перезапуск и пустой ответ`() {
        val s = FakeServer(); val book = ReceiptBook(dir()); val file = File(dir(), "shops.json"); val list = SentList(File(dir(), "s"))
        val shops = Shops(file)
        fun sender() = Sender("https://x/api/receipts", "секрет", s, list, names = { shops.save(it) })
        collect(client(FakeFns(2)), book, "a", "b"); sender().send(1, book)
        assertEquals("Ромашка", shops.title("77", "ООО \"РОМАШКА\""))
        s.names = JSONObject("""{"77":"Цветы у дома"}"""); sender().reconcile(book)
        assertEquals("Цветы у дома", shops.title("77", "ООО \"РОМАШКА\""))
        s.names = JSONObject(); sender().reconcile(book)
        assertEquals("Цветы у дома", Shops(file).title("77", "ООО \"РОМАШКА\""))
        file.writeText("{оборвано"); assertEquals("Ромашка", Shops(file).title("77", "ООО \"РОМАШКА\""))
    }

    @Test fun `название магазина без ООО, кавычек и отчества`() {
        for ((from, to) in mapOf("ООО \"РОМАШКА\"" to "Ромашка", "АО «Группа компаний «Василёк»" to "Василёк", "ИП ИВАНОВА АННА ПЕТРОВНА" to "ИП Иванова",
            "Общество с ограниченной ответственностью \"Лютик\"" to "Лютик", "ПАО ВЕСНА" to "Весна", "МАОРИ" to "Маори", "ООО" to "ООО", "Пробный магазин" to "Пробный магазин"))
            assertEquals(from, to, Shops.plain(from))
    }

    @Test fun `коды перед товаром сняты, числа из названия остались`() {
        for ((from, to) in mapOf("4607001771562 Молоко" to "Молоко", "000123456 - Хлеб" to "Хлеб", "[M+] Вода" to "Вода", "+-?? Конфеты" to "Конфеты",
            "200 салфеток" to "200 салфеток", "3000 слов" to "3000 слов", "28SEEDS" to "28SEEDS", "4607001771562" to "4607001771562", "Огурцы гладкие,шт" to "Огурцы гладкие", "Банан, шт" to "Банан, шт"))
            assertEquals(from, to, Shops.goods(from))
    }

    @Test fun `вид чека — оплата, выдача, возврат`() {
        fun kind(op: Int, ways: List<Int>, pre: Double) = ReceiptView.of(JSONObject().put("receipt", JSONObject().put("key", "k").put("kktOwnerInn", "77 ")).put("fiscal",
            JSONObject().put("operationType", op).put("prepaidSum", pre).put("items", JSONArray(ways.map { JSONObject().put("name", "x").put("paymentType", it) })))).also { assertEquals("77", it.inn) }.kind
        assertEquals(listOf(Kind.PAID, Kind.GIVEN, Kind.USUAL, Kind.REFUND, Kind.USUAL, Kind.USUAL),
            listOf(kind(1, listOf(1, 1), 0.0), kind(1, listOf(4), 5.0), kind(1, listOf(4), 0.0), kind(2, listOf(1), 0.0), kind(1, listOf(1, 4), 0.0), kind(1, emptyList(), 0.0)))
    }

    @Test fun `сверка не верит странным ответам`() {
        val book = ReceiptBook(dir()); collect(client(FakeFns(2)), book, "a", "b")
        val list = SentList(File(dir(), "s")); Sender("u/r", "секрет", FakeServer(), list).send(1, book)
        for (a in listOf("<html>", """{"missing":["ФН:0"]}""", """{"checked":9,"missing":["ФН:0"]}""", """{"checked":2}""")) {
            val odd = object : Transport { override fun post(url: String, headers: Map<String, String>, body: String) = Answer(200, a) }
            assertEquals(a, 0 to 2, Sender("u/r", "секрет", odd, list).reconcile(book) to book.sentCount())
        }
    }

    @Test fun `сервер узнаёт, чем кончилась проверка и как зовут аккаунт`() {
        val s = FakeServer(); val list = SentList(File(dir(), "s"))
        Sender("u", "секрет", s, list).check(2, "lost", "Мамин"); assertEquals("2 lost Мамин", s.told)
        Sender("u", "секрет", s, list).check(1, null, " "); assertEquals("1 null null", s.told)
    }

    @Test fun `раз в сутки — пора, рано и когда разбудить`() {
        val h = Daily.HOUR; val now = 1_000 * h
        assertFalse("входа нет", Daily.due(now, emptyList())); assertNull(Daily.next(now, emptyList()))
        assertTrue("ни разу не проверялся", Daily.due(now, listOf(null)))
        assertFalse("проверяли 19 часов назад", Daily.due(now, listOf(now - 19 * h)))
        assertTrue("один свежий, другой старый", Daily.due(now, listOf(now - h, now - 21 * h)))
        assertTrue("время в будущем — часы переводили", Daily.due(now, listOf(now + h)))
        assertEquals("сутки после самой давней", now + 14 * h, Daily.next(now, listOf(now - 10 * h, now - h)))
        assertEquals("не удалось — через три часа", now + 3 * h, Daily.next(now, listOf(now - 40 * h)))
    }

    @Test fun `работе в фоне верим по делу, а не по переключателям`() {
        val h = Daily.HOUR; val now = 1_000 * h
        assertTrue("прошивка молчит, но сработало само", Daily.trusted(limited = false, allowed = false, worked = true, missed = false))
        assertTrue("разрешено, ещё не срабатывало", Daily.trusted(false, true, false, false))
        assertFalse("ни разрешения, ни дела", Daily.trusted(false, false, false, false))
        assertFalse("раньше работало, а вчера нет", Daily.trusted(false, true, true, true))
        assertFalse("телефон запретил фон", Daily.trusted(true, true, true, false))
        assertTrue("владелец подтвердил", Daily.trusted(true, false, false, false, confirmed = true))
        assertFalse("подтвердил, но проверка пропала", Daily.trusted(false, true, true, true, confirmed = true))
        assertFalse("сутки с хвостом — ещё не пропуск", Daily.missed(now, listOf(now - 29 * h, null)))
        assertTrue(Daily.missed(now, listOf(now - h, now - 30 * h)))
    }

    /** Итог проверки не пропадает с экрана, а журнал не растёт без конца. */
    @Test fun `проверки помнятся, новые сверху`() {
        val f = File(dir().apply { mkdirs() }, "checks.json")
        CheckLog(f).add(Check(1000, 3, "NEW")); CheckLog(f).add(Check(2000, 0, "OFFLINE"))
        assertEquals(listOf(Check(2000, 0, "OFFLINE"), Check(1000, 3, "NEW")), CheckLog(f).all())
        repeat(50) { CheckLog(f).add(Check(3000L + it, 0, "NONE")) }
        assertEquals(30 to 3049L, CheckLog(f).all().size to CheckLog(f).all().first().at)
        f.writeText("испорчен"); assertEquals(emptyList<Check>(), CheckLog(f).all())
        CheckLog(f).add(Check(1, 1, "NEW")); assertEquals(1, CheckLog(f).all().size)
    }

    /** Чек, который виден в обоих аккаунтах, в общем списке один, и товары берутся там, где они есть. */
    @Test fun `общий список без повторов, от нового к старому`() {
        fun view(key: String, fd: Int, date: String, items: Boolean) = ReceiptView.of(JSONObject()
            .put("receipt", JSONObject().put("key", key).put("kktOwner", "Лавка").put("totalSum", "10").put("createdDate", date).put("fiscalDriveNumber", "ФН").put("fiscalDocumentNumber", fd))
            .put("fiscal", if (items) JSONObject().put("items", JSONArray().put(JSONObject().put("name", "Хлеб").put("sum", 10))) else JSONObject.NULL))
        val l = merge(mapOf(
            1 to listOf(view("a", 7, "2026-12-20T10:00:00", false), view("b", 8, "2026-12-22T10:00:00", true)),
            2 to listOf(view("c", 7, "2026-12-20T10:00:00", true), view("d", 9, "2026-12-21T10:00:00", true)),
        ))
        assertEquals(listOf("ФН:8", "ФН:9", "ФН:7"), l.map { it.view.uid })
        assertEquals(listOf(listOf(1), listOf(2), listOf(1, 2)), l.map { it.accounts })
        assertEquals(setOf("a", "c") to 1, l[2].keys to l[2].view.items?.size)
    }

    @Test fun `прочитанное не читается заново, но пришедшие товары видны`() {
        val d = dir(); val book = ReceiptBook(d); val cache = mutableMapOf<String, Cached>()
        val r = JSONObject().put("key", "k").put("kktOwner", "Лавка").put("totalSum", "10").put("createdDate", "2026-12-20T10:00:00")
        book.put(r, null)
        assertNull(book.all(cache).single().items)
        assertTrue("второй раз тот же самый", book.all(cache).single() === book.all(cache).single())
        book.put(r, JSONObject().put("items", JSONArray().put(JSONObject().put("name", "Хлеб").put("sum", 10))))
        assertEquals(1, book.all(cache).single().items?.size)
        File(d, "0bad.json").writeText("{мусор}")
        assertEquals("нечитаемый файл не мешает остальным", 1, book.all(cache).size)
    }

    @Test fun `фразы о времени и числе`() {
        val d = LocalDate.of(2026, 12, 31)
        assertEquals("сегодня в 13:32", Fmt.at(LocalDateTime.of(2026, 12, 31, 13, 32), d))
        assertEquals("завтра около 13:05", Fmt.next(LocalDateTime.of(2027, 1, 1, 13, 5), d))
        assertEquals("сегодня около 23:00", Fmt.next(LocalDateTime.of(2026, 12, 31, 23, 0), d))
        assertEquals(listOf("Сегодня", "Вчера", "26 декабря", "31 декабря 2025"), listOf(d, d.minusDays(1), LocalDate.of(2026, 12, 26), LocalDate.of(2025, 12, 31)).map { Fmt.day(it, d) })
        assertEquals(listOf("Пришёл 1 новый чек", "Пришло 3 новых чека", "Пришло 11 новых чеков", "Пришёл 21 новый чек"), listOf(1, 3, 11, 21).map(Fmt::arrived))
    }

    @Test fun `новые чеки помнятся, пока не придут следующие`() {
        val f = File(dir(), "new/1.json"); val book = ReceiptBook(dir()); val seen = mutableListOf<String>()
        collect(client(FakeFns(3)), book, "a", "b", found = { NewList(f).add(it); seen += it.key })
        assertEquals(3 to 3, NewList(f).all().size to seen.toSet().size)
        assertTrue(NewList(f).all().all { it.shop.isNotEmpty() })
        collect(client(FakeFns(4)), book, "a", "b", found = { NewList(f).add(it) })
        assertEquals("старые не повторяются", 4, NewList(f).all().size)
        NewList(f).clear(); assertEquals(0, NewList(f).all().size)
        f.writeText("испорчен"); assertEquals(0, NewList(f).all().size)
    }

    @Test fun `файл открывается и содержит все чеки`() {
        val book = ReceiptBook(dir())
        collect(client(FakeFns(3)), book, "a", "b")
        val w = java.io.StringWriter()
        assertEquals(3, book.export(w))
        val o = JSONObject(w.toString())
        assertEquals(3 to 3, o.getInt("count") to o.getJSONArray("receipts").length())
        assertEquals("Хлеб", o.getJSONArray("receipts").getJSONObject(0).getJSONObject("fiscal").getJSONArray("items").getJSONObject(0).getString("name"))
    }

    /** Как настоящая ФНС: чеки с одинаковым временем на каждой странице стоят в другом порядке. */
    private class ShakyFns(val all: List<Pair<String, String>>) : Transport {
        var calls = 0
        override fun post(url: String, headers: Map<String, String>, body: String): Answer {
            if (url.endsWith("fiscal_data")) return Answer(200, """{"totalSum":1,"items":[]}""")
            calls++
            val b = JSONObject(body); val offset = b.getInt("offset")
            val fit = all.filter { it.second.take(10) in b.getString("dateFrom")..b.getString("dateTo") }
                .sortedWith(compareByDescending<Pair<String, String>> { it.second }.thenBy { java.util.Random((it.first + "/" + offset).hashCode() * 7919L).nextInt() })
            val a = JSONArray()
            fit.drop(offset).take(10).forEach { a.put(JSONObject().put("key", it.first).put("createdDate", it.second)) }
            return Answer(200, JSONObject().put("receipts", a).put("hasMore", offset + 10 < fit.size).toString())
        }
    }

    @Test fun `чеки с одинаковым временем не теряются на стыке страниц`() {
        // 104 чека за октябрь пачками по 1–7 в одну минуту, как у больших магазинов.
        val r = java.util.Random(7)
        val all = mutableListOf<Pair<String, String>>()
        while (all.size < 104) {
            val t = "2026-10-%02dT%02d:%02d:00".format(1 + r.nextInt(31), r.nextInt(24), r.nextInt(60))
            repeat(1 + r.nextInt(7)) { all += "k${all.size}" to t }
        }
        val plain = HashSet<String>()
        val shaky = ShakyFns(all)
        for (o in 0 until all.size step 10) JSONObject(shaky.post("receipt", emptyMap(), """{"offset":$o,"dateFrom":"2026-10-01","dateTo":"2026-11-01"}""").body)
            .getJSONArray("receipts").let { a -> for (i in 0 until a.length()) plain += a.getJSONObject(i).getString("key") }
        assertTrue("поддельная ФНС должна терять чеки", plain.size < all.size)
        shaky.calls = 0
        assertEquals(all.size, client(shaky).list("2026-10-01", "2026-11-01").size)
        assertTrue("слишком много запросов: ${shaky.calls}", shaky.calls < 80)
    }

    @Test fun `тридцать чеков в одну минуту — тоже все`() {
        val all = (0 until 30).map { "k$it" to "2026-10-05T12:00:00" }
        assertEquals(30, client(ShakyFns(all)).list("2026-10-01", "2026-11-01").size)
    }

    @Test fun `без повторов лишних запросов нет`() {
        val f = FakeFns(23)
        assertEquals(23, client(f).list("2026-10-01", "2026-11-01").size)
        assertEquals(3, f.calls.count { it == "receipt" })
    }

    @Test fun `код сервера — адрес и ключ одной строкой, лишние пробелы не мешают`() {
        val c = ServerCode.parse(" https://site.example/api/receipts#0123456789abcdef0123\n")!!
        assertEquals("https://site.example/api/receipts", c.url)
        assertEquals("0123456789abcdef0123", c.key)
        assertEquals("перенос строки внутри", "0123456789abcdef0123", ServerCode.parse("https://site.example/api/receipts#0123456789\nabcdef0123")!!.key)
        assertFalse("ключ не должен попасть в журнал", "abcdef" in c.toString())
    }

    @Test fun `чужой текст из буфера — не код сервера`() {
        listOf(null, "", "привет", "https://site.example/api/receipts", "https://site.example/api/receipts#короткий", "https://site.example/api/receipts#0123",
            "http://site.example/api/receipts#0123456789abcdef0123", "ftp://site.example/a#0123456789abcdef0123",
            "https://user@site.example/a#0123456789abcdef0123").forEach { assertNull("$it", ServerCode.parse(it)) }
    }

    @Test fun `проверка кода — пустая посылка, отказ сервера отличим от поломки`() {
        val bodies = mutableListOf<String>()
        fun sender(code: Int, body: String) = Sender("u", "k", object : Transport {
            override fun post(url: String, headers: Map<String, String>, b: String): Answer { bodies += b; return Answer(code, body) }
        }, SentList(File.createTempFile("sent", "")))
        sender(200, """{"accepted":0}""").check()
        assertEquals(0, JSONObject(bodies.single()).getJSONArray("receipts").length())
        fun denied(code: Int, body: String) = try { sender(code, body).check(); null } catch (e: ServerException) { e.denied }
        assertEquals(true, denied(403, "{}"))
        assertEquals(false, denied(404, "404 page not found"))
        assertEquals("чужая страница", false, denied(200, "<html>"))
    }
}
