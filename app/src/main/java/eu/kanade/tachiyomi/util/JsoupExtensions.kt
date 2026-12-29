package eu.kanade.tachiyomi.util

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import rx.Observable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun Response.asJsoup(html: String? = null): Document {
    return Jsoup.parse(html ?: body?.string().orEmpty(), request.url.toString())
}

suspend fun <T> Observable<T>.awaitSingle(): T = suspendCancellableCoroutine { cont ->
    val sub = single().subscribe(
        { value -> if (cont.isActive) cont.resume(value) },
        { error -> if (cont.isActive) cont.resumeWithException(error) },
    )
    cont.invokeOnCancellation { sub.unsubscribe() }
}
