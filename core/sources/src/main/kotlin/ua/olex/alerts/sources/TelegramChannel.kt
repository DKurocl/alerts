package ua.olex.alerts.sources

import org.jsoup.Jsoup
import java.time.Instant
import java.time.format.DateTimeParseException

data class TgPost(val id: String, val at: Instant, val text: String)

/**
 * The latest posts of a public channel, read from its public web preview (t.me/s/<name>): no account, no login, nothing sent
 * about the reader. Only channels of institutions are read: Ukrenergo for the grid and the Air Force for aerial threats.
 */
class TelegramChannel(private val name: String) {
    private val http = SourceHttp()
    fun latest(): List<TgPost> = TelegramParser.parse(http.get("https://t.me/s/$name").body)
}

object TelegramParser {
    fun parse(html: String): List<TgPost> {
        val document = Jsoup.parse(html)
        val posts = document.select("div.tgme_widget_message").mapNotNull { message ->
            val id = message.attr("data-post").ifEmpty { return@mapNotNull null }
            val stamp = message.selectFirst("time[datetime]")?.attr("datetime") ?: return@mapNotNull null
            val at = try { java.time.OffsetDateTime.parse(stamp).toInstant() } catch (_: DateTimeParseException) { return@mapNotNull null }
            val body = message.selectFirst(".tgme_widget_message_text") ?: return@mapNotNull null
            val copy = body.clone()
            copy.select("br").forEach { it.before("\n"); it.remove() }
            val text = copy.wholeText().lineSequence().map(String::trim).joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
            if (text.isEmpty()) null else TgPost(id, at, text)
        }
        if (posts.isEmpty() && !html.contains("tgme_widget_message")) throw SourceFormatException("The channel preview has no posts.")
        return posts
    }
}
