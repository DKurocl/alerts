package ua.olex.alerts.sources

import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import java.io.File
import java.math.BigDecimal
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Json.kt against Gson in strict mode, which the sources used before: same trees, same documents refused. */
class JsonTest {
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).serializeNulls().create()

    @Test fun readsEveryJsonFixtureAsGsonDid() {
        val files = File("../../testdata").walk().filter { it.extension == "json" }.toList() +
            File("../../apps/alerts/src/main/assets/predictor.json")
        assertTrue(files.size >= 8)
        for (file in files) {
            val text = file.readText()
            assertEquals(file.name, gsonTree(text), ourTree(text))
        }
    }

    @Test fun refusesWhatStrictGsonRefused() {
        val cases = listOf(
            "{'a':1}", "{a:1}", "[1,]", "[,1]", "{\"a\":1,}", "01", "1.", ".5", "-", "+1", "[1] x", "\"\\x\"", "NaN", "Infinity",
            "// c\n1", "/* c */1", "[1 2]", "{\"a\" 1}", "\"a\nb\"", "tru", "nul", "[\"\\u12\"]", "", "  ", "[", "{", "\"",
            "1e", "1e+", "-01", "[1]]", "{\"a\":1}}", "\u00a01", "[1;2]", "{\"a\":1;\"b\":2}", "'x'", "[\"a\"\"b\"]",
            "true", "null", "1", "-0", "1.5e-3", "\"\\ud83d\\ude00\"", "{\"a\":{\"b\":[1,{\"c\":null}]}}", "[]", "{}", " [ 1 , 2 ] ",
        )
        for (case in cases) {
            val theirs = runCatching { gsonTree(case) }
            val ours = runCatching { ourTree(case) }
            assertEquals("accepts $case", theirs.isSuccess, ours.isSuccess)
            if (ours.isSuccess) assertEquals(case, theirs.getOrNull(), ours.getOrNull())
            ours.exceptionOrNull()?.let { assertTrue(case, it is SourceFormatException) }
        }
    }

    @Test fun agreesWithGsonOnRandomDocumentsBothWays() {
        val random = Random(20261211)
        repeat(3000) {
            val tree = randomTree(random, 0)
            val gsonText = gson.toJson(tree)
            assertEquals(gsonText, normalise(tree), ourTree(gsonText))
            val ours = parseJson(gsonText).toString()
            assertEquals(gsonText, gsonTree(gsonText), gsonTree(ours))
        }
    }

    @Test fun timetableSurvivesItsOwnJson() {
        val page = File("../../testdata/timetable/rozklad-2026-autumn.html").readText()
        val data = TimetableImport.parse(page)
        assertEquals(data, TimetableImport.parse(TimetableImport.toJson(data)))
    }

    @Test fun aValueOfTheWrongKindIsAFormatError() {
        val o = parseJson("""{"a":[1],"b":"x","c":null}""").asJsonObject
        for (wrong in listOf<() -> Any?>({ o.req("a").asString }, { o.req("b").asJsonArray }, { o.req("c").asBoolean }, { o.req("zz") },
            { o.req("b").asInt }, { o.reqArray("b") }, { o.req("a").asJsonArray[3] })) {
            assertTrue(runCatching(wrong).exceptionOrNull() is SourceFormatException)
        }
    }

    private fun randomTree(r: Random, depth: Int): Any? = when (if (depth > 4) r.nextInt(4) else r.nextInt(6)) {
        0 -> null
        1 -> r.nextBoolean()
        2 -> when (r.nextInt(3)) { 0 -> r.nextInt(-100000, 100000); 1 -> r.nextLong(); else -> r.nextDouble(-1e6, 1e6) }
        3 -> String(CharArray(r.nextInt(12)) { listOf('a', 'Я', '"', '\\', '\n', '\u0001', '/', ' ', 'ї', '\u2028', '\ud83d', 'z')[r.nextInt(12)] })
        4 -> List(r.nextInt(5)) { randomTree(r, depth + 1) }
        else -> (0 until r.nextInt(5)).associate { "k$it" + listOf("", "\"", "ї")[r.nextInt(3)] to randomTree(r, depth + 1) }
    }

    /** Numbers compared by value, the way both libraries keep them. */
    private fun normalise(value: Any?): Any? = when (value) {
        is Number -> BigDecimal(value.toString()).stripTrailingZeros()
        is List<*> -> value.map(::normalise)
        is Map<*, *> -> value.mapValues { normalise(it.value) }
        else -> value
    }

    private fun gsonTree(text: String): Any? {
        val element = gson.fromJson(text, com.google.gson.JsonElement::class.java) ?: throw IllegalArgumentException("empty")
        fun walk(e: com.google.gson.JsonElement): Any? = when {
            e.isJsonNull -> null
            e.isJsonObject -> e.asJsonObject.entrySet().associate { it.key to walk(it.value) }
            e.isJsonArray -> e.asJsonArray.map(::walk)
            e.asJsonPrimitive.isBoolean -> e.asBoolean
            e.asJsonPrimitive.isNumber -> BigDecimal(e.asString).stripTrailingZeros()
            else -> e.asString
        }
        return walk(element)
    }

    private fun ourTree(text: String): Any? {
        fun walk(e: JsonElement): Any? = when {
            e.isJsonNull -> null
            e.isJsonObject -> e.asJsonObject.entrySet().associate { it.key to walk(it.value) }
            e.isJsonArray -> e.asJsonArray.map(::walk)
            e.asJsonPrimitive.isBoolean -> e.asBoolean
            e.asJsonPrimitive.isNumber -> BigDecimal(e.asString).stripTrailingZeros()
            else -> e.asString
        }
        return walk(parseJson(text))
    }
}
