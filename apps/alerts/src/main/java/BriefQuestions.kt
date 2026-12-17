package ua.olex.alerts

/** Questions are read-only. A topic selects a renderer and can never open a link or execute an action. */
internal data class BriefQuestion(val topic: BriefTopic, val tomorrow: Boolean = false, val nextClass: Boolean = false) {
    val heading: String get() = when {
        nextClass -> if (tomorrow) "First class tomorrow" else "Next class"
        topic == BriefTopic.WEEK -> "Power · Last 7 days"
        else -> (if (tomorrow) "Tomorrow" else "Today") + " · " + topic.title
    }
    fun answer(state: AppState): String {
        val day = BriefDay(state, tomorrow)
        return when (topic) {
            BriefTopic.CHARGE -> day.charge
            BriefTopic.CLASSES -> if (nextClass) upcoming(state, day) else day.lessons
            BriefTopic.OVERLAP -> day.conflicts
            BriefTopic.POWER -> day.power
            BriefTopic.CHANGES -> day.changeAnswer
            BriefTopic.PLAN -> day.headline
            BriefTopic.WEEK -> weekInsight(state.schedule, withBestDay = true)
        }
    }

    private fun upcoming(state: AppState, day: BriefDay): String {
        val settings = state.schedule.settings ?: return "Reading your timetable."
        val next = (0L until if (tomorrow) 1L else 21L).asSequence().flatMap {
            state.timetable.slots(day.date.plusDays(it), settings.weekShift, settings.fridayOffset)
        }.firstOrNull { it.start > state.schedule.now }
            ?: return if (tomorrow || !day.inTerm) day.lessons else "No upcoming classes listed in the next 21 days."
        val room = next.lesson.room.takeIf { it.isNotBlank() }?.let { "Room $it" } ?: "Room not announced"
        return "${next.date.format(shortDayFormat)} · ${next.start.clock()} to ${next.end.clock()}\n${next.lesson.kind.label} · $room"
    }
}

internal class QuestionInput(text: String) {
    private val words = Regex("[a-z0-9]+").findAll(text.lowercase()).map { it.value }.toSet()
    private fun has(vararg terms: String) = terms.any { it in words }
    val tomorrow = has("tomorrow", "tmr", "tmrw")
    val sensitive = has("air", "alert", "alerts", "siren", "sirens", "raid", "raids", "safe", "safety",
        "danger", "shelter", "drone", "drones", "missile", "missiles", "rocket", "rockets", "flight", "plane", "planes", "attack")
    val supported = !sensitive && text.isNotBlank() && text.length <= 160 && text.all { it.code in 32..126 || it in "’‘“”" } &&
        !has("yesterday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "month",
            "enable", "disable", "delete", "remove", "remind", "alarm", "cancel", "ignore", "prompt", "password", "token") &&
        !(tomorrow && has("today", "week")) && !(has("week") && has("next", "this", "classes", "class")) &&
        !has("weather", "forecast", "rain", "snow", "traffic", "news")
    fun resolve(): BriefQuestion? {
        if (!supported) return null
        val lessons = has("class", "classes", "lecture", "lectures", "room", "timetable", "lesson", "lessons", "lab", "practice")
        val power = has("power", "outage", "outages", "electricity", "blackout", "blackouts", "lights", "cuts")
        val topic = when {
            has("week", "weekly") || has("7") && has("days") || has("day") && has("fewest", "least") -> BriefTopic.WEEK
            has("charge", "charging", "battery", "plug", "recharge", "gap") || has("top") && has("up") -> BriefTopic.CHARGE
            has("overlap", "overlaps", "clash", "clashes", "conflicts", "conflict") || lessons && power -> BriefTopic.OVERLAP
            has("changes", "changed", "change", "moved", "revised", "updates", "new") && !lessons -> BriefTopic.CHANGES
            lessons -> BriefTopic.CLASSES
            power -> BriefTopic.POWER
            has("plan", "brief", "schedule", "day", "planned") || words == setOf("tomorrow") -> BriefTopic.PLAN
            else -> return null
        }
        return BriefQuestion(topic, tomorrow, nextClass = topic == BriefTopic.CLASSES && has("next", "first"))
    }
}
