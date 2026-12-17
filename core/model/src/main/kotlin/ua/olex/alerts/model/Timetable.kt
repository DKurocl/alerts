package ua.olex.alerts.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Which weeks a class runs: every week, numerator weeks only or denominator weeks only. */
enum class WeekKind { EVERY, NUMERATOR, DENOMINATOR }

enum class ClassKind(val label: String) { LECTURE("Lecture"), LAB("Lab"), PRACTICE("Practice") }

data class Lesson(val day: Int, val pair: Int, val weeks: WeekKind, val kind: ClassKind, val subject: String, val room: String, val teacher: String) {
    val displaySubject get() = if (BUILT_IN_LESSONS.any { it === this }) englishSubjects[subject] ?: subject else subject
    val displayTeacher get() = if (BUILT_IN_LESSONS.any { it === this }) englishTeachers[teacher] ?: teacher else teacher
}

data class ClassSlot(val date: LocalDate, val lesson: Lesson, val start: Instant, val end: Instant) {
    operator fun contains(time: Instant) = time >= start && time < end
}

/**
 * A semester's timetable as data, so a new one can be imported when the term changes.
 * [numeratorMonday] is any Monday of a numerator week. A Friday that repeats other weekdays in turn
 * (as in the owner's faculty) lists them in [fridayCycle] from [firstFriday]; an empty cycle means
 * Friday has classes of its own (day 5).
 */
data class TimetableData(
    val group: String,
    val termStart: LocalDate,
    val termEnd: LocalDate,
    val numeratorMonday: LocalDate,
    val bells: Map<Int, Pair<LocalTime, LocalTime>>,
    val lessons: List<Lesson>,
    val firstFriday: LocalDate? = null,
    val fridayCycle: List<Int> = emptyList(),
)

class Timetable(val data: TimetableData) {
    val group get() = data.group
    val termStart get() = data.termStart
    val termEnd get() = data.termEnd
    val cycles get() = data.fridayCycle.isNotEmpty() && data.firstFriday != null

    fun inTerm(date: LocalDate) = date in data.termStart..data.termEnd

    /** Numerator or denominator for [date]; [shift] swaps them when the faculty announces a change. */
    fun week(date: LocalDate, shift: Boolean = false): WeekKind {
        val weeks = ChronoUnit.WEEKS.between(data.numeratorMonday, date.with(DayOfWeek.MONDAY))
        val numerator = Math.floorMod(weeks, 2L) == 0L
        return if (numerator != shift) WeekKind.NUMERATOR else WeekKind.DENOMINATOR
    }

    /** Which weekday this Friday repeats ([fridayOffset] moves the cycle), or null when Friday has its own classes. */
    fun fridayRepeats(friday: LocalDate, fridayOffset: Int = 0): Int? {
        val first = data.firstFriday ?: return null
        if (data.fridayCycle.isEmpty()) return null
        val index = Math.floorMod(ChronoUnit.WEEKS.between(first, friday) + fridayOffset, data.fridayCycle.size.toLong()).toInt()
        return data.fridayCycle[index]
    }

    fun slots(date: LocalDate, shift: Boolean = false, fridayOffset: Int = 0): List<ClassSlot> {
        if (!inTerm(date)) return emptyList()
        val day = when (date.dayOfWeek) {
            DayOfWeek.SATURDAY, DayOfWeek.SUNDAY -> return emptyList()
            DayOfWeek.FRIDAY -> fridayRepeats(date, fridayOffset) ?: 5
            else -> date.dayOfWeek.value
        }
        val week = week(date, shift)
        return data.lessons.filter { it.day == day && (it.weeks == WeekKind.EVERY || it.weeks == week) }
            .sortedBy { it.pair }
            .mapNotNull { lesson ->
                val (from, to) = data.bells[lesson.pair] ?: return@mapNotNull null
                ClassSlot(date, lesson, date.atTime(from).atZone(outageZone).toInstant(), date.atTime(to).atZone(outageZone).toInstant())
            }
    }

    /** The class going on at [now], or the next one within three weeks. */
    fun upcoming(now: Instant, shift: Boolean = false, fridayOffset: Int = 0): ClassSlot? {
        val today = now.atZone(outageZone).toLocalDate()
        return (0L until 21L).asSequence().flatMap { slots(today.plusDays(it), shift, fridayOffset) }.firstOrNull { it.end > now }
    }

    /** Monday to Friday of the week that holds [date]. */
    fun weekDays(date: LocalDate): List<LocalDate> = (0L..4L).map { date.with(DayOfWeek.MONDAY).plusDays(it) }

    companion object {
        /** The owner's autumn 2026 timetable (KI2-23-4), used until a timetable is imported. */
        val builtIn: Timetable = Timetable(TimetableData(
            group = "KI2-23-4",
            termStart = LocalDate.of(2026, 9, 1),
            termEnd = LocalDate.of(2026, 12, 20),
            numeratorMonday = LocalDate.of(2026, 9, 14),
            bells = listOf(
                "08:00" to "09:20", "09:35" to "10:55", "11:10" to "12:30", "13:00" to "14:20",
                "14:35" to "15:55", "16:10" to "17:30", "17:45" to "19:05", "19:20" to "20:40",
            ).mapIndexed { index, (from, to) -> index + 1 to (LocalTime.parse(from) to LocalTime.parse(to)) }.toMap(),
            lessons = BUILT_IN_LESSONS,
            firstFriday = LocalDate.of(2026, 9, 4),
            fridayCycle = listOf(1, 2, 3, 4),
        ))
    }
}

private const val NETWORKS = "Компʼютерні мережі, системне адміністрування та кібербезпека"
private const val NEURAL = "Штучні нейронні мережі"
private const val CYBER = "Компʼютерні та кіберфізичні системи"
private const val SYSTEMS = "Системне програмування та Інтернет речей"
private const val PHILOSOPHY = "Філософія"

// Keep the original strings stable for existing calendar UIDs and imports.
private val englishSubjects = mapOf(
    NETWORKS to "Computer Networks, System Administration and Cybersecurity",
    NEURAL to "Artificial Neural Networks",
    CYBER to "Computer and Cyber-Physical Systems",
    SYSTEMS to "Systems Programming and the Internet of Things",
    PHILOSOPHY to "Philosophy",
    "Англійська за професійним спрямуванням" to "English for Professional Purposes",
)

private val englishTeachers = mapOf(
    "Пасічник О.С." to "Pasichnyk O. S.", "Регіда П.Г." to "Rehida P. H.",
    "Атаманюк О.В." to "Atamaniuk O. V.", "Бохонько О.О." to "Bokhonko O. O.",
    "Алексейко В.О." to "Alekseiko V. O.", "Марценков О.І." to "Martsenkov O. I.",
    "Нічепорук А.О." to "Nicheporuk A. O.", "Гапченко О.В." to "Hapchenko O. V.",
)

private val BUILT_IN_LESSONS = listOf(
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
