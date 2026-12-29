package tachiyomi.core.util.lang

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import rx.Observable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun <T> Observable<T>.awaitSingle(): T = suspendCancellableCoroutine { cont ->
    val sub = single().subscribe(
        { value -> if (cont.isActive) cont.resume(value) },
        { error -> if (cont.isActive) cont.resumeWithException(error) },
    )
    cont.invokeOnCancellation { sub.unsubscribe() }
}

suspend fun <T> withIOContext(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

suspend fun <T> withUIContext(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }
