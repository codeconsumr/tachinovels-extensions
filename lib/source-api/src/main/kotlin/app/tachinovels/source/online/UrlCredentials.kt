package app.tachinovels.source.online

import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Lets a URL carry its own login, as in https://user:pass@calibre.local/opds. OkHttp ignores the
 * user info part, so this moves it into a Basic Authorization header. Self-hosted OPDS servers
 * (Calibre, Kavita, Komga) use this, and downloads from them go through the same client.
 */
object UrlCredentials : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        if (url.username.isEmpty() || request.header("Authorization") != null) return chain.proceed(request)
        return chain.proceed(
            request.newBuilder()
                .url(url.newBuilder().username("").password("").build())
                .header("Authorization", Credentials.basic(url.username, url.password))
                .build(),
        )
    }
}
