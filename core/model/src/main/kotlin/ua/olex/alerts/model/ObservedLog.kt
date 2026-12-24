package ua.olex.alerts.model

/** Hits out of tries for one risk band: how often an alert really followed an hour that was called that. */
data class BandCount(val tries: Int = 0, val hits: Int = 0) {
    fun rate(prior: Double, priorWeight: Int = 60): Double = (prior * priorWeight + hits) / (priorWeight + tries)
}

/**
 * What this phone has seen with its own eyes, kept in a small list: the alerts in the owner's raion (when each began and ended)
 * and how the forecasts made at calm moments turned out an hour later. Times are epoch milliseconds. Immutable: [update] returns the next log.
 *
 * Polling in Saver mode can miss an alert shorter than the gap between checks; the log then says so by counting fewer alerts, never more.
 */
data class ObservedLog(
    val periods: List<Pair<Long, Long>> = emptyList(),
    /** Start of the alert running now, or 0. */
    val open: Long = 0,
    val counts: Map<RiskBand, BandCount> = emptyMap(),
    /** Forecasts made but not yet an hour old: time and band. */
    val pending: List<Pair<Long, RiskBand>> = emptyList(),
    val lastSample: Long = -1,
    /** The model the forecasts came from: the bands of two models do not mean the same, so their counts are not added up. */
    val model: String = "",
) {
    /** This log for the forecasts of [id]: the alerts stay, the counts of another model go. */
    fun forModel(id: String): ObservedLog = if (id == model) this else ObservedLog(periods, open, model = id)

    /** What the outlook reads from the record at a calm moment. The record is taken to begin with its first alert. */
    fun home(now: Long): HomeRecord {
        val starts = periods.map { it.first } + listOfNotNull(open.takeIf { it != 0L })
        val first = starts.minOrNull() ?: return HomeRecord()
        fun within(days: Int) = starts.count { it <= now && it > now - days * DAY_MS }
        val since = if (open != 0L) 0L else now - periods.maxOf { it.second }
        return HomeRecord(within(7), within(28), (now - first).coerceAtLeast(0) / DAY_MS.toDouble(), since.coerceAtLeast(0) / 60_000.0)
    }

    /**
     * [mine] is whether the owner's raion is under alert at [now]; [since] is when the feed says it began, if it does; [band] is the forecast
     * for this moment (only made while calm). Samples are taken at most every 15 minutes and judged an hour later.
     */
    fun update(now: Long, mine: Boolean, since: Long?, band: RiskBand?): ObservedLog {
        var periods = periods
        var open = open
        if (mine && open == 0L) open = (since ?: now).coerceAtMost(now)
        if (!mine && open != 0L) { periods = periods + (open to now); open = 0 }
        periods = periods.filter { it.second > now - KEEP_MS }
        var counts = counts
        val still = ArrayList<Pair<Long, RiskBand>>()
        for ((t, b) in pending) {
            if (now < t + HOUR_MS) { still += t to b; continue }
            // Judged long after its hour ended means the phone was not watching in between (off, no network): an alert could have come and gone
            // unseen, so counting it as a miss would make every band look safer than it is. Such a forecast is dropped.
            if (now > t + HOUR_MS + LATE_MS) continue
            val hit = periods.any { it.first <= t + HOUR_MS && it.second > t } || (open != 0L && open <= t + HOUR_MS)
            val c = counts[b] ?: BandCount()
            counts = counts + (b to BandCount(c.tries + 1, c.hits + if (hit) 1 else 0))
        }
        var lastSample = lastSample
        if (!mine && band != null && (lastSample < 0 || now - lastSample >= SAMPLE_MS)) { still += now to band; lastSample = now }
        return ObservedLog(periods, open, counts, still, lastSample, model)
    }

    /** Whole alerts seen, counting the one running now. */
    val alertsSeen: Int get() = periods.size + if (open != 0L) 1 else 0

    companion object {
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 24 * HOUR_MS
        const val SAMPLE_MS = 900_000L
        const val LATE_MS = 20L * 60_000
        const val KEEP_MS = 120L * 24 * 3_600_000L
    }
}
