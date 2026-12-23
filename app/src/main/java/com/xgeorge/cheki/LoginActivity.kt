package com.xgeorge.cheki

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.xgeorge.cheki.Ui.addAll
import com.xgeorge.cheki.Ui.button
import com.xgeorge.cheki.Ui.column
import com.xgeorge.cheki.Ui.dp
import com.xgeorge.cheki.Ui.row
import com.xgeorge.cheki.Ui.text
import com.xgeorge.cheki.Ui.wide
import com.xgeorge.cheki.core.Probe
import java.io.ByteArrayInputStream

/**
 * Вход в один аккаунт на сайте ФНС. Браузер здесь временный: перед каждым входом и после него он пуст,
 * поэтому второй аккаунт не видит первого. «Выйти» на сайте не нажимается, и ключ первого остаётся живым.
 */
class LoginActivity : Activity() {
    private var account = 0
    lateinit var web: WebView
        private set
    private lateinit var trouble: LinearLayout
    private lateinit var hint: TextView
    private val main = Handler(Looper.getMainLooper())
    private var finishing = false
    private var noDevice = 0

    /** Адреса, чьё хранилище ещё не очищено. Пока очередь не пуста, в сеть ничего не уходит. */
    private val toClean = ArrayDeque(Site.origins())
    @Volatile private var cleaning = true
    /** Открыт сам сайт, а не пустая страница очистки. */
    var ready = false
        private set
    private val probe = object : Runnable {
        override fun run() {
            look()
            main.postDelayed(this, 1000)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        account = intent.getIntExtra("account", 0)
        Ui.edgeToEdge(this)

        val top = row().apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_close)
                background = null
                contentDescription = "Закрыть вход"
                setOnClickListener { finish() }
            }, dp(48), dp(48))
            addView(text("Вход: ${Engine.name(account)}", 21f, 600))
        }
        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }
        // Капча сайта живёт на чужом адресе и без своих cookie не работает.
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = Client()
        trouble = column(16).apply {
            setBackgroundColor(Ui.GROUND)
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            visibility = View.GONE
            addAll(
                text("Сайт ФНС не открылся", 20f, 600).apply { gravity = Gravity.CENTER },
                text("Если включён VPN, выключите его и попробуйте ещё раз.", 16f, 400, Ui.SOFT).apply { gravity = Gravity.CENTER },
            )
            addView(button("Открыть ещё раз", 18f, 52, 16, Ui.BLUE).apply {
                setPadding(dp(24), 0, dp(24), 0)
                setOnClickListener { trouble.visibility = View.GONE; web.loadUrl(Site.base + "/") }
            })
        }
        hint = text("После входа окно закроется само.\nКнопку «Выйти» на сайте не нажимайте.", 15f, 500).apply {
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val root = column().apply {
            setBackgroundColor(Ui.WHITE)
            addView(top, wide())
            addView(FrameLayout(context).apply { addView(web); addView(trouble) }, wide(0, 1f))
            addView(hint, wide())
        }
        Ui.fit(root) { keyboard -> hint.visibility = if (keyboard) View.GONE else View.VISIBLE }
        setContentView(root)

        Journal.add("вход: аккаунт $account")
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies {
            if (!isDestroyed) cleanNext()
        }
    }

    /**
     * deleteAllData() срабатывает не сразу, и новый вход иногда видел ключ прошлого аккаунта. Сайт мог бы его
     * продлить, и ключ в приложении умер бы. Поэтому сначала открываем пустую страницу на том же адресе
     * (её отдаёт само приложение), чистим хранилище изнутри и проверяем, что оно осталось пустым.
     */
    private fun cleanNext() {
        val next = toClean.firstOrNull()
        if (next != null) return web.loadUrl("$next/")
        cleaning = false
        web.loadUrl(Site.base + "/")
        main.postDelayed(probe, 1000)
    }

    private fun clean(origin: String): Unit = web.evaluateJavascript(Probe.CLEAN) {
        main.postDelayed({
            web.evaluateJavascript(Probe.LEFT) { left ->
                if (toClean.firstOrNull() != origin) return@evaluateJavascript
                if (left == "0") { toClean.remove(origin); cleanNext() } else clean(origin)
            }
        }, 300)
    }

    private fun look() {
        if (finishing || cleaning || !Site.isReceipts(web.url)) return
        web.evaluateJavascript(Probe.SCRIPT) { raw ->
            if (finishing || isDestroyed) return@evaluateJavascript
            when (val s = Probe.parse(raw, web.settings.userAgentString)) {
                Probe.NotYet -> noDevice = 0
                is Probe.NoDevice -> if (++noDevice == 5) {
                    Journal.add("вход: ключ есть, устройства нет; поля: ${s.names.joinToString()}")
                    hint.text = "Вход выполнен, но приложение его не распознало. Закройте окно и пришлите журнал в чат."
                }
                is Probe.Done -> done(s)
            }
        }
    }

    private fun done(s: Probe.Done) {
        if (s.session.refresh in Engine.knownKeys()) {
            // В браузере остался прошлый вход: это не новый аккаунт. Чистим и открываем сайт заново.
            Journal.add("вход: в браузере был прошлый ключ, очищаю")
            web.evaluateJavascript(Probe.FORGET) { web.reload() }
            return
        }
        finishing = true
        main.removeCallbacks(probe)
        web.evaluateJavascript(Probe.FORGET) {
            web.loadUrl("about:blank")
            Engine.loggedIn(account, s.session)
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        web.destroy()
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies(null)
        super.onDestroy()
    }

    /** Адрес без параметров: в них бывают одноразовые коды. */
    private fun place(url: String?) = android.net.Uri.parse(url.orEmpty()).let { "${it.host}${it.path}" }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            val web = r.url.scheme == "https" || r.url.toString().startsWith(Site.base)
            if (!web) Journal.add("сайт: не открываю ${r.url.scheme}")
            return !web
        }

        override fun onPageStarted(v: WebView, url: String?, icon: Bitmap?) {
            if (!finishing && !cleaning) Journal.add("сайт: ${place(url)}")
        }

        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
            if (cleaning) WebResourceResponse("text/html", "utf-8", ByteArrayInputStream("<html></html>".toByteArray())) else null

        override fun onPageFinished(v: WebView, url: String?) {
            if (cleaning) toClean.firstOrNull()?.let { if (url == "$it/") clean(it) }
            else if (!ready) { v.clearHistory(); ready = true }
        }

        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
            Journal.add("сайт: ${place(r.url.toString())} ошибка ${e.errorCode} ${e.description}")
            if (r.isForMainFrame && !finishing) trouble.visibility = View.VISIBLE
        }

        override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, a: WebResourceResponse) =
            Journal.add("сайт: ${place(r.url.toString())} код ${a.statusCode}")

        override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
            Journal.add("сайт: ${place(e.url)} сертификат не принят, причина ${e.primaryError}")
            h.cancel()
            if (e.url == v.url) trouble.visibility = View.VISIBLE
        }

        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            Journal.add("сайт: браузер остановился")
            finish()
            return true
        }
    }
}
