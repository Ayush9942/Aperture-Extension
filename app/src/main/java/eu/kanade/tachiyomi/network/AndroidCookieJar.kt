package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

class AndroidCookieJar : CookieJar {
    val manager: CookieManager? by lazy {
        runCatching { CookieManager.getInstance() }.getOrNull()
    }

    private val memoryFallback = ConcurrentHashMap<String, List<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val urlString = url.toString()
        val mgr = manager
        if (mgr != null) {
            cookies.forEach { mgr.setCookie(urlString, it.toString()) }
        } else {
            memoryFallback[url.host] = cookies
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val raw = manager?.getCookie(url.toString()) ?: return memoryFallback[url.host].orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
    }

    fun removeAll() {
        memoryFallback.clear()
        runCatching { manager?.removeAllCookies(null) }
    }
}
