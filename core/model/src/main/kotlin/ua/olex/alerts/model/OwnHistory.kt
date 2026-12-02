package ua.olex.alerts.model

import java.time.Duration
import java.time.Instant

/**
 * The alerts this phone has seen in the owner's raion, kept by the phone itself, so statistics need no token and no server:
 * every poll says whether an alert is on, and the public feed says when the raion's alert began, which stays exact even
 * when the app was closed at the time. A span ends at the first poll that finds the raion clear.
 */
class OwnHistory(val spans: List<Span> = emptyList()) {
    /** [end] is null while the alert is still on. */
    data class Span(val start: Long, val end: Long?)

    /** One poll's answer: [active] for the owner's raion, [since] the start the feed gives, when it gives one. Returns this when nothing changes. */
    fun update(nowMs: Long, active: Boolean, since: Long?): OwnHistory {
        val last = spans.lastOrNull()
        val open = last != null && last.end == null
        return when {
            active && open -> {
                // The feed's start is more exact than the poll that first noticed it, so an earlier start replaces a later one.
                if (since != null && since < last!!.start && last.start - since < DAY) OwnHistory(trim(spans.dropLast(1) + last.copy(start = since), nowMs)) else this
            }
            active -> OwnHistory(trim(spans + Span(since?.takeIf { it <= nowMs && nowMs - it < DAY } ?: nowMs, null), nowMs))
            open -> OwnHistory(trim(spans.dropLast(1) + last!!.copy(end = maxOf(nowMs, last.start)), nowMs))
            else -> this
        }
    }

    /** The spans as periods the History screen already understands. */
    fun periods(oblastUid: String, raionKey: String): List<AirAlertPeriod> = spans.map {
        AirAlertPeriod("own-${it.start}", oblastUid, raionKey, Instant.ofEpochMilli(it.start), it.end?.let(Instant::ofEpochMilli), null)
    }

    val firstSeen: Instant? get() = spans.firstOrNull()?.let { Instant.ofEpochMilli(it.start) }

    fun encode(): String = spans.joinToString(";") { "${it.start},${it.end ?: ""}" }

    private fun trim(all: List<Span>, nowMs: Long) = all.filter { (it.end ?: nowMs) > nowMs - KEEP }.takeLast(2000)

    override fun equals(other: Any?) = other is OwnHistory && other.spans == spans
    override fun hashCode() = spans.hashCode()

    companion object {
        private val DAY = Duration.ofDays(1).toMillis()
        private val KEEP = Duration.ofDays(90).toMillis()

        fun decode(text: String?): OwnHistory = OwnHistory(text.orEmpty().split(';').mapNotNull { part ->
            val f = part.split(',')
            val start = f.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            Span(start, f.getOrNull(1)?.toLongOrNull())
        })
    }
}
