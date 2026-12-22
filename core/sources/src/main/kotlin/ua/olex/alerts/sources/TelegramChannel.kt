package ua.olex.alerts.sources

import java.time.Instant
import java.time.format.DateTimeParseException

data class TgPost(val id: String, val at: Instant, val text: String)

/**
 * The latest posts of a public channel, read from its public web preview (t.me/s/<name>): no account, no login, nothing sent
 * about the reader. The phone reads Ukrenergo for the grid and the Air Force for aerial threats; the relay reads the monitoring channels
 * of monitor-channels.txt.
 */
class TelegramChannel(private val name: String) {
    private val http = SourceHttp()
    fun latest(): List<TgPost> = TelegramParser.parse(http.get("https://t.me/s/$name").body)

    /** Only the posts after the one numbered [after] (a fifth of the page when nothing is new), or the latest page when [after] is null. */
    fun since(after: Long?): List<TgPost> {
        val page = http.get("https://t.me/s/$name" + (after?.let { "?after=$it" } ?: "")).body
        return if (after != null && !page.contains("tgme_widget_message ")) emptyList() else TelegramParser.parse(page)
    }

    /** The page of posts before the one numbered [before]: the public preview's own paging, for the relay's offline tests. */
    fun before(before: Long): List<TgPost> {
        val page = http.get("https://t.me/s/$name?before=$before").body
        return if (!page.contains("tgme_widget_message ")) emptyList() else TelegramParser.parse(page)
    }
}

object TelegramParser {
    fun parse(html: String): List<TgPost> {
        val document = Html.parse(html)
        val posts = document.select { it.tag == "div" && it.hasClass("tgme_widget_message") }.mapNotNull { message ->
            val id = message.attr("data-post").ifEmpty { return@mapNotNull null }
            val stamp = message.first { it.tag == "time" && it.hasAttr("datetime") }?.attr("datetime") ?: return@mapNotNull null
            val at = try { java.time.OffsetDateTime.parse(stamp).toInstant() } catch (_: DateTimeParseException) { return@mapNotNull null }
            val body = message.first { it.hasClass("tgme_widget_message_text") } ?: return@mapNotNull null
            val text = body.wholeText().lineSequence().map(String::trim).joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
            if (text.isEmpty()) null else TgPost(id, at, text)
        }
        if (posts.isEmpty() && !html.contains("tgme_widget_message")) throw SourceFormatException("The channel preview has no posts.")
        return posts
    }
}
