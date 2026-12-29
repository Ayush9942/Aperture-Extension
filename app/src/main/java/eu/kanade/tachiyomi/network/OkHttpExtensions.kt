package eu.kanade.tachiyomi.network

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rx.Observable
import rx.Producer
import rx.Subscription
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val jsonMime = "application/json; charset=utf-8".toMediaType()

fun Call.asObservable(): Observable<Response> = Observable.unsafeCreate { subscriber ->
    val call = clone()
    val arbiter = object : AtomicBoolean(), Producer, Subscription {
        override fun request(n: Long) {
            if (n == 0L || !compareAndSet(false, true)) return
            try {
                val response = call.execute()
                if (!subscriber.isUnsubscribed) {
                    subscriber.onNext(response)
                    subscriber.onCompleted()
                }
            } catch (e: Exception) {
                if (!subscriber.isUnsubscribed) {
                    subscriber.onError(e)
                }
            }
        }

        override fun unsubscribe() {
            call.cancel()
        }

        override fun isUnsubscribed(): Boolean = call.isCanceled()
    }
    subscriber.add(arbiter)
    subscriber.setProducer(arbiter)
}

fun Call.asObservableSuccess(): Observable<Response> = asObservable().doOnNext { response ->
    if (!response.isSuccessful) {
        val code = response.code
        response.close()
        throw HttpException(code)
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response)
            } else {
                response.close()
            }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isCancelled) return
            continuation.resumeWithException(e)
        }
    })
    continuation.invokeOnCancellation {
        runCatching { cancel() }
    }
}

suspend fun Call.awaitSuccess(): Response {
    val response = await()
    if (!response.isSuccessful) {
        val code = response.code
        response.close()
        throw HttpException(code)
    }
    return response
}

fun OkHttpClient.newCachelessCallWithProgress(request: Request, listener: ProgressListener): Call {
    val progressClient = newBuilder()
        .cache(null)
        .addNetworkInterceptor { chain ->
            val originalResponse = chain.proceed(chain.request())
            val body = originalResponse.body ?: return@addNetworkInterceptor originalResponse
            originalResponse.newBuilder()
                .body(ProgressResponseBody(body, listener))
                .build()
        }
        .build()
    return progressClient.newCall(request)
}

@OptIn(ExperimentalSerializationApi::class)
fun <T> Json.decodeFromJsonResponse(
    deserializer: DeserializationStrategy<T>,
    response: Response,
): T = response.body!!.source().use { source ->
    decodeFromBufferedSource(deserializer, source)
}

inline fun <reified T> Response.parseAs(json: Json = Json { ignoreUnknownKeys = true }): T =
    json.decodeFromJsonResponse(json.serializersModule.serializer(), this)

class HttpException(val code: Int) : IllegalStateException("HTTP error $code")
