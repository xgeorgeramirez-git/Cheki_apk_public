package com.xgeorge.cheki

import android.net.http.X509TrustManagerExtensions
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Спрашивает сам Android, кому приложение верит. В сеть не ходит. */
@RunWith(AndroidJUnit4::class)
class TrustTest {
    private val res = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val android = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).run {
        init(null as KeyStore?)
        X509TrustManagerExtensions(trustManagers.filterIsInstance<X509TrustManager>().single())
    }

    private fun trusts(raw: Int, host: String): Boolean {
        val c = res.openRawResource(raw).use { CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate }
        return try { android.checkServerTrusted(arrayOf(c), "RSA", host); true } catch (e: CertificateException) { false }
    }

    @Test fun nalogOnly() {
        for (host in listOf("mco.nalog.ru", "lkdr.nalog.ru", "nalog.ru")) {
            assertTrue("GlobalSign для $host", trusts(R.raw.globalsign_dv_2025, host))
            assertTrue("Минцифры для $host", trusts(R.raw.mincifry_root, host))
        }
        for (host in listOf("example.com", "nalog.ru.example.com", "notnalog.ru"))
            assertFalse("Минцифры не для $host", trusts(R.raw.mincifry_root, host))
    }
}
