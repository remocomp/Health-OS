package os.health.core.care

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CareTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun sixMonthsClampsMonthEnd() {
        assertEquals(d("2027-02-28"), CareSchedule.addMonths(d("2026-08-31"), 6))
        assertEquals(d("2028-02-29"), CareSchedule.addMonths(d("2027-08-31"), 6))
        assertEquals(d("2027-06-14"), CareSchedule.addMonths(d("2026-12-14"), 6))
    }

    @Test fun noDueDateIsNeverOverdue() {
        val item = CareItem("1", "Dental cleaning", CareOrigin.USER_SCHEDULE, due = null)
        assertEquals(CareStatus.UNSCHEDULED, CareSchedule.status(item, d("2030-01-01")))
        assertNull(CareSchedule.reminderTime(item.copy(approved = true), ZoneId.of("Europe/Lisbon")))
    }

    @Test fun unapprovedItemsDoNotNotify() {
        val item = CareItem("1", "Dermatology", CareOrigin.USER_SCHEDULE, due = d("2027-01-10"))
        assertNull(CareSchedule.reminderTime(item, ZoneId.of("Europe/Lisbon")))
        assertEquals(9, CareSchedule.reminderTime(item.copy(approved = true), ZoneId.of("Europe/Lisbon"))!!.hour)
    }

    @Test fun snoozeAndDue() {
        val item = CareItem("1", "x", CareOrigin.USER_SCHEDULE, due = d("2027-01-10"))
        assertEquals(CareStatus.SCHEDULED, CareSchedule.status(item, d("2027-01-09")))
        assertEquals(CareStatus.DUE, CareSchedule.status(item, d("2027-01-10")))
        assertEquals(CareStatus.SNOOZED, CareSchedule.status(item.copy(snoozedUntil = d("2027-01-15")), d("2027-01-12")))
    }

    @Test fun partialPanelClosesNothingUnrelated() {
        val lipids = CareItem("l", "Lipid panel", CareOrigin.CLINICIAN_INSTRUCTION, setOf("CHOL", "LDL", "HDL", "TG"), d("2027-01-01"))
        val vitd = CareItem("v", "Vitamin D", CareOrigin.USER_SCHEDULE, setOf("VITD25"), d("2027-01-01"))
        assertEquals(listOf(vitd), CareSchedule.completedBy(listOf(lipids, vitd), setOf("LDL", "HDL", "VITD25")))
    }
}
