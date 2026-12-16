package ua.olex.alerts.data

import java.time.Duration
import java.time.Instant

/** A 429 only pauses the provider that returned it. History and local alerts share the token quota. */
internal class CivilBackoff {
    private var publicUntil: Instant? = null
    private var tokenUntil: Instant? = null

    fun pausePublic(now: Instant, seconds: Long?) { publicUntil = until(now, seconds) }
    fun pauseToken(now: Instant, seconds: Long?) { tokenUntil = until(now, seconds) }
    fun publicPaused(now: Instant) = paused(now, publicUntil)
    fun tokenPaused(now: Instant) = paused(now, tokenUntil)

    private fun until(now: Instant, seconds: Long?) = now.plusSeconds(seconds?.coerceIn(30, 3600) ?: 60)

    // A corrected device clock must not silence a provider for days.
    private fun paused(now: Instant, until: Instant?) = until != null && now < until &&
        Duration.between(now, until) <= Duration.ofHours(1)
}
