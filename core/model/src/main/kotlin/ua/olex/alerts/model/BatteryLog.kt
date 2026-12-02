package ua.olex.alerts.model

/** One reading of the battery, taken while a monitoring mode ran: when, the charge counter in microamp hours, percent, the mode's name, and whether the phone was in use or charging. */
data class BatterySample(val at: Long, val microAmpHours: Long, val percent: Int, val mode: String, val plugged: Boolean, val interactive: Boolean)

/** What a mode cost per hour on this phone, while it sat unused: [hours] observed, [milliAmps] drawn from the battery on average. */
data class Drain(val hours: Double, val milliAmps: Double, val percentPerHour: Double)

/**
 * The phone's own battery measurement. Consecutive samples count only when the phone was unplugged and its screen off at both ends and the
 * mode did not change, so a night with Live on and a night with Saver on can be compared on the same phone. The emulator figures this
 * replaces had no real power profile.
 */
data class BatteryLog(val samples: List<BatterySample> = emptyList()) {
    fun add(sample: BatterySample): BatteryLog {
        val kept = (samples + sample).filter { it.at > sample.at - KEEP_MS }.takeLast(MAX)
        return BatteryLog(kept)
    }

    fun drains(): Map<String, Drain> {
        val hours = HashMap<String, Double>(); val micro = HashMap<String, Double>(); val percent = HashMap<String, Double>()
        for ((a, b) in samples.zipWithNext()) {
            val gap = b.at - a.at
            if (gap !in 1..MAX_GAP_MS || a.plugged || b.plugged || a.interactive || b.interactive || a.mode != b.mode) continue
            val used = a.microAmpHours - b.microAmpHours
            if (used < 0) continue
            hours.merge(a.mode, gap / 3_600_000.0, Double::plus); micro.merge(a.mode, used.toDouble(), Double::plus)
            percent.merge(a.mode, (a.percent - b.percent).coerceAtLeast(0).toDouble(), Double::plus)
        }
        return hours.filter { it.value >= MIN_HOURS }.mapValues { (mode, h) -> Drain(h, micro.getValue(mode) / 1000.0 / h, percent.getValue(mode) / h) }
    }

    companion object {
        const val KEEP_MS = 14L * 24 * 3_600_000
        const val MAX = 2_500
        const val MAX_GAP_MS = 20L * 60_000
        const val MIN_HOURS = 2.0
    }
}
