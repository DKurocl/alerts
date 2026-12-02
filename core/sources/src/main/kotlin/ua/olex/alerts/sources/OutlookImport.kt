package ua.olex.alerts.sources

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import ua.olex.alerts.model.OutlookHead
import ua.olex.alerts.model.OutlookModel
import ua.olex.alerts.model.Remaining
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Reads the model file that scripts/train_model.py writes (assets/predictor.json). */
object OutlookImport {
    fun parse(text: String): OutlookModel {
        val root = parseJson(text).objectValue("Outlook model")
        val heads = root.get("heads")?.objectValue("heads")?.entrySet()?.associate { (name, value) ->
            val h = value.objectValue("head")
            val held = h.get("heldOut")?.objectValue("heldOut") ?: throw SourceFormatException("Missing heldOut for $name.")
            fun numbers(key: String) = (h.get(key)?.takeIf { it.isJsonArray } ?: throw SourceFormatException("Missing $key.")).asJsonArray.map { it.asDouble }.toDoubleArray()
            fun number(o: JsonObject, key: String) = o.get(key)?.takeIf { it.isJsonPrimitive }?.asDouble ?: throw SourceFormatException("Missing $key.")
            val weights = numbers("weights")
            if (weights.size != 9) throw SourceFormatException("The model has ${weights.size} weights, the app reads 9.")
            name to OutlookHead(weights, number(h, "bias"), numbers("mean"), numbers("std"), number(h, "baseRate"),
                number(held, "lowRate"), number(held, "raisedRate"), number(held, "lowMoments").toInt(), number(held, "raisedMoments").toInt(),
                number(held, "auc"), number(held, "aucHour"), number(held, "skill"))
        } ?: throw SourceFormatException("Missing heads.")
        val remaining = (root.get("remaining")?.objectValue("remaining") ?: throw SourceFormatException("Missing remaining.")).entrySet().associate { (elapsed, value) ->
            val r = value.objectValue("bucket")
            (elapsed.toIntOrNull() ?: throw SourceFormatException("Bad bucket $elapsed.")) to
                Remaining(r.get("median").asInt, r.get("p25").asInt, r.get("p80").asInt, r.get("n").asInt)
        }
        val through = try { LocalDate.parse(root.requiredText("trainedThrough")) } catch (e: DateTimeParseException) { throw SourceFormatException("Bad trainedThrough.", e) }
        return OutlookModel(through, root.get("band").asDouble, root.get("holdoutDays").asInt, heads, remaining,
            root.get("alertsLastYear").asInt, root.get("medianLength").asInt,
            root.get("onShare")?.takeIf { it.isJsonArray }?.asJsonArray?.map { row -> row.asJsonArray.map { it.asDouble } }.orEmpty())
    }
}
