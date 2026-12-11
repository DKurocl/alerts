package ua.olex.alerts.sources

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

internal data class SourceResponse(val body: String, val lastModified: String?, val notModified: Boolean)

class SourceHttpException(val status: Int, val retryAfterSeconds: Long?) : IOException("Source returned HTTP $status.")

/**
 * One request to a public source over the platform's own HTTP stack: no redirects followed, 8 seconds for the whole call
 * (a watchdog drops the connection, as a call timeout does), at most 2 MB of body, gzip asked for and unpacked here so the
 * phone and the relay's JVM behave alike.
 */
internal class SourceHttp {
    fun get(url: String, authorization: String? = null, lastModified: String? = null, ajax: Boolean = false): SourceResponse =
        send(url, null, buildMap {
            authorization?.let { put("Authorization", it) }
            lastModified?.let { put("If-Modified-Since", it) }
            if (ajax) put("X-Requested-With", "XMLHttpRequest")
        }, lastModified)

    /** A form post the way the operator's own page sends it. */
    fun postForm(url: String, fields: Map<String, String>): SourceResponse =
        send(url, fields.entries.joinToString("&") { (key, value) -> encode(key) + "=" + encode(value) }.toByteArray(),
            mapOf("X-Requested-With" to "XMLHttpRequest", "Content-Type" to "application/x-www-form-urlencoded"), null)

    private fun send(url: String, form: ByteArray?, headers: Map<String, String>, lastModified: String?): SourceResponse {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        val timedOut = AtomicBoolean(false)
        val watchdog = timer.schedule({ timedOut.set(true); connection.disconnect() }, CALL_MILLIS, TimeUnit.MILLISECONDS)
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = CALL_MILLIS.toInt()
            connection.readTimeout = CALL_MILLIS.toInt()
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "*/*")
            connection.setRequestProperty("Accept-Encoding", "gzip")
            headers.forEach(connection::setRequestProperty)
            if (form != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(form.size)
                connection.outputStream.use { it.write(form) }
            }
            val status = connection.responseCode
            if (status == 304) {
                runCatching { connection.inputStream.close() }
                return SourceResponse("", lastModified, notModified = true)
            }
            if (status !in 200..299) {
                connection.errorStream?.close()
                throw SourceHttpException(status, connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
            }
            val raw = connection.inputStream
            val body = (if (connection.contentEncoding.equals("gzip", ignoreCase = true)) GZIPInputStream(raw) else raw).use(::readLimited)
            return SourceResponse(String(body, Charsets.UTF_8), connection.getHeaderField("Last-Modified"), notModified = false)
        } catch (error: IOException) {
            if (timedOut.get()) throw SocketTimeoutException("The source took longer than ${CALL_MILLIS / 1000} s.").apply { initCause(error) }
            connection.disconnect()
            throw error
        } finally {
            watchdog.cancel(false)
        }
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return out.toByteArray()
            if (out.size() + count > MAX_BYTES) throw IOException("Response exceeds the source size limit.")
            out.write(buffer, 0, count)
        }
    }

    internal companion object {
        const val MAX_BYTES = 2_000_000
        const val CALL_MILLIS = 8_000L
        /** The client name these sources have always seen from the app and the relay. */
        const val USER_AGENT = "okhttp/4.12.0"
        private val timer = Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "source-http-timeout").apply { isDaemon = true } }

        /** A path segment or query value, spaces as %20. */
        fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
    }
}
