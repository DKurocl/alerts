package ua.olex.alerts.model

import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** What the outlook model reads: the clock and how many oblasts are under alert, near and far. Nothing that needs history. */
data class OutlookInput(val hour: Double, val weekend: Boolean, val ring1: Int, val ring2: Int, val nation: Int)

enum class RiskBand { LOW, RAISED }

/** [probability] is the model's raw chance that an alert runs within the hour; [band] is what is shown, because only the band has proved reliable. */
data class Outlook(val probability: Double, val band: RiskBand, val reasons: List<String>)

class OutlookHead(
    val weights: DoubleArray, val bias: Double, val mean: DoubleArray, val std: DoubleArray, val baseRate: Double,
    val lowRate: Double, val raisedRate: Double, val lowMoments: Int, val raisedMoments: Int, val auc: Double, val aucHour: Double, val skill: Double,
)

/** How much longer an alert lasts once it has lasted [elapsed] minutes: median and the 25th to 80th percentile. */
class Remaining(val median: Int, val p25: Int, val p80: Int, val samples: Int)

/**
 * A small logistic model trained offline by scripts/train_model.py on the official alert history, with the three raions and
 * the oblast as heads. It ranks moments well (AUC 0.75 against 0.55 for the hour of the day alone) but its percentages drift as the
 * war changes, so the app shows two bands and the hit rate each band had on days the model never saw.
 */
class OutlookModel(
    val trainedThrough: LocalDate, val band: Double, val holdoutDays: Int, val heads: Map<String, OutlookHead>,
    val remaining: Map<Int, Remaining>, val alertsLastYear: Int, val medianLength: Int,
    /** Share of the time an alert was on in the oblast, by weekday (Monday first) and hour of the day, over the last 12 months of the data. */
    val onShare: List<List<Double>> = emptyList(),
) {
    fun outlook(head: String, input: OutlookInput): Outlook? {
        val h = heads[head] ?: return null
        val x = features(input)
        val contributions = DoubleArray(x.size) { h.weights[it] * (x[it] - h.mean[it]) / h.std[it] }
        val logit = h.bias + contributions.sum()
        val p = 1 / (1 + exp(-logit))
        val groups = listOf(
            "the time of day" to (contributions[0] + contributions[1] + contributions[2] + contributions[3] + contributions[4]),
            "alerts in neighbouring oblasts" to (contributions[5] + contributions[6]),
            "alerts in nearby oblasts" to contributions[7],
            "many alerts across the country" to contributions[8],
        )
        return Outlook(p, if (p >= band) RiskBand.RAISED else RiskBand.LOW, groups.filter { it.second > 0.3 }.sortedByDescending { it.second }.take(2).map { it.first })
    }

    /** The typical time left for an alert that has lasted [elapsed] minutes: the nearest bucket not past it. */
    fun remaining(elapsed: Int): Remaining? = remaining.keys.filter { it <= elapsed }.maxOrNull()?.let(remaining::get)

    private fun features(i: OutlookInput): DoubleArray {
        val angle = 2 * PI * i.hour / 24
        return doubleArrayOf(sin(angle), cos(angle), sin(2 * angle), cos(2 * angle), if (i.weekend) 1.0 else 0.0,
            i.ring1.toDouble(), if (i.ring1 > 0) 1.0 else 0.0, i.ring2.toDouble(), i.nation / 10.0)
    }

    companion object {
        /** The oblasts (alerts.in.ua uids) the training script counts as neighbours: Rivne, Ternopil, Chernivtsi, Vinnytsia, Zhytomyr. */
        val RING1 = setOf("5", "21", "26", "4", "10")
        /** Lviv, Ivano-Frankivsk, Volyn, Kyiv oblast, Cherkasy, Kirovohrad. */
        val RING2 = setOf("27", "13", "8", "14", "24", "15")
        /** Never counted as events: under alert all the time in the live feed. */
        val ALWAYS = setOf("16", "29", "30")

        /** Builds the input from a reading: [alert] is whether an oblast (uid) is under alert in any part. */
        fun input(hour: Double, weekend: Boolean, uids: Collection<String>, alert: (String) -> Boolean): OutlookInput =
            OutlookInput(hour, weekend, RING1.count(alert), RING2.count(alert), uids.count { it !in ALWAYS && alert(it) })
    }
}
