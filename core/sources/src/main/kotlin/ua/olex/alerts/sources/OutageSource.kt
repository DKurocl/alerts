package ua.olex.alerts.sources

import ua.olex.alerts.model.ScheduleDay
import ua.olex.alerts.model.ScheduleFormatException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

interface OutageSource {
    fun schedule(today: LocalDate): List<ScheduleDay>
}

class HoeOutageSource : OutageSource {
    private val http = SourceHttp()

    override fun schedule(today: LocalDate): List<ScheduleDay> {
        val current = runCatching { HoeScheduleParser.parseAll(http.get(CURRENT).body) }
        val published = current.getOrNull()
        val requested = listOf(today, today.plusDays(1))
        val result = mutableMapOf<LocalDate, ScheduleDay>()
        published?.filter { it.date in requested }?.forEach { result[it.date] = it }

        val news = runCatching { http.get(NEWS).body }.getOrElse { error ->
            if (published == null) throw error
            return result.values.toList()
        }
        val links = newsLinks(news)
        for (date in requested.filterNot(result::containsKey)) {
            val namedDate = date.format(dayLabel)
            val article = links.firstNotNullOfOrNull { link ->
                val title = link.first.lowercase(ukrainian)
                val matches = title.startsWith("прогноз гпв на $namedDate") &&
                    !title.removePrefix("прогноз гпв на $namedDate").startsWithDigit()
                if (matches) trustedArticle(link.second) else null
            } ?: continue
            val candidate = runCatching {
                HoeScheduleParser.parse(http.get(article).body).also {
                    if (it.date != date) throw ScheduleFormatException("Forecast has a different effective date.")
                }
            }.getOrElse { error ->
                if (date == today && published == null) throw error
                continue
            }
            result[date] = candidate
        }
        if (result.isEmpty()) current.getOrThrow()
        return result.values.sortedBy(ScheduleDay::date)
    }

    private fun String.startsWithDigit(): Boolean = firstOrNull()?.isDigit() == true

    private fun trustedArticle(value: String): String? {
        val url = runCatching { java.net.URI(value) }.getOrNull() ?: return null
        return value.takeIf {
            url.scheme == "https" && url.port in setOf(-1, 443) && url.rawUserInfo == null &&
                url.host in setOf("hoe.com.ua", "www.hoe.com.ua") &&
                url.rawPath.matches(Regex("/post/[a-z0-9-]+\\.html"))
        }
    }

    internal companion object {
        /** Every link of the news page: its text and the address it leads to. */
        internal fun newsLinks(html: String): List<Pair<String, String>> =
            Html.parse(html).select { it.tag == "a" && it.hasAttr("href") }.map { it.text() to absoluteUrl(NEWS, it.attr("href")) }

        const val CURRENT = "https://hoe.com.ua/page/pogodinni-vidkljuchennja"
        const val NEWS = "https://hoe.com.ua/post/novini-kompaniji"
        val ukrainian: Locale = Locale.forLanguageTag("uk-UA")
        val dayLabel: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", ukrainian)
    }
}
