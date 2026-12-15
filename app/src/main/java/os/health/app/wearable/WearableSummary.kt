package os.health.app.wearable

import os.health.app.data.ObservationEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

/** One local calendar day. Null always means "no data from the watch", never zero. */
data class DayRow(
    val date: LocalDate,
    val sleepMin: Int?, val awakeMin: Int?, val restingHr: Int?, val hrvMs: Int?, val steps: Int?,
    val spo2: Double?, val respRate: Double?, val workoutsMin: Int?,
)

data class Coverage(val metric: String, val daysWithData: Int, val days: Int)

object WearableSummary {
    private fun localDate(epochMs: Long, offsetSec: Int): LocalDate =
        Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(offsetSec)).toLocalDate()

    /** Sleep counts toward the morning it ended; point readings toward their local day. */
    fun daily(obs: List<ObservationEntity>, today: LocalDate, days: Int): List<DayRow> {
        val from = today.minusDays(days.toLong() - 1)
        fun dayOf(o: ObservationEntity) = if (o.metric == "SLEEP" || o.metric == "EXERCISE") localDate(o.endAt, o.zoneOffsetSeconds) else localDate(o.startAt, o.zoneOffsetSeconds)
        val byDay = obs.groupBy(::dayOf)
        return (0 until days).map { i ->
            val d = today.minusDays(i.toLong())
            val list = byDay[d].orEmpty()
            fun m(name: String) = list.filter { it.metric == name }
            val sleep = m("SLEEP")
            DayRow(
                d,
                sleep.takeIf { it.isNotEmpty() }?.sumOf { it.value }?.roundToInt(),
                sleep.takeIf { it.isNotEmpty() }?.sumOf { Regex("\"awake\":(\\d+)").find(it.payloadJson)?.groupValues?.get(1)?.toInt() ?: 0 },
                m("RESTING_HR").takeIf { it.isNotEmpty() }?.map { it.value }?.average()?.roundToInt(),
                m("HRV_RMSSD").takeIf { it.isNotEmpty() }?.map { it.value }?.average()?.roundToInt(),
                m("STEPS").takeIf { it.isNotEmpty() }?.sumOf { it.value }?.roundToInt(),
                m("SPO2").takeIf { it.isNotEmpty() }?.map { it.value }?.average(),
                m("RESP_RATE").takeIf { it.isNotEmpty() }?.map { it.value }?.average(),
                m("EXERCISE").takeIf { it.isNotEmpty() }?.sumOf { it.value }?.roundToInt(),
            )
        }.filter { !it.date.isBefore(from) }
    }

    fun coverage(rows: List<DayRow>): List<Coverage> = listOf(
        Coverage("SLEEP", rows.count { it.sleepMin != null }, rows.size),
        Coverage("RESTING_HR", rows.count { it.restingHr != null }, rows.size),
        Coverage("HRV_RMSSD", rows.count { it.hrvMs != null }, rows.size),
        Coverage("STEPS", rows.count { it.steps != null }, rows.size),
        Coverage("SPO2", rows.count { it.spo2 != null }, rows.size),
        Coverage("RESP_RATE", rows.count { it.respRate != null }, rows.size),
        Coverage("EXERCISE", rows.count { it.workoutsMin != null }, rows.size),
    )

    fun origins(obs: List<ObservationEntity>): List<String> = obs.flatMap { it.origin.split(',') }.filter { it.isNotBlank() }.distinct()

    fun originLabel(pkg: String) = when (pkg) {
        "com.fitbit.FitbitMobile" -> "Fitbit"
        "com.google.android.apps.fitness" -> "Google Fit"
        "com.google.android.apps.healthdata" -> "Health Connect"
        "com.sec.android.app.shealth" -> "Samsung Health"
        else -> pkg
    }
}
