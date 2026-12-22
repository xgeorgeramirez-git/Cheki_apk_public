package com.xgeorge.cheki

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.xgeorge.cheki.core.FnsClient
import com.xgeorge.cheki.core.FnsException
import com.xgeorge.cheki.core.Months
import com.xgeorge.cheki.core.Pace
import com.xgeorge.cheki.core.ReceiptBook
import com.xgeorge.cheki.core.Sender
import com.xgeorge.cheki.core.SentList
import com.xgeorge.cheki.core.ServerCode
import com.xgeorge.cheki.core.ServerException
import com.xgeorge.cheki.core.Session
import com.xgeorge.cheki.core.Stopped
import com.xgeorge.cheki.core.collect
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

enum class Login { NONE, OK, LOST }
enum class Trouble { NONE, NO_CONNECTION, REFUSED }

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
)

/** Собирает и отправляет чеки обоих аккаунтов по очереди, одним потоком: два продления ключа не идут одновременно. */
object Engine {
    val ACCOUNTS = listOf(1, 2)
    private const val AUTO_HOURS = 20L
    /** Версия 2: до 0.2.2 чеки терялись на стыке страниц, поэтому все месяцы проверяются ещё раз. */
    private const val MONTHS = "months2_"

    private lateinit var app: Context
    private lateinit var vault: Vault
    private lateinit var sent: SentList
    private val prefs by lazy { app.getSharedPreferences("state", Context.MODE_PRIVATE) }
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pace = Pace()
    private val states = mutableMapOf<Int, AccountState>()
    private val listeners = mutableSetOf<() -> Unit>()
    @Volatile private var stopping = false

    fun start(context: Context) {
        app = context.applicationContext
        vault = Vault(app)
        sent = SentList(File(app.filesDir, "sent.txt"))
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
        return AccountState(login, at, prefs.getInt("added$a", 0), book(a).count(), book(a).sentCount(), trouble)
    }

    fun state(account: Int) = states.getValue(account)
    fun server(): Server = if (vault.server() == null) Server.NEW else Server.entries.getOrElse(prefs.getInt("server", 0)) { Server.OK }
    fun isBusy() = states.values.any { it.busy }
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
        collect(listOf(account))
    }

    /** Вставлен код сервера: сразу проверяется, и уходит всё, что ждало. Возвращает false, если это не код. */
    fun connect(text: String?): Boolean {
        val code = ServerCode.parse(text) ?: return false
        vault.saveServer(code)
        prefs.edit().putInt("server", Server.OK.ordinal).commit()
        Journal.add("код сервера вставлен")
        if (!isBusy()) stopping = false
        worker.execute { ACCOUNTS.forEach { a -> send(a, book(a)); main.post { update(a) { it.copy(sent = book(a).sentCount()) } } } }
        tell()
        return true
    }

    /** Приложение открыли, а раз в день оно само не сработало: телефон мог запретить работу в фоне. */
    fun collectIfOld() {
        val old = LocalDateTime.now().minusHours(AUTO_HOURS)
        collect(ACCOUNTS.filter { a -> state(a).at.let { it == null || it < old } && state(a).trouble != Trouble.REFUSED })
    }

    /** Приложение на экране: сбор идёт под постоянным уведомлением, и его можно свернуть. */
    fun collect(accounts: List<Int> = ACCOUNTS) {
        if (enqueue(accounts)) CollectService.start(app)
    }

    /** Возвращает false, если собирать нечего. */
    fun enqueue(accounts: List<Int> = ACCOUNTS): Boolean {
        val ready = accounts.filter { state(it).login == Login.OK && !state(it).busy }
        if (ready.isEmpty()) return false
        if (!isBusy()) stopping = false
        ready.forEach { a ->
            update(a) { it.copy(busy = true, month = null, done = 0, total = 0) }
            worker.execute { run(a) }
        }
        return true
    }

    fun stop() { stopping = true }

    private fun run(a: Int) {
        val book = book(a)
        val edit = prefs.edit()
        try {
            val session = vault.load(a) ?: throw FnsException.LoginLost("ключ не читается")
            val client = FnsClient(Site.base, HttpTransport, pace, session, { vault.save(a, it) }) { Journal.add("аккаунт $a: $it") }
            val today = LocalDate.now()
            val done = prefs.getStringSet("$MONTHS$a", emptySet()).orEmpty().toMutableSet()
            var added = 0
            for (m in Months.todo(today, done)) {
                val (from, to) = Months.range(m)
                val name = Months.name(m, today)
                val before = book.count()
                val r = collect(client, book, from, to, { stopping }) { d, t ->
                    main.post { update(a) { it.copy(month = name, done = d, total = t, count = book.count()) } }
                }
                added += book.count() - before
                if (r.added > 0) Journal.add("аккаунт $a: $name, новых ${r.added}, без товаров ${r.withoutItems}")
                done += m.toString()
                prefs.edit().putStringSet("$MONTHS$a", done.toSet()).commit()
            }
            Journal.add("аккаунт $a: собрано, новых $added, всего ${book.count()}")
            edit.putLong("at$a", System.currentTimeMillis()).putInt("added$a", added).putInt("trouble$a", Trouble.NONE.ordinal)
        } catch (e: Stopped) {
            Journal.add("аккаунт $a: сбор прерван, продолжу позже")
        } catch (e: FnsException.LoginLost) {
            Journal.add("аккаунт $a: вход слетел, ${e.message}")
            edit.putBoolean("lost$a", true).putInt("trouble$a", Trouble.NONE.ordinal)
            Notify.loginLost(app, a)
        } catch (e: FnsException.NoConnection) {
            edit.putInt("trouble$a", Trouble.NO_CONNECTION.ordinal)
        } catch (e: Exception) {
            Journal.add("аккаунт $a: ${e.javaClass.simpleName} ${e.message}")
            edit.putInt("trouble$a", Trouble.REFUSED.ordinal)
        }
        edit.commit()
        // Собранное уходит на сервер, даже если сбор оборвался.
        send(a, book)
        main.post { states[a] = read(a); tell() }
    }

    private fun send(a: Int, book: ReceiptBook) {
        val code = vault.server() ?: return
        val result = try {
            val sender = Sender(code.url, code.key, HttpTransport, sent) { Journal.add(it) }
            sender.check()
            sender.send(a, book, { stopping }) { main.post { update(a) { s -> s.copy(sent = book.sentCount()) } } }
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
