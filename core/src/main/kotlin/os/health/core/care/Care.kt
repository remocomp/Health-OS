package os.health.core.care

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

enum class CareOrigin { USER_SCHEDULE, CLINICIAN_INSTRUCTION, GUIDELINE_SUGGESTION }

enum class CareStatus { UNSCHEDULED, SCHEDULED, DUE, SNOOZED, DONE }

data class CareItem(
    val id: String,
    val title: String,
    val origin: CareOrigin,
    /** Tests this item is completed by, e.g. ["LDL","HDL"]. Empty for visits. */
    val requiredAnalytes: Set<String> = emptySet(),
    val due: LocalDate?,
    val recurrenceMonths: Int? = null,
    val snoozedUntil: LocalDate? = null,
    val done: Boolean = false,
    /** Recurring reminders need explicit approval; nothing is scheduled from inference. */
    val approved: Boolean = false,
)

object CareSchedule {
    /** Calendar months, clamped to the end of shorter months (Aug 31 + 6 months = Feb 28/29). */
    fun addMonths(from: LocalDate, months: Int): LocalDate = from.plusMonths(months.toLong()) // java.time clamps

    fun addWeeks(from: LocalDate, weeks: Int): LocalDate = from.plusWeeks(weeks.toLong())

    /** No due date means "no record yet": never overdue, never a reminder. */
    fun status(item: CareItem, today: LocalDate): CareStatus = when {
        item.done -> CareStatus.DONE
        item.due == null -> CareStatus.UNSCHEDULED
        item.snoozedUntil != null && today.isBefore(item.snoozedUntil) -> CareStatus.SNOOZED
        !today.isBefore(item.due) -> CareStatus.DUE
        else -> CareStatus.SCHEDULED
    }

    /** One local reminder on the due date at a fixed local hour, or the snooze date. */
    fun reminderTime(item: CareItem, zone: ZoneId, hour: Int = 9): ZonedDateTime? {
        if (item.done || !item.approved) return null
        val day = item.snoozedUntil ?: item.due ?: return null
        return ZonedDateTime.of(day, LocalTime.of(hour, 0), zone)
    }

    /**
     * Which open items a newly verified report completes. An item closes only when every test it
     * needs is present; a partial panel closes nothing.
     */
    fun completedBy(items: List<CareItem>, analytesInReport: Set<String>): List<CareItem> =
        items.filter { !it.done && it.requiredAnalytes.isNotEmpty() && analytesInReport.containsAll(it.requiredAnalytes) }
}
