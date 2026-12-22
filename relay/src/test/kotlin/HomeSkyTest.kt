package ua.olex.alerts.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.olex.alerts.sources.MonitorChannel
import ua.olex.alerts.sources.SourceKind
import ua.olex.alerts.sources.TgPost
import java.time.Instant

class HomeSkyTest {
    private val at = Instant.parse("2026-12-22T01:00:00Z")
    private val home = MonitorChannel("khmlv", SourceKind.REGIONAL, setOf("3"))

    @Test fun clearChecksAndThreatsAreToldApart() {
        listOf("Небо над Хмельниччиною чисте", "На Хмельниччині небо чисте!", "Наразі БпЛА не фіксуються, тривога триває")
            .forEach { assertEquals(it, HomeSky.Kind.CLEAR, HomeSky.classify(it)) }
        listOf("Триває дорозвідка", "⚠️ Наразі триває дорозвідка. Моніторингові групи")
            .forEach { assertEquals(it, HomeSky.Kind.CHECK, HomeSky.classify(it)) }
        listOf("Шахед курсом на Хмельницький", "Увага! БпЛА з півночі", "Загроза застосування балістики", "Повітряна тривога в області")
            .forEach { assertEquals(it, HomeSky.Kind.THREAT, HomeSky.classify(it)) }
        // Words of a threat in a post about results, damage or a drone that left for another oblast do not end a clear sky.
        listOf("Наслідки атаки БпЛА у місті", "Збито 3 шахеди", "БпЛА перелетів на Тернопільщину", "Відбій тривоги")
            .forEach { assertNull(it, HomeSky.classify(it)) }
    }

    @Test fun clearHoldsUntilANewThreatAndAWeakCheckDoesNotLowerIt() {
        val sky = HomeSky()
        sky.posts(home, listOf(TgPost("khmlv/1", at, "Шахед на Хмельницький"), TgPost("khmlv/2", at.plusSeconds(600), "Небо над Хмельниччиною чисте")))
        sky.posts(home, listOf(TgPost("khmlv/3", at.plusSeconds(660), "Триває дорозвідка")))
        val state = sky.state(at.plusSeconds(700), emptyList())
        assertEquals(at.plusSeconds(600), state?.first)
        assertEquals(HomeSky.Level.CLEAR, state?.second)
        sky.posts(home, listOf(TgPost("khmlv/4", at.plusSeconds(900), "Увага! Ще один БпЛА з півночі")))
        assertNull(sky.state(at.plusSeconds(960), emptyList()))
        // A follow-up check alone is the weaker sign.
        sky.posts(home, listOf(TgPost("khmlv/5", at.plusSeconds(1200), "Триває дорозвідка")))
        assertEquals(HomeSky.Level.CHECK, sky.state(at.plusSeconds(1260), emptyList())?.second)
        // Another oblast's channel says nothing about home.
        val other = HomeSky()
        other.posts(MonitorChannel("kyiv", SourceKind.REGIONAL, setOf("14")), listOf(TgPost("kyiv/1", at, "Небо чисте")))
        assertNull(other.state(at.plusSeconds(10), emptyList()))
    }
}
