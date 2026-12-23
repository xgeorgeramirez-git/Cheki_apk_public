package com.xgeorge.cheki

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.xgeorge.cheki.core.Answer
import com.xgeorge.cheki.core.Transport
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Journal.open(File(filesDir, "journal.txt"))
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { Journal.add("сбой: ${e.javaClass.simpleName} ${e.message} ${e.stackTrace.take(4).joinToString()}") }
            system?.uncaughtException(t, e)
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { shown++ }
            override fun onActivityStopped(a: Activity) { shown-- }
            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
        Notify.channels(this)
        Engine.start(this)
        DailyJob.plan(this)
        DailyJob.wake(this)
    }

    companion object {
        /** Сколько экранов приложения сейчас открыто. Ноль — телефон разбудил его сам. */
        var shown = 0
            private set
    }
}

object Site {
    /** Проверки на эмуляторе подставляют сюда поддельный сайт. */
    @Volatile
    var base = "https://mco.nalog.ru"

    /** Ключи входа читаются только на самих сайтах «Мои чеки онлайн». */
    fun isReceipts(url: String?): Boolean = url != null && origins().any { url.startsWith("$it/") }

    fun origins(): List<String> = listOf(base, "https://mco.nalog.ru", "https://lkdr.nalog.ru").distinct()
}

object HttpTransport : Transport {
    override fun post(url: String, headers: Map<String, String>, body: String): Answer {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.doOutput = true
            headers.forEach(c::setRequestProperty)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            return Answer(code, stream?.use { it.readBytes().decodeToString() }.orEmpty())
        } finally {
            c.disconnect()
        }
    }
}
