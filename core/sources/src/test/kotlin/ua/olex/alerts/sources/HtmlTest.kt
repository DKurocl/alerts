package ua.olex.alerts.sources

import java.io.File
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Html.kt against jsoup, which the sources used before: every fixture page must give the same posts, schedule lines,
 * links and cell texts. HTML_CORPUS=<folder of saved t.me/s pages> runs the Telegram check over a whole corpus too.
 */
class HtmlTest {
    private val pages = File("../../testdata").walk().filter { it.extension == "html" }.sortedBy { it.path }.toList()

    @Test fun readsEveryTelegramFixtureAsJsoupDid() {
        val telegram = pages.filter { "telegram" in it.path }
        assertTrue(telegram.size >= 2)
        for (page in telegram) samePosts(page)
    }

    @Test fun aPageNestedDeeperThanAnyRealOneStillReads() {
        val deep = "<div>".repeat(100_000) + "deep text" + "</div>".repeat(100_000)
        val root = Html.parse(deep)
        assertEquals("deep text", root.text())
        assertEquals("deep text", root.wholeText())
    }

    @Test fun readsTheSavedChannelCorpusAsJsoupDid() {
        val folder = System.getenv("HTML_CORPUS")?.let(::File) ?: return
        val corpus = folder.walk().filter { it.extension == "html" }.toList()
        var posts = 0
        for (page in corpus) posts += samePosts(page)
        println("HTML corpus: ${corpus.size} pages, $posts posts, all equal to jsoup")
    }

    @Test fun readsEveryScheduleFixtureAsJsoupDid() {
        for (page in pages.filter { "hoe" in it.path }) {
            val html = page.readText()
            val expected = runCatching { jsoupGroups(html) }
            val actual = runCatching { HoeScheduleParser.lineGroups(html) }
            assertEquals(page.name, expected.getOrNull(), actual.getOrNull())
            assertEquals(page.name, expected.isFailure, actual.isFailure)
        }
    }

    @Test fun readsLinksAndCellsOfEveryFixtureAsJsoupDid() {
        for (page in pages) {
            val html = page.readText()
            val document = Jsoup.parse(html, NEWS)
            val expectedLinks = document.select("a[href]").map { it.text() to it.absUrl("href") }
            assertEquals(page.name, expectedLinks, HoeOutageSource.newsLinks(html))
            val ours = Html.parse(html)
            for (tag in listOf("a", "p", "td", "th", "li", "b", "h1", "h2", "h3", "span", "time")) {
                assertEquals("${page.name} <$tag>", document.select(tag).map { it.text() }, ours.select { it.tag == tag }.map { it.text() })
            }
            assertEquals(page.name, document.body().ownText(), ours.first { it.tag == "body" }?.ownText() ?: "")
        }
    }

    @Test fun decodesReferencesAndRecoversShortcutsAsBrowsersDo() {
        val html = """<p>a &amp; b &lt;c&gt; &#x41;&#66; &nbsp;x &copy 2026 &unknown; &#0;<p>second<ul><li>one<li>two</ul>""" +
            """<table><tr><td>1<td>2<tr><th>3</table><a href="/post/x.html?a=1&copy=2">link</a><script>if (a < b) x()</script>"""
        val jsoup = Jsoup.parse(html, NEWS)
        val ours = Html.parse(html)
        for (tag in listOf("p", "li", "td", "th", "a", "tr")) {
            assertEquals(tag, jsoup.select(tag).map { it.text() }, ours.select { it.tag == tag }.map { it.text() })
        }
        assertEquals(jsoup.select("a").attr("href"), ours.first { it.tag == "a" }!!.attr("href"))
        assertEquals(jsoup.body().text(), ours.first { it.tag == "body" }?.text() ?: ours.text())
    }

    @Test fun readsTheCharsetASavedPageNames() {
        val page = "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1251\"></head><body><b>Дисципліна: Мережі</b></body></html>"
        val bytes = page.toByteArray(charset("windows-1251"))
        assertEquals(Jsoup.parse(bytes.inputStream(), null, "").text(), Html.parse(bytes).text())
        assertEquals("Дисципліна: Мережі", Html.parse(bytes).text())
    }

    private fun samePosts(page: File): Int {
        val html = page.readText()
        val expected = runCatching { jsoupPosts(html) }
        val actual = runCatching { TelegramParser.parse(html) }
        assertEquals(page.path, expected.isFailure, actual.isFailure)
        assertEquals(page.path, expected.getOrNull(), actual.getOrNull())
        return actual.getOrNull()?.size ?: 0
    }

    /** TelegramParser as it was written on jsoup. */
    private fun jsoupPosts(html: String): List<TgPost> {
        val posts = Jsoup.parse(html).select("div.tgme_widget_message").mapNotNull { message ->
            val id = message.attr("data-post").ifEmpty { return@mapNotNull null }
            val stamp = message.selectFirst("time[datetime]")?.attr("datetime") ?: return@mapNotNull null
            val at = try { java.time.OffsetDateTime.parse(stamp).toInstant() } catch (_: java.time.format.DateTimeParseException) { return@mapNotNull null }
            val body = message.selectFirst(".tgme_widget_message_text") ?: return@mapNotNull null
            val copy = body.clone()
            copy.select("br").forEach { it.before("\n"); it.remove() }
            val text = copy.wholeText().lineSequence().map(String::trim).joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
            if (text.isEmpty()) null else TgPost(id, at, text)
        }
        if (posts.isEmpty() && !html.contains("tgme_widget_message")) throw SourceFormatException("The channel preview has no posts.")
        return posts
    }

    /** HoeScheduleParser's line groups as they were written on jsoup. */
    private fun jsoupGroups(html: String): List<List<String>> {
        val content = Jsoup.parse(html).selectFirst(".content-main .post") ?: throw IllegalStateException("Missing schedule article.")
        val groups = mutableListOf<MutableList<String>>(mutableListOf())
        for (element in content.children()) {
            if (element.tagName() == "hr") groups.add(mutableListOf()) else if (element.tagName() == "p") {
                val copy = element.clone()
                copy.getElementsByTag("br").forEach { it.before("\n"); it.remove() }
                groups.last().addAll(copy.wholeText().lineSequence().map(String::trim).filter(String::isNotEmpty).toList())
            }
        }
        return groups
    }

    private companion object { const val NEWS = "https://hoe.com.ua/post/novini-kompaniji" }
}
