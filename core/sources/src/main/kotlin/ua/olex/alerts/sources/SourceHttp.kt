package ua.olex.alerts.sources

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class SourceResponse(val body: String, val lastModified: String?, val notModified: Boolean)

class SourceHttpException(val status: Int, val retryAfterSeconds: Long?) : IOException("Source returned HTTP $status.")

internal class SourceHttp {
    fun get(url: String, authorization: String? = null, lastModified: String? = null, ajax: Boolean = false): SourceResponse {
        val request = Request.Builder().url(url).get().apply {
            authorization?.let { header("Authorization", it) }
            lastModified?.let { header("If-Modified-Since", it) }
            if (ajax) header("X-Requested-With", "XMLHttpRequest")
        }.build()
        return send(request, lastModified)
    }

    /** A form post the way the operator's own page sends it. */
    fun postForm(url: String, fields: Map<String, String>): SourceResponse {
        val body = okhttp3.FormBody.Builder().apply { fields.forEach { (key, value) -> add(key, value) } }.build()
        return send(Request.Builder().url(url).post(body).header("X-Requested-With", "XMLHttpRequest").build(), null)
    }

    private fun send(request: Request, lastModified: String?): SourceResponse {
        client.newCall(request).execute().use { response ->
            if (response.code == 304) return SourceResponse("", lastModified, notModified = true)
            if (!response.isSuccessful) {
                throw SourceHttpException(response.code, response.header("Retry-After")?.toLongOrNull())
            }
            val source = response.body?.source() ?: throw IOException("Empty response body.")
            if (source.request(MAX_BYTES + 1)) throw IOException("Response exceeds the source size limit.")
            return SourceResponse(source.readUtf8(), response.header("Last-Modified"), notModified = false)
        }
    }

    private companion object {
        const val MAX_BYTES = 2_000_000L
        val client: OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
