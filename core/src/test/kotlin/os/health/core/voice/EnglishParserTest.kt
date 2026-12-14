package os.health.core.voice

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnglishParserTest {
    private val lisbon = ZoneId.of("Europe/Lisbon")
    private fun at(s: String) = ZonedDateTime.of(LocalDateTime.parse(s), lisbon)
    private fun parse(t: String, when_: String = "2026-12-14T08:30") = EnglishParser.parse(t, at(when_))

    @Test fun coffeeYesterdayAndAwakeningLastNight() {
        val text = "Yesterday at two in the afternoon I drank coffee and last night I woke up at three"
        val r = parse(text)
        val coffee = r.events.single { it.kind == EventKind.CAFFEINE }
        assertEquals(at("2026-12-13T14:00"), coffee.time.at)
        assertEquals("unknown", coffee.payload["caffeineMg"])
        val wake = r.events.single { it.kind == EventKind.SLEEP_AWAKENING }
        assertEquals(at("2026-12-14T03:00"), wake.time.at)
        assertEquals("2026-12-13", wake.payload["sleepEpisodeNightOf"])
        assertEquals("I drank coffee", text.substring(coffee.span).substringAfter("afternoon ").trim())
        assertTrue(text.substring(wake.span).startsWith("last night"))
        assertFalse(r.needsConfirmation)
    }

    @Test fun midnightUsesLocalDatesAcrossDst() {
        // Clocks go back in Lisbon on 25 Oct 2026; "yesterday" is still the previous calendar date.
        val r = parse("yesterday at 2pm I had an espresso", "2026-10-26T00:30")
        assertEquals(at("2026-10-25T14:00"), r.events.single().time.at)
        val r2 = parse("last night I woke up at 1", "2026-03-29T07:00") // spring forward night
        assertEquals(LocalDate.parse("2026-03-29"), r2.events.single().time.at!!.toLocalDate())
    }

    @Test fun cessationIsReportedNotSevenAbstinentDays() {
        val e = parse("I stopped caffeine a week ago").events.single()
        assertEquals(Assertion.CESSATION_REPORTED, e.assertion)
        assertEquals(TimePrecision.APPROXIMATE_DAY, e.time.precision)
        assertEquals(LocalDate.parse("2026-12-07"), e.time.at!!.toLocalDate())
    }

    @Test fun maybeTomorrowIsIntentOnly() {
        val e = parse("maybe I'll stop coffee tomorrow").events.single()
        assertEquals(Assertion.INTENT, e.assertion); assertNull(e.time.at)
    }

    @Test fun negationIsConfirmedNonExposure() {
        val e = parse("no coffee today").events.single()
        assertEquals(Assertion.DID_NOT_OCCUR, e.assertion)
    }

    @Test fun squatAndElbowShareSourceWithoutInference() {
        val r = parse("Squat 95 kilos eight reps and my elbow bothered me again")
        val ex = r.events.single { it.kind == EventKind.EXERCISE }
        assertEquals(mapOf("exercise" to "squat", "load" to "95", "loadUnit" to "kg", "reps" to "8"), ex.payload - "_text")
        val sy = r.events.single { it.kind == EventKind.SYMPTOM }
        assertEquals("elbow", sy.payload["site"]); assertEquals("reported", sy.payload["recurrence"])
        assertFalse("side" in sy.payload); assertFalse("sets" in ex.payload)
        assertEquals(2, r.events.size)
    }

    @Test fun selfCorrectedDoseIsUnresolved() {
        val r = parse("I took five... actually half")
        val e = r.events.single()
        assertEquals(EventKind.SUPPLEMENT_DOSE, e.kind)
        assertEquals("unresolved", e.payload["quantity"])
        assertEquals(ConfirmReason.DOSE_UNRESOLVED, e.confirm)
        assertTrue(r.needsConfirmation)
    }

    @Test fun clearDoseIsSaved() {
        val e = parse("I took 2 capsules of magnesium this morning").events.single()
        assertEquals("2", e.payload["quantity"]); assertEquals("capsules", e.payload["unit"])
        assertEquals("magnesium this morning", e.payload["product"]) // product text kept verbatim for review
        assertNull(e.confirm)
    }

    @Test fun stressAndPoorSleepAreSubjectiveAndLinked() {
        val r = parse("I'm stressed and I slept badly")
        assertEquals(setOf(EventKind.STRESS, EventKind.SLEEP_QUALITY), r.events.map { it.kind }.toSet())
        assertTrue(r.events.all { it.subjective })
        assertEquals("2026-12-13", r.events.single { it.kind == EventKind.SLEEP_QUALITY }.payload["sleepEpisodeNightOf"])
    }

    @Test fun otherPeopleAreNotRecorded() {
        val r = parse("my son has a fever")
        assertTrue(r.events.isEmpty()); assertTrue(r.mentionsOtherPerson)
    }

    @Test fun hygienistVisitAndFollowUp() {
        val r = parse("I was at the hygienist today, come back in six months")
        assertEquals(EventKind.CARE_VISIT, r.events.single().kind)
        assertEquals(6, r.followUp!!.monthsAfter); assertEquals("hygienist", r.followUp!!.visitType)
    }

    @Test fun futureClockTodayIsFlagged() {
        val e = parse("had a coffee at 4", "2026-12-14T10:00").events.single()
        assertEquals("assumed afternoon", e.time.assumption)
        assertEquals(ConfirmReason.AMBIGUOUS_DATE, e.confirm)
    }

    @Test fun unknownTextBecomesANote() {
        val e = parse("feeling like a walk by the sea").events.single()
        assertEquals(EventKind.NOTE, e.kind)
    }

    @Test fun kilosAreNotAClock() {
        val e = parse("deadlift at 120 kg 5 reps").events.single()
        assertEquals("120", e.payload["load"])
    }
}
