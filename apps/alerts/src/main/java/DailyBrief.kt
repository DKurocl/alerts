package ua.olex.alerts

import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.ClassSlot
import ua.olex.alerts.model.GridLevel
import ua.olex.alerts.model.OutageInterval
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.mergeOutages
import ua.olex.alerts.model.outageZone
import ua.olex.family.Load
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal enum class BriefTopic(val title: String) {
    CHARGE("Time to charge"), CLASSES("Classes"), OVERLAP("Class overlaps"), POWER("Power schedule"),
    CHANGES("What changed"), PLAN("Day at a glance"), WEEK("Last 7 days"),
}

private fun classes(n: Int) = if (n == 1) "1 class" else "$n classes"
private fun Instant.until(end: Instant) = Duration.between(this, end)
private fun List<OutageInterval>.planned() = filter { it.kind == OutageKind.PLANNED }
private fun List<OutageInterval>.length() = fold(Duration.ZERO) { sum, i -> sum + i.start.until(i.end) }
private fun Instant.atEnd(date: LocalDate): String =
    if (this == date.plusDays(1).atStartOfDay(outageZone).toInstant()) "midnight" else clock()

/** The earliest useful break, excluding class time and both kinds of outage. Never infer live power. */
internal fun chargingGap(from: Instant, end: Instant, windows: List<OutageInterval>, slots: List<ClassSlot>): PowerWindow? {
    val busy = windows.map { it.start to it.end } + slots.map { it.start to it.end }
    var cursor = from
    val minimum = Duration.ofMinutes(30)
    for ((start, stop) in busy.sortedBy { it.first }) {
        if (start >= end) break
        if (cursor.until(start) >= minimum) return PowerWindow(cursor, start)
        cursor = maxOf(cursor, stop)
    }
    return if (cursor.until(end) >= minimum) PowerWindow(cursor, end) else null
}

internal fun QueueSchedule.isRecent(now: Instant) =
    !manual && fetchedAt.until(now) in Duration.ofMinutes(-2)..Duration.ofHours(3)

internal fun classConflict(slot: ClassSlot, queue: QueueId?, rows: List<QueueSchedule>, now: Instant): String? {
    val row = rows.firstOrNull { it.date == slot.date && it.queue == queue } ?: return null
    if (slot.start <= now || !row.isRecent(now)) return null
    val intervals = rows.filter { it.queue == queue && it.date in slot.date.minusDays(1)..slot.date && it.isRecent(now) }
        .flatMap { it.intervals }
    return slot.powerNote(mergeOutages(intervals))?.let { "Subqueue $queue · $it" }
}

/** Only local calendar and subqueue data enter the brief. The UI always reads the current snapshot. */
internal class BriefDay(state: AppState, val tomorrow: Boolean = false) {
    private val schedule = state.schedule
    private val now = schedule.now
    val date: LocalDate = now.atZone(outageZone).toLocalDate().plusDays(if (tomorrow) 1 else 0)
    private val from = if (tomorrow) date.atStartOfDay(outageZone).toInstant() else now
    private val until = date.plusDays(1).atStartOfDay(outageZone).toInstant()
    private val settings = schedule.settings
    val queue = settings?.queue
    private val row = schedule.rows.firstOrNull { it.date == date && it.queue == queue }
    private val carry = schedule.rows.firstOrNull { it.queue == queue && it.date == date.minusDays(1) &&
        it.intervals.any { window -> window.end > date.atStartOfDay(outageZone).toInstant() } }
    val inTerm = state.timetable.inTerm(date)
    private val slots = if (settings == null) emptyList() else
        state.timetable.slots(date, settings.weekShift, settings.fridayOffset).filter { it.end > from }
    private val active = windowsOf(schedule, date, queue).filter { it.end > from && it.start < until }
    private val planned = active.planned()
    private val overlaps = slots.mapNotNull { slot ->
        val hits = planned.mapNotNull {
            val a = maxOf(from, slot.start, it.start)
            val b = minOf(slot.end, it.end)
            if (b > a) a.until(b) else null
        }
        if (hits.isEmpty()) null else slot to hits.fold(Duration.ZERO, Duration::plus)
    }
    private val warning = when {
        settings == null || schedule.current == Load.Loading -> "Reading saved schedules."
        queue == null -> "Choose a subqueue to see power times."
        schedule.current is Load.Failed -> "Couldn’t read the saved schedule."
        !tomorrow && schedule.grid?.level == GridLevel.EMERGENCY_HERE -> "Emergency cuts may override the schedule."
        !tomorrow && schedule.grid?.level == GridLevel.CUTS_HERE -> "Local power cuts may override the schedule."
        row?.manual == true || carry?.manual == true -> "A manual schedule is in use. Check Power for times."
        schedule.source == SourceStatus.CHECKING -> "Checking the published schedule."
        schedule.source != SourceStatus.AVAILABLE -> "Power updates are unavailable. Check the saved schedule."
        row == null -> if (tomorrow) "Tomorrow’s power schedule isn’t available yet." else "No power schedule for today yet."
        !row.isRecent(now) || carry?.isRecent(now) == false -> "The saved power schedule needs a refresh."
        else -> null
    }
    private val classSummary = when {
        settings == null -> "Reading your timetable."
        !inTerm -> "This date is outside your saved term."
        slots.isEmpty() -> if (tomorrow) "No classes scheduled." else "No more classes today."
        else -> {
            val next = slots.first()
            val label = if (next.start <= from) "in progress" else "at ${next.start.clock()}"
            "${classes(slots.size)} · ${next.lesson.kind.label} $label"
        }
    }
    private val conflicting = planned.filter { outage -> slots.any { it.start < outage.end && it.end > outage.start } }
    private val overlapSummary = "${classes(overlaps.size)} ${if (overlaps.size == 1) "overlaps" else "overlap"} " +
        if (conflicting.size == 1) "a planned outage." else "planned outages."
    private val powerSummary = when {
        warning != null -> warning
        planned.isNotEmpty() -> {
            val first = planned.first()
            if (first.start <= from) "Planned outage until ${first.end.atEnd(date)}."
            else "Planned outage at ${first.start.clock()}."
        }
        active.isNotEmpty() -> "Possible outage ${active.first().let { if (it.start <= from) "until ${it.end.atEnd(date)}" else "at ${it.start.clock()}" }}."
        else -> if (tomorrow) "No outages listed." else "No further outages listed."
    }
    val headline: String = when {
        warning == null && overlaps.isNotEmpty() -> overlapSummary
        slots.isNotEmpty() -> "$classSummary. $powerSummary"
        else -> "$powerSummary $classSummary"
    }
    private val chargeLine get() = gap?.takeIf { canPlan && active.isNotEmpty() }?.let {
        "The first break to charge is ${it.from.clock()} to ${it.to.atEnd(date)}."
    }
    private val firstClass get() = slots.firstOrNull()?.let { "Your first class tomorrow starts at ${it.start.clock()}." }
    private val overlapLine get() = overlaps.firstOrNull()?.let { (slot, length) ->
        "That includes ${length.words()} of your ${slot.start.clock()} ${slot.lesson.kind.label.lowercase()}."
    }
    private val changeLine get() = if (changed) "The outage schedule was revised at ${row?.revision?.at?.checkedAt(now)}." else null

    /** One primary fact and at most one verified supporting sentence. No generated text. */
    fun lines(next: BriefDay, evening: Boolean): Map<BriefTopic, String> = buildMap {
        if (!canPlan) return@buildMap
        if (evening) next.firstClass?.let { put(BriefTopic.PLAN, it) }
        changeLine?.let { put(BriefTopic.CHANGES, it) }
        chargeLine?.let { put(BriefTopic.CHARGE, it) }
        overlapLine?.let { put(BriefTopic.OVERLAP, it) }
        next.firstClass?.let { put(BriefTopic.PLAN, it) }
    }
    fun summary(extra: String?): String {
        val first = when {
            hasOverlap && conflicting.size == 1 -> "A planned outage for subqueue $queue overlaps ${classes(overlaps.size)}."
            hasOverlap -> "Planned outages for subqueue $queue overlap ${classes(overlaps.size)}."
            slots.isEmpty() && !inTerm -> powerSummary
            warning != null && slots.isNotEmpty() -> "$classSummary. $warning"
            else -> headline
        }
        return if (extra == null || first.length > 85) first else "$first $extra"
    }
    val source: String get() = if (row == null || warning != null) "${date.format(shortDayFormat)} · Kyiv time" else
        "Subqueue $queue · Checked ${row.fetchedAt.checkedAt(now)}"

    val changes: String? get() {
        if (warning != null || row == null) return null
        val revision = row.revision ?: return null
        val before = revision.before ?: return "First seen on this phone at ${revision.at.checkedAt(now)}."
        val after = mergeOutages(row.intervals)
        val removed = before - after.toSet()
        val added = after - before.toSet()
        fun describe(i: OutageInterval) = (if (i.kind == OutageKind.POSSIBLE) "Possible" else "Planned") +
            " ${i.start.clock()} to ${i.end.atEnd(date)}"
        val delta = when {
            removed.size == 1 && added.size == 1 -> {
                val old = removed.single()
                val new = added.single()
                val a = if (old.kind == OutageKind.PLANNED) "Planned outage" else "Possible outage"
                when {
                    old.kind != new.kind -> "${describe(old)} changed to ${describe(new).lowercase()}."
                    old.end == new.end -> "$a now starts at ${new.start.clock()} instead of ${old.start.clock()}."
                    old.start == new.start -> "$a now ends at ${new.end.atEnd(date)} instead of ${old.end.atEnd(date)}."
                    else -> "$a moved from ${old.start.clock()}-${old.end.atEnd(date)} to ${new.start.clock()}-${new.end.atEnd(date)}."
                }
            }
            else -> listOfNotNull(
                removed.takeIf { it.isNotEmpty() }?.let { "Removed " + it.joinToString { i -> describe(i).lowercase() } },
                added.takeIf { it.isNotEmpty() }?.let { "Added " + it.joinToString { i -> describe(i).lowercase() } },
            ).joinToString(". ", postfix = ".")
        }
        return "${revision.at.checkedAt(now)} · $delta"
    }

    private val gap by lazy {
        // The next whole minute avoids promising 30 minutes when only 29 and a few seconds remain.
        val floor = from.truncatedTo(ChronoUnit.MINUTES)
        val start = if (from == floor) from else floor.plusSeconds(60)
        chargingGap(start, until, active, slots)
    }
    val afterClass: String? get() = gap?.takeIf { free ->
        canPlan && slots.any { it.end == free.from } && active.isNotEmpty()
    }?.let { "Free after class · ${it.from.clock()} to ${it.to.atEnd(date)}" }
    val charge: String get() {
        warning?.let { return it }
        if (schedule.gridFailure != null) return "Grid updates are unavailable. Check Power before planning."
        val free = gap ?: return "No 30 min gap between classes and listed outages."
        val reason = when {
            slots.any { it.end == free.from } -> "Your class ends at ${free.from.clock()}. No outages listed during this break."
            inTerm -> "No classes or outages listed in this window."
            else -> "No outages listed in this window."
        }
        return "${free.from.clock()} to ${free.to.atEnd(date)} · ${free.length.words()}. $reason"
    }

    val lessons: String get() {
        if (slots.isEmpty()) return classSummary
        return slots.joinToString("\n") { slot ->
            val room = slot.lesson.room.takeIf { it.isNotBlank() }?.let { " · Room $it" }.orEmpty()
            "${slot.start.clock()} to ${slot.end.clock()} · ${slot.lesson.kind.label}$room"
        }
    }

    val conflicts: String get() {
        warning?.let { return it }
        if (slots.isEmpty()) return classSummary
        if (overlaps.isEmpty()) return "No planned outages overlap your listed classes."
        return overlaps.joinToString("\n") { (s, length) ->
            "${s.start.clock()} ${s.lesson.kind.label.lowercase()} · ${length.words()}${if (s.start < from) " remaining" else ""}"
        }
    }

    val power: String get() {
        warning?.let { return it }
        return active.joinToString("\n") {
            val kind = if (it.kind == OutageKind.POSSIBLE) "Possible" else "Planned"
            "$kind · ${it.start.clock()} to ${it.end.atEnd(date)}"
        }.ifEmpty { powerSummary }
    }
    val changed get() = warning == null && row?.revision?.before != null
    val hasOverlap get() = warning == null && overlaps.isNotEmpty()
    val canPlan get() = warning == null && schedule.gridFailure == null
    val hasClasses get() = slots.isNotEmpty()
    val changeAnswer get() = changes ?: warning ?: "No change recorded on this phone for this day."
}

internal fun weekInsight(state: ScheduleState, withBestDay: Boolean = false): String {
    val queue = state.settings?.queue ?: return "Choose a subqueue to compare weeks."
    if (state.archive == Load.Loading) return "Reading schedule history."
    if (state.archive is Load.Failed) return "Schedule history is unavailable."
    val today = state.now.atZone(outageZone).toLocalDate()
    val days = state.past.filter { it.queue == queue && !it.manual && it.date in today.minusDays(15)..today.minusDays(1) }
        .associateBy { it.date }
    fun total(date: LocalDate): Duration? {
        val day = days[date] ?: return null
        val a = date.atStartOfDay(outageZone).toInstant()
        val b = date.plusDays(1).atStartOfDay(outageZone).toInstant()
        return mergeOutages(day.intervals + days[date.minusDays(1)]?.intervals.orEmpty()).planned()
            .filter { it.start < b && it.end > a }
            .map { it.copy(start = maxOf(a, it.start), end = minOf(b, it.end)) }.length()
    }
    val recentDays = (1L..7L).map { today.minusDays(it) }.mapNotNull { day -> total(day)?.let { day to it } }
    val recent = recentDays.map { it.second }
    val older = (8L..14L).mapNotNull { total(today.minusDays(it)) }
    if (recent.isEmpty()) return "No published schedules saved for the past 7 days."
    val current = recent.fold(Duration.ZERO, Duration::plus)
    fun Duration.hours() = if (isZero) "0 h" else if (toHours() >= 24) hm() else words()
    val coverage = if (recent.size < 7) "across ${recent.size} of 7 days" else "in the last 7 days"
    val least = recent.min()
    val best = recentDays.filter { it.second == least }.sortedBy { it.first }
    val bestText = when {
        !withBestDay || recent.size < 7 -> ""
        best.size == 7 -> " All 7 days had the same planned duration."
        else -> " Fewest planned hours on ${best.joinToString { it.first.format(shortDayFormat) }} (${least.hours()})."
    }
    val summary = "${current.hours()} of planned outages $coverage.$bestText"
    if (recent.size < 7 || older.size < 7) return summary
    val delta = current - older.fold(Duration.ZERO, Duration::plus)
    return summary + if (delta.isZero) " Same as the previous week."
        else " ${delta.abs().hours()} ${if (delta.isNegative) "less" else "more"} than the previous week."
}
