package ua.olex.alerts.sources

import java.nio.charset.Charset

/**
 * A small HTML reader for the pages the app and the relay read: Telegram's channel preview, the grid operator's schedule
 * and news, an offline grade journal. It builds a plain tree the way browsers recover the usual shortcuts (open paragraphs,
 * list items and table cells, void tags, raw script text) and nothing more: no scripts run, nothing is fetched.
 * HtmlTest checks it against jsoup, which it replaced, on every page in testdata.
 */
internal sealed class HtmlNode {
    var parent: HtmlElement? = null
}

internal class HtmlText(val text: String, /** Script and style source: no part of the visible text. */ val data: Boolean) : HtmlNode()

internal class HtmlElement(val tag: String, private val attributes: Map<String, String>) : HtmlNode() {
    val nodes = ArrayList<HtmlNode>()
    val children: List<HtmlElement> get() = nodes.filterIsInstance<HtmlElement>()

    fun attr(name: String): String = attributes[name] ?: ""
    fun hasAttr(name: String): Boolean = name in attributes
    fun hasClass(name: String): Boolean = attr("class").split(' ', '\t', '\n', '\r', '\u000c').any { it.equals(name, ignoreCase = true) }

    /** This element and everything inside it, in document order. */
    fun all(): Sequence<HtmlElement> = sequence {
        val stack = ArrayDeque<HtmlElement>().apply { add(this@HtmlElement) }
        while (stack.isNotEmpty()) {
            val element = stack.removeLast()
            yield(element)
            for (i in element.nodes.indices.reversed()) (element.nodes[i] as? HtmlElement)?.let(stack::add)
        }
    }

    fun select(match: (HtmlElement) -> Boolean): List<HtmlElement> = all().filter(match).toList()
    fun first(match: (HtmlElement) -> Boolean): HtmlElement? = all().firstOrNull(match)
    fun closest(tag: String): HtmlElement? = generateSequence(this) { it.parent }.firstOrNull { it.tag == tag }

    /** The text as written, every line break kept; a <br> is a line break. */
    fun wholeText(): String = StringBuilder().also { out ->
        fun walk(node: HtmlNode) {
            when (node) {
                is HtmlText -> if (!node.data) out.append(node.text)
                is HtmlElement -> if (node.tag == "br") out.append('\n') else node.nodes.forEach(::walk)
            }
        }
        nodes.forEach(::walk)
    }.toString()

    /** The text as a reader sees it: runs of white space are one space, blocks and <br> are set apart, ends trimmed. */
    fun text(): String {
        val out = StringBuilder()
        fun walk(node: HtmlNode) {
            when (node) {
                is HtmlText -> if (!node.data) {
                    if (node.parent?.let { p -> generateSequence(p) { it.parent }.any { it.tag == "pre" } } == true) out.append(node.text)
                    else appendNormalised(out, node.text)
                }
                is HtmlElement -> {
                    if (out.isNotEmpty() && (node.tag in BLOCK || node.tag == "br") && out.last() != ' ') out.append(' ')
                    node.nodes.forEach(::walk)
                    if (node.tag in BLOCK && out.isNotEmpty() && out.last() != ' ') {
                        val parent = node.parent
                        val next = parent?.nodes?.getOrNull(parent.nodes.indexOf(node) + 1)
                        if (next is HtmlText || next is HtmlElement && next.tag !in BLOCK) out.append(' ')
                    }
                }
            }
        }
        nodes.forEach(::walk)
        return out.toString().trim()
    }

    /** Only the text directly inside this element, read as [text] reads it. */
    fun ownText(): String {
        val out = StringBuilder()
        for (node in nodes) when {
            node is HtmlText && !node.data -> appendNormalised(out, node.text)
            node is HtmlElement && node.tag == "br" && out.isNotEmpty() && out.last() != ' ' -> out.append(' ')
        }
        return out.toString().trim()
    }

    private fun appendNormalised(out: StringBuilder, text: String) {
        var space = out.isEmpty() || out.last() == ' '
        for (c in text) {
            // A no-break space reads as a space too.
            if (c.isHtmlSpace() || c == '\u00a0') {
                if (!space) { out.append(' '); space = true }
            } else if (c != '\u200b' && c != '\u00ad') {
                out.append(c); space = false
            }
        }
    }

    private companion object {
        val BLOCK = setOf(
            "html", "head", "body", "frameset", "script", "noscript", "style", "meta", "link", "title", "frame", "noframes",
            "section", "nav", "aside", "hgroup", "header", "footer", "p", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "pre",
            "div", "blockquote", "hr", "address", "figure", "figcaption", "form", "fieldset", "ins", "del", "dl", "dt", "dd",
            "li", "table", "caption", "thead", "tfoot", "tbody", "colgroup", "col", "tr", "th", "td", "video", "audio", "canvas",
            "details", "menu", "plaintext", "template", "article", "main", "svg", "math", "center", "dir", "applet", "marquee",
            "listing",
        )
    }
}

internal fun Char.isHtmlSpace() = this == ' ' || this == '\t' || this == '\n' || this == '\r' || this == '\u000c'

/** [href] read against the page it came from, or "" when it is no address. */
@Suppress("DEPRECATION") // java.net.URL resolves an empty or "#..." link the way browsers do; URI.resolve does not.
internal fun absoluteUrl(base: String, href: String): String = runCatching {
    val link = href.filter { it >= ' ' }.trim()
    val root = java.net.URL(base)
    runCatching { java.net.URL(root, if (link.startsWith("?")) root.path + link else link).toExternalForm() }
        // A scheme the platform has no handler for (tel:, mailto: on a JVM) is already absolute.
        .getOrElse { if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(link)) link else throw it }
}.getOrDefault("")

internal object Html {
    fun parse(html: String): HtmlElement = Builder(html).build()

    /** Bytes of a saved page in the charset its byte order mark or its <meta> names, else UTF-8. */
    fun parse(bytes: ByteArray): HtmlElement {
        val bom = when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
            else -> null
        }
        if (bom != null) return parse(String(bytes, bom.second, bytes.size - bom.second, bom.first))
        val head = String(bytes, 0, minOf(bytes.size, 5000), Charsets.ISO_8859_1)
        val named = META_CHARSET.find(head)?.groupValues?.get(1)
            ?.let { runCatching { Charset.forName(it.trim()) }.getOrNull() }
        return parse(String(bytes, named ?: Charsets.UTF_8))
    }

    private val META_CHARSET = Regex("""<meta[^>]*?charset\s*=\s*["']?\s*([A-Za-z0-9_.:-]+)""", RegexOption.IGNORE_CASE)

    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "keygen", "link", "meta", "param", "source", "track", "wbr")
    private val RAW = setOf("script", "style", "xmp", "iframe", "noembed", "noframes")
    private val ESCAPABLE_RAW = setOf("textarea", "title")
    /** Opening one of these ends an open paragraph. */
    private val CLOSES_P = setOf(
        "address", "article", "aside", "blockquote", "center", "details", "dialog", "dir", "div", "dl", "fieldset", "figcaption",
        "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "li", "main", "menu", "nav", "ol",
        "p", "pre", "section", "summary", "table", "ul", "dd", "dt", "listing", "plaintext",
    )
    /** Elements that keep an open paragraph or list item from reaching out of them. */
    private val SCOPE = setOf("html", "table", "td", "th", "caption", "marquee", "object", "applet", "template", "svg", "math", "button")

    /** Far beyond the 30 or so levels of the pages read here. */
    const val MAX_DEPTH = 256

    private class Builder(private val s: String) {
        private val root = HtmlElement("#root", emptyMap())
        private val stack = ArrayList<HtmlElement>().apply { add(root) }
        private var i = 0
        private val text = StringBuilder()

        fun build(): HtmlElement {
            while (i < s.length) {
                val lt = s.indexOf('<', i)
                if (lt < 0) { text.append(s, i, s.length); break }
                text.append(s, i, lt)
                i = lt
                if (!tag()) { text.append('<'); i++ }
            }
            flush()
            return root
        }

        private fun current() = stack.last()

        private fun flush() {
            if (text.isEmpty()) return
            append(HtmlText(decode(text.toString()), data = false))
            text.setLength(0)
        }

        private fun append(node: HtmlNode) {
            val parent = current()
            val last = parent.nodes.lastOrNull()
            if (node is HtmlText && last is HtmlText && last.data == node.data) {
                parent.nodes[parent.nodes.size - 1] = HtmlText(last.text + node.text, node.data).also { it.parent = parent }
            } else {
                node.parent = parent
                parent.nodes += node
            }
        }

        /** Reads a tag, comment or declaration at [i]; false when the '<' is only text. */
        private fun tag(): Boolean {
            if (s.startsWith("<!--", i)) {
                flush()
                val end = s.indexOf("-->", i + 4)
                i = if (end < 0) s.length else end + 3
                return true
            }
            val next = s.getOrNull(i + 1) ?: return false
            if (next == '!' || next == '?') {
                flush()
                val end = s.indexOf('>', i)
                i = if (end < 0) s.length else end + 1
                return true
            }
            val closing = next == '/'
            val start = if (closing) i + 2 else i + 1
            if (s.getOrNull(start)?.isLetter() != true) return false
            var p = start
            while (p < s.length && !s[p].isHtmlSpace() && s[p] != '/' && s[p] != '>') p++
            val name = s.substring(start, p).lowercase()
            val attributes = LinkedHashMap<String, String>()
            var selfClosing = false
            while (p < s.length) {
                while (p < s.length && (s[p].isHtmlSpace() || s[p] == '/')) { if (s[p] == '/') selfClosing = true; p++ }
                if (p >= s.length) break
                if (s[p] == '>') { p++; break }
                selfClosing = false
                val keyStart = p
                while (p < s.length && !s[p].isHtmlSpace() && s[p] != '/' && s[p] != '>' && s[p] != '=') p++
                if (p == keyStart) p++  // a stray character such as a lone quote
                val key = s.substring(keyStart, p).lowercase()
                while (p < s.length && s[p].isHtmlSpace()) p++
                var value = ""
                if (p < s.length && s[p] == '=') {
                    p++
                    while (p < s.length && s[p].isHtmlSpace()) p++
                    if (p < s.length && (s[p] == '"' || s[p] == '\'')) {
                        val quote = s[p]
                        val end = s.indexOf(quote, p + 1).let { if (it < 0) s.length else it }
                        value = s.substring(p + 1, end); p = minOf(end + 1, s.length)
                    } else {
                        val valueStart = p
                        while (p < s.length && !s[p].isHtmlSpace() && s[p] != '>') p++
                        value = s.substring(valueStart, p)
                    }
                }
                if (key.isNotEmpty() && key !in attributes) attributes[key] = decode(value, attribute = true)
            }
            flush()
            i = p
            if (closing) close(name) else open(name, attributes, selfClosing)
            return true
        }

        private fun inScope(tag: String, stop: Set<String> = SCOPE): Boolean {
            for (k in stack.indices.reversed()) {
                val t = stack[k].tag
                if (t == tag) return true
                if (t in stop) return false
            }
            return false
        }

        private fun popTo(tag: String) {
            while (stack.size > 1) { if (stack.removeAt(stack.size - 1).tag == tag) return }
        }

        private fun open(name: String, attributes: Map<String, String>, selfClosing: Boolean) {
            if (name in CLOSES_P && inScope("p", SCOPE + "button")) popTo("p")
            when (name) {
                "li" -> if (inScope("li", SCOPE + setOf("ul", "ol"))) popTo("li")
                "dt", "dd" -> listOf("dt", "dd").firstOrNull { inScope(it, SCOPE + "dl") }?.let(::popTo)
                "option" -> if (current().tag == "option") popTo("option")
                "td", "th" -> closeCell()
                "tr" -> { closeCell(); if (inScope("tr", setOf("table", "html"))) popTo("tr") }
                "thead", "tbody", "tfoot" -> { closeCell(); if (inScope("tr", setOf("table", "html"))) popTo("tr"); listOf("thead", "tbody", "tfoot").firstOrNull { inScope(it, setOf("table", "html")) }?.let(::popTo) }
            }
            val element = HtmlElement(name, attributes)
            append(element)
            if (name in VOID || selfClosing) return
            // text() and wholeText() walk the tree recursively. A page nested deeper than any real one (thousands of open tags)
            // would overflow the stack, and a StackOverflowError gets past the callers' catch (e: Exception). Past MAX_DEPTH a
            // new element stays empty and what follows goes into the deepest open one.
            if (stack.size >= MAX_DEPTH && name !in RAW && name !in ESCAPABLE_RAW) return
            stack += element
            if (name in RAW || name in ESCAPABLE_RAW) {
                val end = Regex("</$name[\\s/>]", RegexOption.IGNORE_CASE).find(s, i)
                val body = s.substring(i, end?.range?.first ?: s.length)
                if (body.isNotEmpty()) append(HtmlText(if (name in RAW) body else decode(body), data = name in RAW))
                i = end?.let { s.indexOf('>', it.range.first).let { gt -> if (gt < 0) s.length else gt + 1 } } ?: s.length
                popTo(name)
            }
        }

        private fun closeCell() {
            if (inScope("td", setOf("table", "html"))) popTo("td") else if (inScope("th", setOf("table", "html"))) popTo("th")
        }

        private fun close(name: String) {
            if (stack.drop(1).any { it.tag == name }) popTo(name)
        }
    }

    /** Character references: the numbered ones and the named ones these pages use. */
    fun decode(text: String, attribute: Boolean = false): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var k = 0
        while (k < text.length) {
            val c = text[k]
            if (c != '&') { out.append(c); k++; continue }
            if (text.getOrNull(k + 1) == '#') {
                val hex = text.getOrNull(k + 2) == 'x' || text.getOrNull(k + 2) == 'X'
                var p = k + (if (hex) 3 else 2)
                val digits = p
                while (p < text.length && Character.digit(text[p], if (hex) 16 else 10) >= 0) p++
                val code = text.substring(digits, p).takeIf { it.isNotEmpty() && it.length <= 8 }?.toIntOrNull(if (hex) 16 else 10)
                if (code != null) {
                    val fixed = if (code == 0 || code in 0xD800..0xDFFF || code > 0x10FFFF) 0xFFFD else WINDOWS_1252[code] ?: code
                    out.appendCodePoint(fixed)
                    k = if (text.getOrNull(p) == ';') p + 1 else p
                    continue
                }
                out.append(c); k++; continue
            }
            var p = k + 1
            while (p < text.length && p - k <= 32 && text[p].isLetterOrDigit()) p++
            val name = text.substring(k + 1, p)
            val value = ENTITIES[name]
            // In an attribute "&copy=" is part of an address, not a sign.
            if (value != null && (text.getOrNull(p) == ';' || !attribute && name in LEGACY)) {
                out.append(value)
                k = if (text.getOrNull(p) == ';') p + 1 else p
            } else {
                out.append(c); k++
            }
        }
        return out.toString()
    }

    private val WINDOWS_1252 = mapOf(
        0x80 to 0x20AC, 0x82 to 0x201A, 0x83 to 0x0192, 0x84 to 0x201E, 0x85 to 0x2026, 0x86 to 0x2020, 0x87 to 0x2021, 0x88 to 0x02C6,
        0x89 to 0x2030, 0x8A to 0x0160, 0x8B to 0x2039, 0x8C to 0x0152, 0x8E to 0x017D, 0x91 to 0x2018, 0x92 to 0x2019, 0x93 to 0x201C,
        0x94 to 0x201D, 0x95 to 0x2022, 0x96 to 0x2013, 0x97 to 0x2014, 0x98 to 0x02DC, 0x99 to 0x2122, 0x9A to 0x0161, 0x9B to 0x203A,
        0x9C to 0x0153, 0x9E to 0x017E, 0x9F to 0x0178,
    )
    /** Names a page may write without the closing semicolon. */
    private val LEGACY = setOf("amp", "lt", "gt", "quot", "nbsp", "copy", "reg", "AMP", "LT", "GT", "QUOT")
    private val ENTITIES: Map<String, String> = mapOf(
        "amp" to "&", "AMP" to "&", "lt" to "<", "LT" to "<", "gt" to ">", "GT" to ">", "quot" to "\"", "QUOT" to "\"", "apos" to "'",
        "nbsp" to "\u00a0", "shy" to "\u00ad", "ensp" to "\u2002", "emsp" to "\u2003", "thinsp" to "\u2009", "zwnj" to "\u200c",
        "zwj" to "\u200d", "lrm" to "\u200e", "rlm" to "\u200f", "ndash" to "\u2013", "mdash" to "\u2014", "minus" to "\u2212",
        "hellip" to "\u2026", "laquo" to "\u00ab", "raquo" to "\u00bb", "lsaquo" to "\u2039", "rsaquo" to "\u203a",
        "lsquo" to "\u2018", "rsquo" to "\u2019", "sbquo" to "\u201a", "ldquo" to "\u201c", "rdquo" to "\u201d", "bdquo" to "\u201e",
        "prime" to "\u2032", "Prime" to "\u2033", "bull" to "\u2022", "middot" to "\u00b7", "deg" to "\u00b0", "plusmn" to "\u00b1",
        "times" to "\u00d7", "divide" to "\u00f7", "frac12" to "\u00bd", "frac14" to "\u00bc", "frac34" to "\u00be", "sect" to "\u00a7",
        "para" to "\u00b6", "copy" to "\u00a9", "reg" to "\u00ae", "trade" to "\u2122", "euro" to "\u20ac", "cent" to "\u00a2",
        "pound" to "\u00a3", "yen" to "\u00a5", "larr" to "\u2190", "rarr" to "\u2192", "uarr" to "\u2191", "darr" to "\u2193",
        "harr" to "\u2194", "laquo" to "\u00ab", "iexcl" to "\u00a1", "iquest" to "\u00bf", "acute" to "\u00b4", "uml" to "\u00a8",
        "micro" to "\u00b5", "ordm" to "\u00ba", "ordf" to "\u00aa", "sup1" to "\u00b9", "sup2" to "\u00b2", "sup3" to "\u00b3",
        "le" to "\u2264", "ge" to "\u2265", "ne" to "\u2260", "asymp" to "\u2248", "infin" to "\u221e", "check" to "\u2713",
        "dagger" to "\u2020", "Dagger" to "\u2021", "permil" to "\u2030", "oline" to "\u203e", "frasl" to "\u2044", "numero" to "\u2116",
    )
}
