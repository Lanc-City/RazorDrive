package com.razor.drive.data.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Small HTTP helper shared by the place search and routing services. */
class JsonHttpClient(
    private val client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Performs a GET request for [url] with extra [headers] and returns the response body. When
     * [timeoutMillis] is set, the whole call fails after that many milliseconds. Throws
     * [IOException] on failure or timeout without writing request headers to the message.
     */
    suspend fun get(
        url: HttpUrl,
        headers: Map<String, String> = emptyMap(),
        timeoutMillis: Long? = null,
    ): String = withContext(ioDispatcher) {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        val call = client.newCall(request)
        if (timeoutMillis != null) call.timeout().timeout(timeoutMillis, TimeUnit.MILLISECONDS)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} from ${url.host}")
            }
            response.body?.string() ?: throw IOException("Empty response from ${url.host}")
        }
    }

    /**
     * Performs a POST request with [jsonBody], sent as [contentType], and extra [headers] for [url]
     * and returns the response body. Throws [IOException] on failure without writing request
     * headers to the message.
     */
    suspend fun post(
        url: HttpUrl,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        contentType: String = JSON_CONTENT_TYPE,
    ): String =
        withContext(ioDispatcher) {
            val request = Request.Builder()
                .url(url)
                .post(jsonBody.toRequestBody(contentType.toMediaType()))
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} from ${url.host}")
                }
                response.body?.string() ?: throw IOException("Empty response from ${url.host}")
            }
        }

    companion object {
        private const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"

        /** Content type for form-encoded POST bodies such as Overpass queries. */
        const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded; charset=utf-8"

        /** Identifies RazorDrive to the public OpenStreetMap services. */
        const val USER_AGENT = "RazorDrive/0.2.0 (Android; com.razor.drive)"

        fun createClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(16, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .build()
                chain.proceed(request)
            }
            .build()
    }
}
