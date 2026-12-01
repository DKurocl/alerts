package ua.olex.alerts.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Which weeks a class runs: every week, numerator weeks only or denominator weeks only. */
enum class WeekKind { EVERY, NUMERATOR, DENOMINATOR }

enum class ClassKind(val label: String) { LECTURE("Lecture"), LAB("Lab"), PRACTICE("Practice") }

data class Lesson(val day: Int, val pair: Int, val weeks: WeekKind, val kind: ClassKind, val subject: String, val room: String, val teacher: String)

data class ClassSlot(val date: LocalDate, val lesson: Lesson, val start: Instant, val end: Instant) {
    operator fun contains(time: Instant) = time >= start && time < end
}

/**
 * The owner's group timetable (KI2-23-4, autumn 2026), as in his rozklad page. Monday to Thursday follow the
 * numerator/denominator weeks; each Friday repeats Monday, Tuesday, Wednesday, Thursday in turn.
 */
object Timetable {
    const val GROUP = "KI2-23-4"
    val termStart: LocalDate = LocalDate.of(2026, 9, 1)
    val termEnd: LocalDate = LocalDate.of(2026, 12, 20)
    private val numeratorMonday: LocalDate = LocalDate.of(2026, 9, 14)
    private val firstFriday: LocalDate = LocalDate.of(2026, 9, 4)

    val bells: Map<Int, Pair<LocalTime, LocalTime>> = listOf(
        "08:00" to "09:20", "09:35" to "10:55", "11:10" to "12:30", "13:00" to "14:20",
        "14:35" to "15:55", "16:10" to "17:30", "17:45" to "19:05", "19:20" to "20:40",
    ).mapIndexed { index, (from, to) -> index + 1 to (LocalTime.parse(from) to LocalTime.parse(to)) }.toMap()

    private const val NETWORKS = "Компʼютерні мережі, системне адміністрування та кібербезпека"
    private const val NEURAL = "Штучні нейронні мережі"
    private const val CYBER = "Компʼютерні та кіберфізичні системи"
    private const val SYSTEMS = "Системне програмування та Інтернет речей"
    private const val PHILOSOPHY = "Філософія"

    val lessons: List<Lesson> = listOf(
        Lesson(1, 2, WeekKind.EVERY, ClassKind.PRACTICE, "Англійська за професійним спрямуванням", "4-333", "Пасічник О.С."),
        Lesson(1, 3, WeekKind.NUMERATOR, ClassKind.LAB, NETWORKS, "1-113", "Регіда П.Г."),
        Lesson(1, 3, WeekKind.DENOMINATOR, ClassKind.LECTURE, NETWORKS, "1-210", "Регіда П.Г."),
        Lesson(1, 4, WeekKind.NUMERATOR, ClassKind.LAB, NETWORKS, "1-113", "Регіда П.Г."),
        Lesson(1, 4, WeekKind.DENOMINATOR, ClassKind.PRACTICE, NETWORKS, "1-116", "Регіда П.Г."),
        Lesson(1, 5, WeekKind.NUMERATOR, ClassKind.LAB, NEURAL, "3-217", "Атаманюк О.В."),
        Lesson(1, 6, WeekKind.NUMERATOR, ClassKind.LAB, NEURAL, "3-217", "Атаманюк О.В."),
        Lesson(2, 5, WeekKind.DENOMINATOR, ClassKind.LAB, CYBER, "1-208", "Бохонько О.О."),
        Lesson(2, 6, WeekKind.DENOMINATOR, ClassKind.LAB, CYBER, "1-208", "Бохонько О.О."),
        Lesson(3, 3, WeekKind.EVERY, ClassKind.LECTURE, NEURAL, "1-210", "Алексейко В.О."),
        Lesson(3, 4, WeekKind.EVERY, ClassKind.PRACTICE, NEURAL, "1-101", "Алексейко В.О."),
        Lesson(4, 1, WeekKind.DENOMINATOR, ClassKind.LAB, SYSTEMS, "1-116", "Марценков О.І."),
        Lesson(4, 2, WeekKind.DENOMINATOR, ClassKind.LAB, SYSTEMS, "1-116", "Марценков О.І."),
        Lesson(4, 3, WeekKind.EVERY, ClassKind.LECTURE, CYBER, "1-210", "Нічепорук А.О."),
        Lesson(4, 4, WeekKind.NUMERATOR, ClassKind.LECTURE, SYSTEMS, "1-210", "Нічепорук А.О."),
        Lesson(4, 4, WeekKind.DENOMINATOR, ClassKind.LECTURE, PHILOSOPHY, "", "Гапченко О.В."),
        Lesson(4, 5, WeekKind.EVERY, ClassKind.PRACTICE, PHILOSOPHY, "3-112", "Гапченко О.В."),
    )

    fun inTerm(date: LocalDate) = date in termStart..termEnd

    /** Numerator or denominator for [date]; [shift] swaps them when the faculty announces a change. */
    fun week(date: LocalDate, shift: Boolean = false): WeekKind {
        val weeks = ChronoUnit.WEEKS.between(numeratorMonday, date.with(DayOfWeek.MONDAY))
        val numerator = Math.floorMod(weeks, 2L) == 0L
        return if (numerator != shift) WeekKind.NUMERATOR else WeekKind.DENOMINATOR
    }

    /** Which weekday (1 Monday to 4 Thursday) this Friday repeats; [fridayOffset] moves the cycle. */
    fun fridayRepeats(friday: LocalDate, fridayOffset: Int = 0): Int =
        Math.floorMod(ChronoUnit.WEEKS.between(firstFriday, friday) + fridayOffset, 4L).toInt() + 1

    fun slots(date: LocalDate, shift: Boolean = false, fridayOffset: Int = 0): List<ClassSlot> {
        if (!inTerm(date)) return emptyList()
        val day = when (date.dayOfWeek) {
            DayOfWeek.FRIDAY -> fridayRepeats(date, fridayOffset)
            DayOfWeek.SATURDAY, DayOfWeek.SUNDAY -> return emptyList()
            else -> date.dayOfWeek.value
        }
        val week = week(date, shift)
        return lessons.filter { it.day == day && (it.weeks == WeekKind.EVERY || it.weeks == week) }
            .sortedBy { it.pair }
            .map { lesson ->
                val (from, to) = bells.getValue(lesson.pair)
                ClassSlot(date, lesson, date.atTime(from).atZone(outageZone).toInstant(), date.atTime(to).atZone(outageZone).toInstant())
            }
    }

    /** The class going on at [now], or the next one within three weeks. */
    fun upcoming(now: Instant, shift: Boolean = false, fridayOffset: Int = 0): ClassSlot? {
        val today = now.atZone(outageZone).toLocalDate()
        return (0L until 21L).asSequence().flatMap { slots(today.plusDays(it), shift, fridayOffset) }.firstOrNull { it.end > now }
    }
}
