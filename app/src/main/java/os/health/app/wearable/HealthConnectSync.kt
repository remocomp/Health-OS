package os.health.app.wearable

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import os.health.app.data.ObservationEntity
import os.health.app.data.Repo
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

/**
 * Read-only import from Android Health Connect (where the Google Health / Fitbit app writes).
 * Each type is requested separately; whatever is not granted or not written there is simply
 * reported as missing. Absent data is never treated as zero.
 */
class HealthConnectSync(private val ctx: Context) {

    enum class Metric(val type: KClass<out Record>, val en: String, val he: String) {
        SLEEP(SleepSessionRecord::class, "Sleep", "שינה"),
        RESTING_HR(RestingHeartRateRecord::class, "Resting heart rate", "דופק במנוחה"),
        HRV_RMSSD(HeartRateVariabilityRmssdRecord::class, "Heart rate variability", "שונות דופק (HRV)"),
        STEPS(StepsRecord::class, "Steps", "צעדים"),
        EXERCISE(ExerciseSessionRecord::class, "Workouts", "אימונים"),
        SPO2(OxygenSaturationRecord::class, "Blood oxygen", "רוויית חמצן"),
        RESP_RATE(RespiratoryRateRecord::class, "Breathing rate", "קצב נשימה"),
    }

    val readPermissions: Set<String> = Metric.entries.map { HealthPermission.getReadPermission(it.type) }.toSet()
    val historyPermission = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

    /** SDK_AVAILABLE, SDK_UNAVAILABLE or SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED. */
    fun sdkStatus(): Int = HealthConnectClient.getSdkStatus(ctx)
    fun available() = sdkStatus() == HealthConnectClient.SDK_AVAILABLE
    private val client by lazy { HealthConnectClient.getOrCreate(ctx) }

    suspend fun granted(): Set<String> = if (available()) client.permissionController.getGrantedPermissions() else emptySet()

    fun historySupported(): Boolean = try {
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    } catch (e: Throwable) { false }

    data class Result(val perMetric: Map<Metric, Int>, val days: Long)

    /**
     * Reads the window, upserts by source record id, and removes observations in the window that
     * the source no longer has (deleted or replaced there). Steps come as daily totals from Health
     * Connect's own aggregation, which avoids counting overlapping sources twice.
     */
    suspend fun sync(repo: Repo, firstSync: Boolean): Result {
        val granted = granted()
        val hasHistory = historyPermission in granted && historySupported()
        val days = when { firstSync && hasHistory -> 365L; firstSync -> 30L; else -> 14L }
        val end = Instant.now()
        val start = end.minus(Duration.ofDays(days))
        val dao = repo.db.observations()
        val now = System.currentTimeMillis()
        val counts = mutableMapOf<Metric, Int>()
        val zone = ZoneId.systemDefault()

        fun off(o: ZoneOffset?, at: Instant) = (o ?: zone.rules.getOffset(at)).totalSeconds

        for (m in Metric.entries) {
            if (HealthPermission.getReadPermission(m.type) !in granted) continue
            if (m == Metric.STEPS) {
                val startDay = LocalDate.now(zone).minusDays(days)
                val rows = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(setOf(StepsRecord.COUNT_TOTAL),
                    TimeRangeFilter.between(startDay.atStartOfDay(), LocalDate.now(zone).plusDays(1).atStartOfDay()), Period.ofDays(1)))
                var n = 0
                for (r in rows) {
                    val total = r.result[StepsRecord.COUNT_TOTAL] ?: continue // no data that day: nothing stored, not zero
                    val day = r.startTime.toLocalDate()
                    val s = r.startTime.atZone(zone).toInstant()
                    dao.upsert(ObservationEntity("STEPS:$day", repo.vault.id, "STEPS", total.toDouble(), "steps", s.toEpochMilli(),
                        r.endTime.atZone(zone).toInstant().toEpochMilli(), off(null, s),
                        r.result.dataOrigins.joinToString(",") { it.packageName }, null, now, "{}", now))
                    n++
                }
                counts[m] = n
                continue
            }
            val seen = mutableSetOf<String>()
            var token: String? = null
            do {
                val resp = client.readRecords(ReadRecordsRequest(m.type, TimeRangeFilter.between(start, end), pageSize = 1000, pageToken = token))
                for (rec in resp.records) {
                    val o = toObservation(m, rec, repo.vault.id, now, ::off) ?: continue
                    dao.upsert(o); seen += o.id
                }
                token = resp.pageToken
            } while (token != null)
            // Reconcile deletions inside the window.
            dao.since(start.toEpochMilli()).filter { it.metric == m.name && it.id !in seen }.forEach { dao.delete(it.id) }
            counts[m] = seen.size
        }
        return Result(counts, days)
    }

    private fun toObservation(m: Metric, r: Record, vaultId: String, now: Long, off: (ZoneOffset?, Instant) -> Int): ObservationEntity? {
        val md = r.metadata
        fun obs(value: Double, unit: String, s: Instant, e: Instant, o: ZoneOffset?, payload: Map<String, Any> = emptyMap()) =
            ObservationEntity("${m.name}:${md.id}", vaultId, m.name, value, unit, s.toEpochMilli(), e.toEpochMilli(), off(o, s),
                md.dataOrigin.packageName, md.id, md.lastModifiedTime.toEpochMilli(),
                JsonObject(payload.mapValues { (_, v) -> if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) }).toString(), now)
        return when (r) {
            is SleepSessionRecord -> {
                val stageMin = mutableMapOf<String, Long>()
                r.stages.forEach { st ->
                    val k = when (st.stage) {
                        SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> "awake"
                        SleepSessionRecord.STAGE_TYPE_LIGHT -> "light"
                        SleepSessionRecord.STAGE_TYPE_DEEP -> "deep"
                        SleepSessionRecord.STAGE_TYPE_REM -> "rem"
                        else -> "asleep"
                    }
                    stageMin[k] = (stageMin[k] ?: 0) + Duration.between(st.startTime, st.endTime).toMinutes()
                }
                val total = Duration.between(r.startTime, r.endTime).toMinutes()
                val asleep = if (r.stages.isEmpty()) total else total - (stageMin["awake"] ?: 0)
                obs(asleep.toDouble(), "min", r.startTime, r.endTime, r.startZoneOffset, stageMin + ("inBedMin" to total) + ("hasStages" to r.stages.isNotEmpty()))
            }
            is RestingHeartRateRecord -> obs(r.beatsPerMinute.toDouble(), "bpm", r.time, r.time, r.zoneOffset)
            is HeartRateVariabilityRmssdRecord -> obs(r.heartRateVariabilityMillis, "ms", r.time, r.time, r.zoneOffset)
            is OxygenSaturationRecord -> obs(r.percentage.value, "%", r.time, r.time, r.zoneOffset)
            is RespiratoryRateRecord -> obs(r.rate, "/min", r.time, r.time, r.zoneOffset)
            is ExerciseSessionRecord -> obs(Duration.between(r.startTime, r.endTime).toMinutes().toDouble(), "min", r.startTime, r.endTime,
                r.startZoneOffset, mapOf("type" to r.exerciseType, "title" to (r.title ?: "")))
            else -> null
        }
    }
}
