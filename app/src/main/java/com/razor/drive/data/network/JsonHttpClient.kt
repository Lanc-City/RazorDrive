package com.razor.drive.data.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Small HTTP helper shared by the place search and routing services. */
class JsonHttpClient(
    private val client: OkHttpClient,
    @Suppress("unused") private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Performs a GET request for [url] with extra [headers] and returns the response body. When
     * [timeoutMillis] is set, the whole call fails after that many milliseconds. The HTTP call is
     * cancelled when the caller is cancelled. Throws [IOException] on failure or timeout without
     * writing request headers to the message.
     */
    suspend fun get(
        url: HttpUrl,
        headers: Map<String, String> = emptyMap(),
        timeoutMillis: Long? = null,
    ): String {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return awaitBody(client.newCall(request), url, timeoutMillis)
    }

    /**
     * Performs a POST request with [jsonBody], sent as [contentType], and extra [headers] for [url]
     * and returns the response body. The HTTP call is cancelled when the caller is cancelled, so a
     * timed-out or abandoned request does not keep the caller waiting for the socket timeout.
     * Throws [IOException] on failure without writing request headers to the message.
     */
    suspend fun post(
        url: HttpUrl,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        contentType: String = JSON_CONTENT_TYPE,
    ): String {
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(contentType.toMediaType()))
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return awaitBody(client.newCall(request), url)
    }

    /** Runs [call] off the caller thread and returns its body; cancelling the caller cancels [call]. */
    private suspend fun awaitBody(call: Call, url: HttpUrl, timeoutMillis: Long? = null): String {
        if (timeoutMillis != null) call.timeout().timeout(timeoutMillis, TimeUnit.MILLISECONDS)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val body = try {
                        response.use { reply ->
                            if (!reply.isSuccessful) {
                                throw IOException("HTTP ${reply.code} from ${url.host}")
                            }
                            reply.body?.string() ?: throw IOException("Empty response from ${url.host}")
                        }
                    } catch (error: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                        return
                    }
                    if (continuation.isActive) continuation.resume(body)
                }
            })
        }
    }

    companion object {
        private const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"

        /** Content type for form-encoded POST bodies such as Overpass queries. */
        const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded; charset=utf-8"

        /** Identifies RazorDrive to the public OpenStreetMap services. */
        const val USER_AGENT = "RazorDrive/0.4.0 (Android; com.razor.drive)"

        fun createClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(16, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val original = chain.request()
                // Keep a per-request User-Agent when a service needs one, such as Google Maps.
                if (original.header("User-Agent") != null) {
                    chain.proceed(original)
                } else {
                    chain.proceed(original.newBuilder().header("User-Agent", USER_AGENT).build())
                }
            }
            .build()
    }
}
