package ua.olex.alerts.sources

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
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
        val current = runCatching { HoeScheduleParser.parse(http.get(CURRENT).body) }
        val published = current.getOrNull()
        val requested = listOf(today, today.plusDays(1))
        val result = mutableMapOf<LocalDate, ScheduleDay>()
        if (published != null && published.date in requested) result[published.date] = published

        val news = runCatching { http.get(NEWS).body }.getOrElse { error ->
            if (published == null) throw error
            return result.values.toList()
        }
        val links = Jsoup.parse(news, NEWS).select("a[href]")
        for (date in requested.filterNot(result::containsKey)) {
            val namedDate = date.format(dayLabel)
            val article = links.firstNotNullOfOrNull { link ->
                val title = link.text().lowercase(ukrainian)
                val matches = title.startsWith("прогноз гпв на $namedDate") &&
                    !title.removePrefix("прогноз гпв на $namedDate").startsWithDigit()
                if (matches) trustedArticle(link.absUrl("href")) else null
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
        val url = value.toHttpUrlOrNull() ?: return null
        return url.toString().takeIf {
            url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
                url.host in setOf("hoe.com.ua", "www.hoe.com.ua") &&
                url.encodedPath.matches(Regex("/post/[a-z0-9-]+\\.html"))
        }
    }

    private companion object {
        const val CURRENT = "https://hoe.com.ua/page/pogodinni-vidkljuchennja"
        const val NEWS = "https://hoe.com.ua/post/novini-kompaniji"
        val ukrainian: Locale = Locale.forLanguageTag("uk-UA")
        val dayLabel: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", ukrainian)
    }
}
