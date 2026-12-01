package ua.olex.alerts

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.ClassSlot
import ua.olex.alerts.model.Timetable
import ua.olex.alerts.model.WeekKind
import ua.olex.alerts.model.outageZone
import ua.olex.family.ConnectedChoice
import ua.olex.family.EmptyState
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.GroupTitle
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.SwitchRow
import ua.olex.family.UiTokens
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val shortDate = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private fun DayOfWeek.word() = getDisplayName(TextStyle.FULL, Locale.ENGLISH)
private fun weekdayWord(day: Int) = DayOfWeek.of(day).word()
private fun WeekKind.word() = if (this == WeekKind.NUMERATOR) "Numerator" else "Denominator"
private fun ClassSlot.hours() = "${timeFormat.format(start.atZone(outageZone))}-${timeFormat.format(end.atZone(outageZone))}"
private fun ClassSlot.place() = lesson.room.ifEmpty { "room not announced" }.let { if (lesson.room.isEmpty()) it else "room $it" }

/** "35 min left", "in 40 min", "today at 11:10", "tomorrow at 08:00", "Thursday, 3 Dec at 11:10". */
internal fun classWhen(slot: ClassSlot, now: Instant): String {
    val zone = now.atZone(outageZone)
    val at = timeFormat.format(slot.start.atZone(outageZone))
    return when {
        now in slot -> "${Duration.between(now, slot.end).toMinutes().coerceAtLeast(1)} min left, until ${timeFormat.format(slot.end.atZone(outageZone))}"
        slot.date == zone.toLocalDate() && Duration.between(now, slot.start) < Duration.ofMinutes(90) ->
            "in ${Duration.between(now, slot.start).toMinutes().coerceAtLeast(1)} min"
        slot.date == zone.toLocalDate() -> "today at $at"
        slot.date == zone.toLocalDate().plusDays(1) -> "tomorrow at $at"
        else -> "${slot.date.dayOfWeek.word()}, ${slot.date.format(shortDate)} at $at"
    }
}

@Composable
internal fun ClassesScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val settings = state.schedule.settings
    val shift = settings?.weekShift == true
    val offset = settings?.fridayOffset ?: 0
    val now = state.schedule.now
    val today = now.atZone(outageZone).toLocalDate()
    val week = Timetable.week(today, shift)
    var view by rememberSaveable { mutableIntStateOf(0) }
    PageScaffold("Classes", onBack = null, modifier = modifier, bottomBar = bottomBar) {
        GroupTitle("${today.dayOfWeek.word()}, ${today.format(shortDate)}. ${week.word()} week")
        if (today > Timetable.termEnd) {
            EmptyState(Glyph.SCHEDULE, "The term is over", "The autumn term ended on ${Timetable.termEnd.format(shortDate)}.")
            return@PageScaffold
        }
        val alert = state.air?.states?.get(HOME_OBLAST).let { it == AirAlertState.ACTIVE || it == AirAlertState.PARTIAL }
        NextClass(Timetable.upcoming(now, shift, offset), now, if (view == 0) week else if (view == 1) WeekKind.NUMERATOR else WeekKind.DENOMINATOR, alert, offset)
        ConnectedChoice(listOf("Today", "Numerator", "Denominator"), view, { view = it }, Modifier.fillMaxWidth())
        when (view) {
            0 -> Today(today, now, shift, offset)
            else -> Week(if (view == 1) WeekKind.NUMERATOR else WeekKind.DENOMINATOR, today, shift, offset)
        }
        FridayChoice(today, shift, offset, actions.onFridayOffset)
        FamilyGroup("Settings", listOf(
            { p -> SwitchRow(p, "Class reminders", "10 minutes before, with the room and any air alert", settings?.classReminders != false, onChange = actions.onClassReminders) },
            { p -> SwitchRow(p, "Swap numerator and denominator", "When the faculty changes the week order", shift, onChange = actions.onWeekShift) },
        ))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NextClass(slot: ClassSlot?, now: Instant, week: WeekKind, alert: Boolean, offset: Int) {
    val cs = MaterialTheme.colorScheme
    val paper by animateColorAsState(if (week == WeekKind.NUMERATOR) cs.primaryContainer else cs.tertiaryContainer, label = "Week paper")
    val ink by animateColorAsState(if (week == WeekKind.NUMERATOR) cs.onPrimaryContainer else cs.onTertiaryContainer, label = "Week ink")
    val live = slot != null && now in slot
    val lede = when {
        slot == null -> "Next"
        live -> "Now"
        else -> "Next"
    } + if (slot != null && slot.date.dayOfWeek == DayOfWeek.FRIDAY) ". Friday as ${weekdayWord(Timetable.fridayRepeats(slot.date, offset))}" else ""
    val headline = slot?.lesson?.subject ?: "No more classes this term"
    val words = slot?.let { "${it.lesson.kind.label}, ${it.place()}, ${it.lesson.teacher}" }
    Surface(color = paper, contentColor = ink, shape = RoundedCornerShape(UiTokens.outerCorner),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull(lede, headline, words, slot?.let { classWhen(it, now) }).joinToString(". ")
        }) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(lede, style = MaterialTheme.typography.labelLarge)
            Text(headline, style = MaterialTheme.typography.headlineSmall)
            if (slot != null) {
                Text(words!!, style = MaterialTheme.typography.bodyMedium)
                Text(classWhen(slot, now), style = MaterialTheme.typography.titleMedium)
                if (live) {
                    val done = Duration.between(slot.start, now).toMillis().toFloat() / Duration.between(slot.start, slot.end).toMillis()
                    LinearWavyProgressIndicator(progress = { done.coerceIn(0f, 1f) }, color = ink, trackColor = ink.copy(alpha = 0.22f),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                if (alert && slot.date == now.atZone(outageZone).toLocalDate()) {
                    Text("Air alert in the oblast now", style = MaterialTheme.typography.titleSmall, color = cs.error)
                }
            }
        }
    }
}

@Composable
private fun SlotRows(title: String?, slots: List<ClassSlot>, now: Instant?) {
    FamilyGroup(title, slots.map { slot ->
        { place ->
            FamilyRow(place, slot.lesson.subject, "${slot.hours()}. ${slot.lesson.kind.label}, ${slot.place()}, ${slot.lesson.teacher}",
                enabled = now == null || slot.end > now, highlighted = now != null && now in slot,
                leading = { EntryIcon(Glyph.SCHEDULE) })
        }
    })
}

@Composable
private fun Today(today: LocalDate, now: Instant, shift: Boolean, offset: Int) {
    val slots = Timetable.slots(today, shift, offset)
    if (today.dayOfWeek == DayOfWeek.FRIDAY && Timetable.inTerm(today)) GroupTitle("Friday follows ${weekdayWord(Timetable.fridayRepeats(today, offset))}")
    if (slots.isEmpty()) {
        FamilyRow(RowPlace.Alone, "No classes today", if (Timetable.inTerm(today)) "Enjoy the free day" else "Outside the term")
    } else {
        SlotRows(null, slots, now)
    }
}

@Composable
private fun Week(kind: WeekKind, today: LocalDate, shift: Boolean, offset: Int) {
    // Any Monday of the requested week kind inside the term shows its Monday to Thursday.
    val monday = generateSequence(Timetable.termStart.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))) { it.plusWeeks(1) }
        .first { Timetable.week(it, shift) == kind }
    for (day in 0L until 4L) {
        val date = monday.plusDays(day)
        val slots = Timetable.slots(date, shift, offset)
        if (slots.isEmpty()) {
            FamilyGroup(date.dayOfWeek.word(), listOf { p -> FamilyRow(p, "Free day", null) })
        } else {
            SlotRows(date.dayOfWeek.word(), slots, null)
        }
    }
    val fridays = generateSequence(today.with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY))) { it.plusWeeks(1) }
        .takeWhile { it <= Timetable.termEnd }.take(4).toList()
    if (fridays.isNotEmpty()) FamilyGroup("Fridays", fridays.map { friday ->
        { p ->
            val count = Timetable.slots(friday, shift, offset).size
            FamilyRow(p, "${friday.format(shortDate)} as ${weekdayWord(Timetable.fridayRepeats(friday, offset))}",
                "${Timetable.week(friday, shift).word()}, " + if (count == 1) "1 class" else "$count classes")
        }
    })
}

/** Which weekday the coming Friday follows; picking another moves the whole cycle. */
@Composable
private fun FridayChoice(today: LocalDate, shift: Boolean, offset: Int, onOffset: (Int) -> Unit) {
    val friday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY)).takeIf { Timetable.inTerm(it) } ?: return
    val current = Timetable.fridayRepeats(friday, offset)
    GroupTitle("Friday ${friday.format(shortDate)} follows")
    ConnectedChoice(listOf("Mon", "Tue", "Wed", "Thu"), current - 1, { picked -> onOffset(offset + (picked + 1 - current)) }, Modifier.fillMaxWidth())
    Text("${Timetable.week(friday, shift).word()} week, group ${Timetable.GROUP}", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
}
