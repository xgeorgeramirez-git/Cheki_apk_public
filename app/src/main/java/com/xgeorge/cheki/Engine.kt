package com.xgeorge.cheki

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.xgeorge.cheki.core.Cached
import com.xgeorge.cheki.core.Check
import com.xgeorge.cheki.core.CheckLog
import com.xgeorge.cheki.core.Daily
import com.xgeorge.cheki.core.Entry
import com.xgeorge.cheki.core.FnsClient
import com.xgeorge.cheki.core.FnsException
import com.xgeorge.cheki.core.Months
import com.xgeorge.cheki.core.NewList
import com.xgeorge.cheki.core.NewReceipt
import com.xgeorge.cheki.core.Pace
import com.xgeorge.cheki.core.ReceiptBook
import com.xgeorge.cheki.core.Sender
import com.xgeorge.cheki.core.SentList
import com.xgeorge.cheki.core.Shops
import com.xgeorge.cheki.core.ServerCode
import com.xgeorge.cheki.core.ServerException
import com.xgeorge.cheki.core.Session
import com.xgeorge.cheki.core.Stopped
import com.xgeorge.cheki.core.collect
import com.xgeorge.cheki.core.merge
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

enum class Login { NONE, OK, LOST }
/** Порядок не менять: номер хранится в телефоне. UNTRUSTED — телефон не узнал сертификат сайта. */
enum class Trouble { NONE, NO_CONNECTION, REFUSED, UNTRUSTED }

/** NEW — код сервера ещё не вставлен, чеки ждут в телефоне. DENIED — сервер отвечает, но код ему не подошёл. */
enum class Server { NEW, OK, FAILED, DENIED }

data class AccountState(
    val login: Login,
    val at: LocalDateTime?,
    val added: Int,
    /** Сколько чеков в телефоне и сколько из них уже есть на сервере. */
    val count: Int,
    val sent: Int,
    val trouble: Trouble,
    val busy: Boolean = false,
    val month: String? = null,
    val done: Int = 0,
    val total: Int = 0,
    val name: String = "",
    /** Ждёт, пока проверяется другой аккаунт. */
    val queued: Boolean = false,
    /** Пришли последними: метка держится, пока не придут следующие. */
    val news: List<NewReceipt> = emptyList(),
)

enum class Stage { IDLE, ASK, FETCH, SEND }

/** Чем кончилось: показывается на кнопке и в заголовке. */
enum class End { NEW, NONE, LOGIN, OFFLINE, REFUSED, SERVER, UNTRUSTED, STOPPED }

/** Что происходит сейчас. [part] — доля всей работы этой стадии, от 0 до 1. */
data class Work(val stage: Stage = Stage.IDLE, val done: Int = 0, val total: Int = 0, val part: Float = 0f, val found: Int = 0, val end: End? = null, val number: Int = 0)

/** Собирает и отправляет чеки обоих аккаунтов по очереди, одним потоком: два продления ключа не идут одновременно. */
object Engine {
    val ACCOUNTS = listOf(1, 2)
    private const val NAME = 24
    /** Версия 2: до 0.2.2 чеки терялись на стыке страниц, поэтому все месяцы проверяются ещё раз. */
    private const val MONTHS = "months2_"

    private lateinit var app: Context
    private lateinit var vault: Vault
    private lateinit var sent: SentList
    private lateinit var shops: Shops
    private lateinit var log: CheckLog
    /** Прошлые проверки, новые сверху. Меняется в главном потоке. */
    var checks: List<Check> = emptyList()
        private set
    private val shelf = ACCOUNTS.associateWith { mutableMapOf<String, Cached>() }
    private val prefs by lazy { app.getSharedPreferences("state", Context.MODE_PRIVATE) }
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pace = Pace()
    private val states = mutableMapOf<Int, AccountState>()
    private val listeners = mutableSetOf<() -> Unit>()
    @Volatile private var stopping = false
    /** Меняется только в главном потоке. */
    var work = Work()
        private set

    fun start(context: Context) {
        app = context.applicationContext
        vault = Vault(app)
        sent = SentList(File(app.filesDir, "sent.txt"))
        shops = Shops(File(app.filesDir, "shops.json"))
        log = CheckLog(File(app.filesDir, "checks.json"))
        checks = log.all()
        ACCOUNTS.forEach { states[it] = read(it) }
    }

    /** Все открытые методы вызываются из главного потока. */
    private fun read(a: Int): AccountState {
        val login = when {
            vault.load(a) == null -> Login.NONE
            prefs.getBoolean("lost$a", false) -> Login.LOST
            else -> Login.OK
        }
        // Время показывается после первого полного сбора: пока январь 2026 не пройден, сбор не закончен.
        val whole = Months.FIRST.toString() in prefs.getStringSet("$MONTHS$a", emptySet()).orEmpty()
        val at = prefs.getLong("at$a", 0).takeIf { it > 0 && whole }
            ?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
        val trouble = Trouble.entries.getOrElse(prefs.getInt("trouble$a", 0)) { Trouble.NONE }
        return AccountState(login, at, prefs.getInt("added$a", 0), book(a).count(), book(a).sentCount(), trouble, name = name(a), news = news(a).all())
    }

    fun state(account: Int) = states.getValue(account)
    fun server(): Server = if (vault.server() == null) Server.NEW else Server.entries.getOrElse(prefs.getInt("server", 0)) { Server.OK }
    fun isBusy() = work.stage != Stage.IDLE || states.values.any { it.busy }
    /** Адрес сайта с тратами: он там же, где приёмник чеков. */
    fun home(): String? = vault.server()?.url?.let { Regex("^https?://[^/]+").find(it)?.value }
    fun name(a: Int): String = prefs.getString("name$a", null) ?: "Аккаунт $a"
    /** Имя магазина, такое же, как на сайте. */
    fun shop(inn: String?, legal: String) = shops.title(inn, legal)
    private fun news(a: Int) = NewList(File(app.filesDir, "new/$a.json"))
    /** Чеки обоих аккаунтов одним списком. Читает с диска: вызывать не из главного потока. */
    fun entries(): List<Entry> = synchronized(shelf) { merge(shelf.mapValues { (a, cache) -> book(a).all(cache) }) }
    /** Владелец видел экран: придут следующие чеки, и прежние перестанут быть новыми. Не видел — копятся. */
    fun looked() { if (!isBusy()) prefs.edit().putBoolean("looked", true).commit() }
    /** Первый новый чек этой проверки. */
    private fun fresh() {
        if (!prefs.getBoolean("looked", true)) return
        ACCOUNTS.forEach { news(it).clear() }
        prefs.edit().putBoolean("looked", false).commit()
        main.post { ACCOUNTS.forEach { states[it] = state(it).copy(news = emptyList()) } }
    }

    /** Имя видно и на сайте, поэтому сразу уходит на сервер. Нет связи — уйдёт со следующей проверкой. */
    fun rename(a: Int, text: String) {
        val n = text.trim().replace(Regex("\\s+"), " ").take(NAME)
        prefs.edit().putString("name$a", n.ifEmpty { null }).commit()
        states[a] = state(a).copy(name = name(a))
        tell()
        val code = vault.server() ?: return
        worker.execute { runCatching { sender(code).check(a, null, name(a)) } }
    }

    /** Когда каждый аккаунт, в который выполнен вход, последний раз проверялся удачно. */
    private fun checks(): List<Long?> = ACCOUNTS.filter { vault.load(it) != null && !prefs.getBoolean("lost$it", false) }.map { a -> prefs.getLong("at$a", 0).takeIf { it > 0 } }
    /** Сайт не принял чеки: это тоже повод попробовать раньше, чем через сутки. */
    private fun stuck() = server() == Server.FAILED && checks().isNotEmpty()
    fun due() = stuck() || Daily.due(System.currentTimeMillis(), checks())
    fun nextWake() = if (stuck()) System.currentTimeMillis() + 3 * Daily.HOUR else Daily.next(System.currentTimeMillis(), checks())
    /** Последняя проверка, которую телефон начал сам: доказательство, что работа в фоне разрешена. */
    fun lastAuto(): LocalDateTime? = prefs.getLong("auto", 0).takeIf { it > 0 }?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
    fun wentAuto() { if (App.shown == 0) prefs.edit().putLong("auto", System.currentTimeMillis()).putBoolean("missed", false).commit(); main.post { tell() } }
    /** Приложение открыли, а сутки назад оно само не сработало. Помнится, пока снова не сработает. */
    fun noteMissed() { if (Daily.missed(System.currentTimeMillis(), checks())) prefs.edit().putBoolean("missed", true).commit() }
    fun missed() = prefs.getBoolean("missed", false)
    /** «Уже включено»: предупреждение уходит и вернётся, только если проверка правда пропадёт. */
    fun confirm() { prefs.edit().putBoolean("confirmed", true).putBoolean("missed", false).commit(); tell() }
    fun confirmed() = prefs.getBoolean("confirmed", false)
    fun listen(l: () -> Unit) { listeners += l }
    fun forget(l: () -> Unit) { listeners -= l }
    fun book(account: Int) = ReceiptBook(File(app.filesDir, "receipts/$account"))
    fun knownKeys(): Set<String> = ACCOUNTS.mapNotNull { vault.load(it)?.refresh }.toSet()

    /** Первый полный сбор ещё не закончен. */
    fun isFirstTime() = ACCOUNTS.any { state(it).login == Login.OK && state(it).at == null }

    fun loggedIn(account: Int, session: Session) {
        vault.save(account, session)
        prefs.edit().putBoolean("lost$account", false).putInt("trouble$account", 0).commit()
        Journal.add("аккаунт $account: вход выполнен")
        Notify.loginBack(app, account)
        states[account] = state(account).copy(login = Login.OK, trouble = Trouble.NONE)
        DailyJob.plan(app)
        DailyJob.wake(app)
        collect(listOf(account))
    }

    /** Вставлен код сервера: сразу проверяется, и уходит всё, что ждало. Возвращает false, если это не код. */
    fun connect(text: String?): Boolean {
        val code = ServerCode.parse(text) ?: return false
        vault.saveServer(code)
        prefs.edit().putInt("server", Server.OK.ordinal).commit()
        Journal.add("код сервера вставлен")
        if (!isBusy()) stopping = false
        worker.execute { ACCOUNTS.forEach { a -> send(a, null); main.post { update(a) { it.copy(sent = book(a).sentCount()) } } } }
        tell()
        return true
    }

    /** Приложение открыли, а раз в день оно само не сработало: телефон мог запретить работу в фоне. */
    fun collectIfOld() { if (!isBusy() && due() && work.end != End.REFUSED) collect() }

    /** Приложение на экране: сбор идёт под постоянным уведомлением, и его можно свернуть. */
    fun collect(accounts: List<Int> = ACCOUNTS) {
        if (enqueue(accounts)) CollectService.start(app)
    }

    /** Возвращает false, если собирать нечего. */
    fun enqueue(accounts: List<Int> = ACCOUNTS): Boolean {
        val ready = accounts.filter { state(it).login == Login.OK && !state(it).busy }
        if (ready.isEmpty()) return false
        if (!isBusy()) { stopping = false; work = Work(Stage.ASK, number = work.number) }
        ready.forEachIndexed { i, a -> states[a] = state(a).copy(busy = true, queued = i > 0, month = null, done = 0, total = 0) }
        tell()
        worker.execute { batch(ready) }
        return true
    }

    fun stop() { stopping = true }

    /** Сначала все аккаунты проверяются в ФНС, потом новое уходит на сервер: на экране это две понятные стадии. */
    private fun batch(accounts: List<Int>) {
        var found = 0
        main.post { work = Work(Stage.ASK, number = work.number); tell() }
        val results = accounts.withIndex().associate { (i, a) ->
            main.post { update(a) { it.copy(queued = false) } }
            val first = prefs.getLong("at$a", 0) == 0L
            val result = run(a, i.toFloat() / accounts.size, 1f / accounts.size) { found++ }
            // Первый раз собирает долго: не ждём второго аккаунта, чтобы обрыв ничего не задержал.
            if (first) send(a, result)
            main.post { states[a] = read(a); tell() }
            a to result
        }
        val waiting = accounts.sumOf { book(it).unsent().size }
        if (vault.server() != null) main.post { work = work.copy(stage = Stage.SEND, done = 0, total = waiting, part = 0f); tell() }
        accounts.forEach { send(it, results[it]) }
        main.post {
            accounts.forEach { states[it] = read(it) }
            val s = accounts.map(::state)
            val end = when {
                s.any { it.login == Login.LOST } -> End.LOGIN
                s.any { it.trouble == Trouble.UNTRUSTED } -> End.UNTRUSTED
                s.any { it.trouble == Trouble.NO_CONNECTION } -> End.OFFLINE
                s.any { it.trouble == Trouble.REFUSED } -> End.REFUSED
                vault.server() != null && server() != Server.OK -> End.SERVER
                results.values.any { it == null } -> End.STOPPED
                found > 0 -> End.NEW
                else -> End.NONE
            }
            log.add(Check(System.currentTimeMillis(), found, end.name))
            checks = log.all()
            work = Work(found = found, end = end, number = work.number + 1)
            DailyJob.wake(app)
            tell()
        }
    }

    /** Возвращает, что сказать серверу: ok, lost, refused или null, если проверка не закончена. */
    private fun run(a: Int, from: Float, share: Float, onNew: () -> Unit): String? {
        val book = book(a)
        val edit = prefs.edit()
        var result: String? = null
        try {
            val session = vault.load(a) ?: throw FnsException.LoginLost("ключ не читается")
            val client = FnsClient(Site.base, HttpTransport, pace, session, { vault.save(a, it) }) { Journal.add("аккаунт $a: $it") }
            val today = LocalDate.now()
            val done = prefs.getStringSet("$MONTHS$a", emptySet()).orEmpty().toMutableSet()
            val last = prefs.getLong("at$a", 0).takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
            book.heal().let { if (it > 0) { Journal.add("аккаунт $a: недописанных файлов $it, забираю эти чеки заново"); prefs.edit().putBoolean("again$a", true).commit() } }
            val months = Months.todo(today, done, last)
            // Обычно только текущий и прошлый месяц. Весь период — лишь когда нашёлся недописанный файл: из какого он месяца, неизвестно.
            // Давние месяцы идут следом: если телефон оборвёт, сегодняшняя проверка уже засчитана.
            val again = last != null && prefs.getBoolean("again$a", false)
            val old = if (again) Months.todo(today, emptySet()) - months.toSet() else emptyList()
            var added = 0
            fun check(i: Int, m: java.time.YearMonth) {
                val (start, end) = Months.range(m)
                val name = Months.name(m, today)
                val before = book.count()
                fun part(k: Float) = from + share * (i + k) / (months.size + old.size)
                val r = collect(client, book, start, end, { stopping }, { new ->
                    onNew()
                    // Первый раз «новые» — это весь год: выделять нечего.
                    if (last != null) { fresh(); news(a).add(new) }
                    main.post { work = work.copy(found = work.found + 1); if (last != null) states[a] = state(a).copy(news = news(a).all()) }
                }) { d, t ->
                    main.post {
                        work = work.copy(stage = if (t > 0) Stage.FETCH else Stage.ASK, done = d, total = t, part = part(if (t > 0) d.toFloat() / t else 0f))
                        update(a) { it.copy(month = name, done = d, total = t, count = book.count()) }
                    }
                }
                added += book.count() - before
                if (r.added > 0) Journal.add("аккаунт $a: $name, новых ${r.added}, без товаров ${r.withoutItems}")
                done += m.toString()
                prefs.edit().putStringSet("$MONTHS$a", done.toSet()).commit()
            }
            months.forEachIndexed(::check)
            result = "ok"
            edit.putLong("at$a", System.currentTimeMillis()).putInt("trouble$a", Trouble.NONE.ordinal)
            try {
                old.forEachIndexed { i, m -> check(months.size + i, m) }
                if (again) edit.remove("again$a")
            } catch (e: FnsException.LoginLost) {
                throw e
            } catch (e: Exception) {
                Journal.add("аккаунт $a: давние месяцы проверю в другой раз, ${e.message}")
            }
            edit.putInt("added$a", added)
            Journal.add("аккаунт $a: собрано, новых $added, всего ${book.count()}")
        } catch (e: Stopped) {
            Journal.add("аккаунт $a: сбор прерван, продолжу позже")
        } catch (e: FnsException.LoginLost) {
            Journal.add("аккаунт $a: вход слетел, ${e.message}")
            edit.putBoolean("lost$a", true).putInt("trouble$a", Trouble.NONE.ordinal)
            Notify.loginLost(app, a)
            result = "lost"
        } catch (e: FnsException.NoConnection) {
            edit.putInt("trouble$a", (if (e.untrusted) Trouble.UNTRUSTED else Trouble.NO_CONNECTION).ordinal)
        } catch (e: Exception) {
            Journal.add("аккаунт $a: ${e.javaClass.simpleName} ${e.message}")
            edit.putInt("trouble$a", Trouble.REFUSED.ordinal)
            result = "refused"
        }
        edit.commit()
        return result
    }

    private fun sender(code: ServerCode) = Sender(code.url, code.key, HttpTransport, sent, names = { shops.save(it) }) { Journal.add(it) }

    private fun send(a: Int, result: String?) {
        val code = vault.server() ?: return
        val book = book(a)
        val result = try {
            val sender = sender(code)
            sender.check(a, result, prefs.getString("name$a", null))
            sender.reconcile(book)
            var left = book.unsent().size
            sender.send(a, book, { stopping }) { now ->
                val step = left - now
                left = now
                main.post {
                    if (work.stage == Stage.SEND) (work.done + step).let { work = work.copy(done = it, total = maxOf(work.total, it), part = it / maxOf(1f, work.total.toFloat())) }
                    update(a) { s -> s.copy(sent = book.sentCount()) }
                }
            }
            Server.OK
        } catch (e: Stopped) {
            return
        } catch (e: Exception) {
            Journal.add("отправка: ${e.message}")
            if ((e as? ServerException)?.denied == true) Server.DENIED else Server.FAILED
        }
        prefs.edit().putInt("server", result.ordinal).commit()
    }

    private fun update(a: Int, f: (AccountState) -> AccountState) { states[a] = f(state(a)); tell() }
    private fun tell() = listeners.toList().forEach { it() }
}
