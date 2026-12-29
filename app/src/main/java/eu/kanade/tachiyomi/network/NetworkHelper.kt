package eu.kanade.tachiyomi.network

import android.content.Context
import android.webkit.WebSettings
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class NetworkHelper(context: Context) {
    companion object {
        @Volatile
        private var resolvedUa: String? = null

        fun defaultUserAgentProvider(): String =
            resolvedUa ?: "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        fun initUserAgent(context: Context) {
            if (resolvedUa != null) return
            runCatching {
                val raw = WebSettings.getDefaultUserAgent(context)
                if (raw.isNotBlank()) {
                    resolvedUa = raw
                        .replace("; wv)", ")")
                        .replace(Regex(" Version/[\\d.]+ "), " ")
                }
            }
        }
    }

    fun defaultUserAgentProvider(): String = Companion.defaultUserAgentProvider()

    val cookieJar = AndroidCookieJar()

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .cache(
            Cache(
                directory = File(context.cacheDir, "bridge_http_cache"),
                maxSize = 5L * 1024 * 1024,
            ),
        )
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.header("User-Agent") != null) {
                chain.proceed(req)
            } else {
                chain.proceed(
                    req.newBuilder()
                        .header("User-Agent", defaultUserAgentProvider())
                        .build(),
                )
            }
        }
        .build()

    val nonCloudflareClient: OkHttpClient = client

    val cloudflareClient: OkHttpClient = client
}
