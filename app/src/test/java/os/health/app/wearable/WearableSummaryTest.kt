package os.health.app.wearable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import os.health.app.data.ObservationEntity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class WearableSummaryTest {
    private fun o(metric: String, v: Double, start: String, end: String = start, payload: String = "{}", id: String = metric + start) =
        ObservationEntity(id, "v", metric, v, "", LocalDateTime.parse(start).toInstant(ZoneOffset.UTC).toEpochMilli(),
            LocalDateTime.parse(end).toInstant(ZoneOffset.UTC).toEpochMilli(), 0, "com.fitbit.FitbitMobile", id, 0, payload, 0)

    @Test fun sleepAcrossMidnightCountsForTheMorningAndMissingIsNotZero() {
        val rows = WearableSummary.daily(listOf(
            o("SLEEP", 420.0, "2026-12-13T23:30", "2026-12-14T07:30", "{\"awake\":40,\"deep\":80}"),
            o("RESTING_HR", 58.0, "2026-12-14T08:00"), o("RESTING_HR", 60.0, "2026-12-14T20:00"),
            o("STEPS", 8000.0, "2026-12-14T00:00"),
        ), LocalDate.parse("2026-12-15"), 3)
        val d14 = rows.single { it.date == LocalDate.parse("2026-12-14") }
        assertEquals(420, d14.sleepMin); assertEquals(40, d14.awakeMin); assertEquals(59, d14.restingHr); assertEquals(8000, d14.steps)
        val d15 = rows.single { it.date == LocalDate.parse("2026-12-15") }
        assertNull(d15.sleepMin); assertNull(d15.steps) // no watch data is shown as missing
        assertEquals(1, WearableSummary.coverage(rows).single { it.metric == "SLEEP" }.daysWithData)
        assertEquals(listOf("com.fitbit.FitbitMobile"), WearableSummary.origins(listOf(o("SLEEP", 1.0, "2026-12-14T00:00"))))
    }
}
