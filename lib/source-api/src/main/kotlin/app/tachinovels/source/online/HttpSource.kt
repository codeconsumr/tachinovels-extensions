package app.tachinovels.source.online

import app.tachinovels.source.CatalogueSource
import app.tachinovels.source.HasWebUrl
import app.tachinovels.source.model.SWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Base class for sources that talk HTTP. Mirrors Mihon's HttpSource. */
abstract class HttpSource : CatalogueSource, HasWebUrl {
    abstract val baseUrl: String
    open val versionId: Int = 1

    /** Same id scheme as Mihon: first 8 bytes of md5("name/lang/version"). */
    override val id: Long by lazy {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
    }

    open val client: OkHttpClient get() = network.client

    protected open fun headersBuilder(): Headers.Builder =
        Headers.Builder().add("User-Agent", network.userAgent)

    val headers: Headers by lazy { headersBuilder().build() }

    protected fun GET(url: String, headers: Headers = this.headers): Request =
        Request.Builder().url(url).headers(headers).build()

    protected suspend fun fetch(request: Request): Response = withContext(Dispatchers.IO) {
        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            response.close()
            throw IOException("HTTP ${response.code} for ${request.url}")
        }
        response
    }

    /** Reads the body on the IO pool too: callers may be on the main thread. */
    protected suspend fun fetchString(url: String): String = withContext(Dispatchers.IO) { fetch(GET(url)).use { it.body!!.string() } }

    override fun getWorkUrl(work: SWork): String =
        if (work.url.startsWith("http")) work.url else baseUrl + work.url

    companion object {
        /** The host app swaps this in at startup so sources share one client and cache. */
        @Volatile
        var network: NetworkConfig = NetworkConfig()
    }
}

class NetworkConfig(
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
    val userAgent: String = "TachiNovels/0.1 (personal reader)",
)

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
