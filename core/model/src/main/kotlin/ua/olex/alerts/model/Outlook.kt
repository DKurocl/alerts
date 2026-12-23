package ua.olex.alerts.model

import java.time.LocalDate
import kotlin.math.exp
import kotlin.math.ln

/**
 * What the outlook model reads: which neighbouring oblasts (uids) are under alert, how many further out and in the country, and
 * what this phone recorded at home. The record keeps the chance in step when alerts become more or less frequent.
 */
data class OutlookInput(val ring1: Set<String>, val ring2: Int, val nation: Int, val home: HomeRecord = HomeRecord())

/**
 * Alerts at home as this phone saw them: how many began in the last 7 and 28 days, how many of those days it has a record for,
 * and minutes since the last one ended (null when none is known).
 */
data class HomeRecord(val week: Int = 0, val month: Int = 0, val daysSeen: Double = 0.0, val minutesSince: Double? = null)

enum class RiskBand { LOW, RAISED }

/** [probability] is the model's raw chance that an alert runs within the hour; [band] is what is shown, because only the band has proved reliable. */
data class Outlook(val probability: Double, val band: RiskBand, val reasons: List<String>)

class OutlookHead(
    val weights: DoubleArray, val bias: Double, val mean: DoubleArray, val std: DoubleArray,
    /** Alerts a day in the last four weeks of the training data, standing in for days this phone has not recorded. */
    val recentRate: Double,
    val lowRate: Double, val raisedRate: Double, val lowMoments: Int, val raisedMoments: Int, val auc: Double, val skill: Double,
)

/** How much longer an alert lasts once it has lasted [elapsed] minutes: median and the 25th to 80th percentile. */
class Remaining(val median: Int, val p25: Int, val p80: Int, val samples: Int)

/**
 * A small logistic model trained offline by scripts/train_model.py on the official alert history, with the three raions and
 * the oblast as heads. How well it does on days it never saw is in docs/MODEL.md; the app shows two bands and the hit rate each had there.
 */
class OutlookModel(
    val trainedThrough: LocalDate, val band: Double, val holdoutDays: Int, val heads: Map<String, OutlookHead>,
    val remaining: Map<Int, Remaining>, val alertsLastYear: Int, val medianLength: Int,
    /** Share of the time an alert was on in the oblast, by weekday (Monday first) and hour of the day, over the last 12 months of the data. */
    val onShare: List<List<Double>> = emptyList(),
) {
    fun outlook(head: String, input: OutlookInput): Outlook? {
        val h = heads[head] ?: return null
        val x = features(input, h)
        val contributions = DoubleArray(x.size) { h.weights[it] * (x[it] - h.mean[it]) / h.std[it] }
        val logit = h.bias + contributions.sum()
        val p = 1 / (1 + exp(-logit))
        val groups = listOf(
            "alerts in neighbouring oblasts" to contributions.take(RING1.size).sum(),
            "alerts in nearby oblasts" to contributions[5],
            "many alerts across the country" to contributions[6],
            "frequent alerts here lately" to (contributions[7] + contributions[8]),
            "a recent alert here" to contributions[9],
        )
        return Outlook(p, if (p >= band) RiskBand.RAISED else RiskBand.LOW, groups.filter { it.second > 0.3 }.sortedByDescending { it.second }.take(2).map { it.first })
    }

    /** The typical time left for an alert that has lasted [elapsed] minutes: the nearest bucket not past it. */
    fun remaining(elapsed: Int): Remaining? = remaining.keys.filter { it <= elapsed }.maxOrNull()?.let(remaining::get)

    private fun features(i: OutlookInput, h: OutlookHead): DoubleArray {
        // Days without a record count at the rate the data ended with, so a new phone starts from the average and not from "never".
        fun rate(count: Int, days: Int): Double = ln((count + 0.5 + h.recentRate * (days - i.home.daysSeen).coerceIn(0.0, days.toDouble())) / days)
        val since = (i.home.minutesSince ?: DAY_MINUTES).coerceIn(5.0, DAY_MINUTES)
        return DoubleArray(RING1.size) { if (RING1[it] in i.ring1) 1.0 else 0.0 } +
            doubleArrayOf(i.ring2.toDouble(), i.nation / 10.0, rate(i.home.week, 7), rate(i.home.month, 28), ln(since / 60))
    }

    companion object {
        private const val DAY_MINUTES = 1440.0
        /** The oblasts (alerts.in.ua uids) the training script counts as neighbours, in its order: Rivne, Ternopil, Chernivtsi, Vinnytsia, Zhytomyr. */
        val RING1 = listOf("5", "21", "26", "4", "10")
        /** Lviv, Ivano-Frankivsk, Volyn, Kyiv oblast, Cherkasy, Kirovohrad. */
        val RING2 = setOf("27", "13", "8", "14", "24", "15")
        /** Never counted as events: under alert all the time in the live feed. */
        val ALWAYS = setOf("16", "29", "30")

        /** Builds the input from a reading: [alert] is whether an oblast (uid) is under alert in any part. */
        fun input(uids: Collection<String>, home: HomeRecord, alert: (String) -> Boolean): OutlookInput =
            OutlookInput(RING1.filter(alert).toSet(), RING2.count(alert), uids.count { it !in ALWAYS && alert(it) }, home)
    }
}
