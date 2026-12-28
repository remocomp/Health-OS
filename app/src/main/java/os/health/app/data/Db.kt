package os.health.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/* Every entity carries id, vaultId, schemaVersion, recordedAt (UTC millis), zone, revision and
 * supersedes where relevant. Event dates are separate from recordedAt. Corrections are new rows
 * that supersede old ones; nothing is overwritten until an explicit delete. */

const val SCHEMA_VERSION = 1

@kotlinx.serialization.Serializable
@Entity(tableName = "batch")
data class BatchEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val kind: String,              // LAB_IMPORT
    val state: String,             // STAGED, COMMITTED, ROLLED_BACK
    val summaryJson: String,
    val recordedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "source", indices = [Index("sha256"), Index("batchId")])
data class SourceEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val type: String,              // PDF, IMAGE, TRANSCRIPT, TYPED
    val sha256: String?,
    val blobId: String?,           // encrypted file name, random, never derived from content
    val mime: String?,
    val displayName: String?,      // kept inside the encrypted database only
    val batchId: String?,
    val recordedAt: Long,
    val zone: String,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "lab_report", indices = [Index("batchId")])
data class LabReportEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val batchId: String,
    val sourceId: String?,         // null while the original is pending
    val manifestDocId: String,
    val collectedOn: String?,
    val datePrecision: String?,
    val issuedOn: String?,
    val labName: String?,
    val accession: String?,
    val language: String?,
    val recordedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "lab_result", indices = [Index("reportId"), Index("analyteCode"), Index("reviewState")])
data class LabResultEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val reportId: String,
    val page: Int,
    val rawRow: String,
    val rawName: String,
    val rawValue: String,
    val qualifier: String?,
    val decimalValue: String?,
    val unit: String?,
    val referenceText: String?,
    val flag: String?,
    val specimen: String?,
    val method: String?,
    val fasting: Boolean?,
    val analyteCode: String?,
    val mappingVersion: String,
    /** STAGED_RELIABLE, NEEDS_REVIEW, VERIFIED, TEXT_ONLY, REJECTED, DUPLICATE, CONFLICT, SUPERSEDED */
    val reviewState: String,
    val issues: String,            // comma separated RowIssue names
    val revision: Int,
    val supersedes: String?,
    val recordedAt: Long,
    val zone: String,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "transcript")
data class TranscriptEntity(
    @PrimaryKey val sourceId: String,
    val vaultId: String,
    val original: String,          // immutable
    val corrected: String?,
    val language: String,
    val capturedAt: Long,
    val zone: String,
    val parserVersion: String,
    val recognizer: String,        // e.g. whisper.cpp base.en q5_1, or "typed"
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "event", indices = [Index("sourceId"), Index("startAt")])
data class EventEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val sourceId: String,
    val kind: String,
    val assertion: String,
    val startAt: Long?,            // event time, UTC millis, independent of recordedAt
    val zone: String,
    val precision: String,
    val assumption: String?,
    val payloadJson: String,
    val spanStart: Int,
    val spanEnd: Int,
    val subjective: Boolean,
    val reviewState: String,       // SAVED, NEEDS_CONFIRMATION
    val confirmReason: String?,
    val deleted: Boolean = false,
    val revision: Int = 1,
    val supersedes: String? = null,
    val recordedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "care_item")
data class CareItemEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val title: String,
    val origin: String,
    val requiredAnalytes: String,  // comma separated
    val due: String?,              // ISO local date
    val recurrenceMonths: Int?,
    val snoozedUntil: String?,
    val done: Boolean,
    val approved: Boolean,
    val evidenceEventId: String?,
    val recordedAt: Long,
    val zone: String,
    val revision: Int = 1,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** A supplement or medicine the person takes or took. Changes are new revisions, never overwrites. */
@kotlinx.serialization.Serializable
@Entity(tableName = "regimen", indices = [Index("nameKey"), Index("sourceId")])
data class RegimenEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val name: String,
    val nameKey: String,
    val kind: String,              // SUPPLEMENT, MEDICATION
    val amount: String?,           // per serving, decimal string; null = not recorded yet
    val unit: String?,
    val schedule: String?,         // as said, e.g. "every night"
    val startDate: String?,        // ISO local date; null = start not recorded
    val startPrecision: String?,   // DAY, APPROXIMATE_DAY
    val stopDate: String?,
    val stopReason: String?,
    val purpose: String?,
    /** ACTIVE, STOPPED, SUPERSEDED, DELETED */
    val status: String,
    /** REPORTED (said, not yet checked) or CONFIRMED (checked against the label) */
    val confirmation: String,
    val sourceId: String?,
    val revision: Int,
    val supersedes: String?,
    val recordedAt: Long,
    val zone: String,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** One wearable observation read from Health Connect. Keyed by the source record, so re-reading upserts. */
@kotlinx.serialization.Serializable
@Entity(tableName = "observation", indices = [Index("metric"), Index("startAt")])
data class ObservationEntity(
    @PrimaryKey val id: String,    // metric:sourceRecordId (or metric:date for daily totals)
    val vaultId: String,
    val metric: String,            // SLEEP, RESTING_HR, HRV_RMSSD, STEPS, EXERCISE, SPO2, RESP_RATE
    val value: Double,
    val unit: String,
    val startAt: Long,
    val endAt: Long,
    val zoneOffsetSeconds: Int,
    val origin: String,            // package that wrote it, e.g. com.fitbit.FitbitMobile
    val sourceRecordId: String?,
    val lastModified: Long,
    val payloadJson: String,       // e.g. sleep stage minutes, exercise type
    val recordedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** The user's own note about a marker (e.g. "taking 5 g creatine since 2023"). Keyed by analyte code or series key. */
@kotlinx.serialization.Serializable
@Entity(tableName = "marker_note")
data class MarkerNoteEntity(
    @PrimaryKey val markerKey: String,
    val vaultId: String,
    val text: String,
    val updatedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** A saved advisor reply: a full review (JSON) or an answer to a question (text). */
@kotlinx.serialization.Serializable
@Entity(tableName = "advisor_report")
data class AdvisorReportEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val kind: String,              // REVIEW, ASK
    val createdAt: Long,
    val provider: String,
    val model: String,
    val question: String?,
    val body: String,
    val contextChars: Int,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** One change the person is testing, with the marker that will show whether it worked. */
@kotlinx.serialization.Serializable
@Entity(tableName = "experiment")
data class ExperimentEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val title: String,
    val change: String,
    val markerKey: String?,
    val startDate: String,
    val retestDate: String?,
    val baseline: String?,
    val status: String,            // ACTIVE, DONE, STOPPED
    val resultNote: String?,
    val createdAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** Small per-vault settings, e.g. the advisor profile. Never secrets (keys live in ProviderStore). */
@kotlinx.serialization.Serializable
@Entity(tableName = "setting")
data class SettingEntity(
    @PrimaryKey val key: String,
    val vaultId: String,
    val value: String,
    val updatedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

// ---------------- training ----------------

/** One A/B program, always the user's own. Three calendar months by default. */
@kotlinx.serialization.Serializable
@Entity(tableName = "training_program")
data class TrainingProgramEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val startDate: String,
    val endDate: String,
    val status: String,            // ACTIVE, ENDED, REPLACED
    val sourceText: String?,
    val analysisJson: String?,
    val analysisModel: String?,
    val reviewJson: String?,
    val createdAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "training_exercise", indices = [Index("programId")])
data class TrainingExerciseEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val programId: String,
    val day: String,               // A, B
    val position: Int,
    val name: String,
    val sets: String?,
    val reps: String?,
    val weightKg: String?,
    val notes: String?,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** Passive history: every time the working weight on the main screen changes. */
@kotlinx.serialization.Serializable
@Entity(tableName = "training_weight", indices = [Index("exerciseId")])
data class TrainingWeightEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val exerciseId: String,
    val date: String,
    val weightKg: String,
    val recordedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

/** START or END of a program: body composition here, exercise measurements in training_measure. */
@kotlinx.serialization.Serializable
@Entity(tableName = "training_checkpoint", indices = [Index("programId")])
data class TrainingCheckpointEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val programId: String,
    val kind: String,
    val date: String,
    val bodyWeights: String?,      // comma separated morning weights, kg
    val bodyFatPct: String?,
    val muscle: String?,
    val muscleUnit: String?,       // kg or %
    val waistCm: String?,
    val photoSourceId: String?,
    val updatedAt: Long,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "training_measure", indices = [Index("checkpointId")])
data class TrainingMeasureEntity(
    @PrimaryKey val id: String,
    val vaultId: String,
    val checkpointId: String,
    val exerciseId: String,
    val weightKg: String?,
    val reps: Int?,
    val rir: Int?,
    val schemaVersion: Int = SCHEMA_VERSION,
)

@Dao
interface TrainingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsertProgram(p: TrainingProgramEntity)
    @Query("SELECT * FROM training_program ORDER BY startDate DESC, createdAt DESC") fun programs(): List<TrainingProgramEntity>
    @Query("SELECT * FROM training_program WHERE id = :id") fun program(id: String): TrainingProgramEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsertExercise(e: TrainingExerciseEntity)
    @Query("SELECT * FROM training_exercise WHERE programId = :programId ORDER BY day, position") fun exercises(programId: String): List<TrainingExerciseEntity>
    @Query("SELECT * FROM training_exercise") fun allExercises(): List<TrainingExerciseEntity>
    @Query("SELECT * FROM training_exercise WHERE id = :id") fun exercise(id: String): TrainingExerciseEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun addWeight(w: TrainingWeightEntity)
    @Query("SELECT * FROM training_weight WHERE exerciseId = :exerciseId ORDER BY date, recordedAt") fun weights(exerciseId: String): List<TrainingWeightEntity>
    @Query("SELECT * FROM training_weight") fun allWeights(): List<TrainingWeightEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsertCheckpoint(c: TrainingCheckpointEntity)
    @Query("SELECT * FROM training_checkpoint WHERE programId = :programId") fun checkpoints(programId: String): List<TrainingCheckpointEntity>
    @Query("SELECT * FROM training_checkpoint") fun allCheckpoints(): List<TrainingCheckpointEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsertMeasure(m: TrainingMeasureEntity)
    @Query("SELECT * FROM training_measure WHERE checkpointId = :checkpointId") fun measures(checkpointId: String): List<TrainingMeasureEntity>
    @Query("SELECT * FROM training_measure") fun allMeasures(): List<TrainingMeasureEntity>
    @Query("DELETE FROM source WHERE id = :id") fun deleteSource(id: String)
}

@Dao
interface AdvisorDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsertReport(r: AdvisorReportEntity)
    @Query("SELECT * FROM advisor_report ORDER BY createdAt DESC") fun reports(): List<AdvisorReportEntity>
    @Query("SELECT * FROM advisor_report WHERE id = :id") fun report(id: String): AdvisorReportEntity?
    @Query("DELETE FROM advisor_report WHERE id = :id") fun deleteReport(id: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsertExperiment(e: ExperimentEntity)
    @Query("SELECT * FROM experiment ORDER BY createdAt DESC") fun experiments(): List<ExperimentEntity>
    @Query("SELECT * FROM experiment WHERE id = :id") fun experiment(id: String): ExperimentEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putSetting(s: SettingEntity)
    @Query("SELECT * FROM setting WHERE `key` = :key") fun setting(key: String): SettingEntity?
    @Query("SELECT * FROM setting") fun settings(): List<SettingEntity>
}

@Dao
interface NoteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsert(n: MarkerNoteEntity)
    @Query("SELECT * FROM marker_note") fun all(): List<MarkerNoteEntity>
    @Query("DELETE FROM marker_note WHERE markerKey = :key") fun delete(key: String)
}

@Dao
interface RegimenDao {
    @Insert fun insert(r: RegimenEntity)
    @Update fun update(r: RegimenEntity)
    @Query("SELECT * FROM regimen") fun all(): List<RegimenEntity>
    @Query("SELECT * FROM regimen WHERE id = :id") fun get(id: String): RegimenEntity?
}

@Dao
interface ObservationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsert(o: ObservationEntity)
    @Query("SELECT * FROM observation WHERE startAt >= :from ORDER BY startAt") fun since(from: Long): List<ObservationEntity>
    @Query("SELECT * FROM observation") fun all(): List<ObservationEntity>
    @Query("DELETE FROM observation WHERE id = :id") fun delete(id: String)
    @Query("SELECT COUNT(*) FROM observation") fun count(): Int
}

@Dao
interface LabDao {
    @Insert fun insertBatch(b: BatchEntity)
    @Update fun updateBatch(b: BatchEntity)
    @Query("SELECT * FROM batch WHERE id = :id") fun batch(id: String): BatchEntity?
    @Query("SELECT * FROM batch WHERE state = 'STAGED' ORDER BY recordedAt DESC") fun stagedBatches(): Flow<List<BatchEntity>>
    @Query("SELECT * FROM batch ORDER BY recordedAt DESC") fun allBatches(): List<BatchEntity>

    @Insert fun insertSource(s: SourceEntity)
    @Query("SELECT * FROM source WHERE id = :id") fun source(id: String): SourceEntity?
    @Query("SELECT * FROM source WHERE sha256 = :sha LIMIT 1") fun sourceByHash(sha: String): SourceEntity?
    @Query("SELECT * FROM source") fun allSources(): List<SourceEntity>
    @Query("DELETE FROM source WHERE batchId = :batchId") fun deleteSourcesOfBatch(batchId: String)
    @Query("SELECT * FROM source WHERE batchId = :batchId") fun sourcesOfBatch(batchId: String): List<SourceEntity>

    @Insert fun insertReport(r: LabReportEntity)
    @Query("SELECT * FROM lab_report WHERE id = :id") fun report(id: String): LabReportEntity?
    @Query("SELECT * FROM lab_report") fun allReports(): List<LabReportEntity>
    @Query("SELECT * FROM lab_report WHERE batchId = :batchId") fun reportsOfBatch(batchId: String): List<LabReportEntity>
    @Query("DELETE FROM lab_report WHERE batchId = :batchId") fun deleteReportsOfBatch(batchId: String)

    @Insert(onConflict = OnConflictStrategy.ABORT) fun insertResult(r: LabResultEntity)
    @Update fun updateResult(r: LabResultEntity)
    @Query("SELECT * FROM lab_result WHERE id = :id") fun result(id: String): LabResultEntity?
    @Query("SELECT * FROM lab_result") fun allResults(): List<LabResultEntity>
    @Query("SELECT * FROM lab_result") fun observeResults(): Flow<List<LabResultEntity>>
    @Query("SELECT * FROM lab_result WHERE reportId IN (SELECT id FROM lab_report WHERE batchId = :batchId)") fun resultsOfBatch(batchId: String): List<LabResultEntity>
    @Query("DELETE FROM lab_result WHERE reportId IN (SELECT id FROM lab_report WHERE batchId = :batchId)") fun deleteResultsOfBatch(batchId: String)
    @Query("SELECT * FROM lab_report") fun observeReports(): Flow<List<LabReportEntity>>
}

@Dao
interface EventDao {
    @Insert fun insertSource(s: SourceEntity)
    @Insert fun insertTranscript(t: TranscriptEntity)
    @Query("SELECT * FROM transcript WHERE sourceId = :id") fun transcript(id: String): TranscriptEntity?
    @Query("SELECT * FROM transcript") fun allTranscripts(): List<TranscriptEntity>
    @Insert fun insertEvent(e: EventEntity)
    @Update fun updateEvent(e: EventEntity)
    @Query("SELECT * FROM event WHERE deleted = 0 ORDER BY startAt DESC") fun observeEvents(): Flow<List<EventEntity>>
    @Query("SELECT * FROM event") fun allEvents(): List<EventEntity>
    @Query("SELECT * FROM event WHERE sourceId = :sourceId") fun eventsOfSource(sourceId: String): List<EventEntity>
    @Query("UPDATE event SET deleted = :deleted WHERE sourceId = :sourceId") fun setDeletedForSource(sourceId: String, deleted: Boolean)
}

@Dao
interface CareDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun upsert(c: CareItemEntity)
    @Query("SELECT * FROM care_item ORDER BY due") fun observe(): Flow<List<CareItemEntity>>
    @Query("SELECT * FROM care_item") fun all(): List<CareItemEntity>
    @Query("SELECT * FROM care_item WHERE id = :id") fun item(id: String): CareItemEntity?
    @Query("DELETE FROM care_item WHERE id = :id") fun delete(id: String)
}

@Database(
    entities = [BatchEntity::class, SourceEntity::class, LabReportEntity::class, LabResultEntity::class,
        TranscriptEntity::class, EventEntity::class, CareItemEntity::class, RegimenEntity::class, ObservationEntity::class, MarkerNoteEntity::class, AdvisorReportEntity::class, ExperimentEntity::class, SettingEntity::class,
        TrainingProgramEntity::class, TrainingExerciseEntity::class, TrainingWeightEntity::class, TrainingCheckpointEntity::class, TrainingMeasureEntity::class],
    version = 5,
    exportSchema = false,
)
abstract class HealthDb : RoomDatabase() {
    abstract fun labs(): LabDao
    abstract fun events(): EventDao
    abstract fun care(): CareDao
    abstract fun regimens(): RegimenDao
    abstract fun observations(): ObservationDao
    abstract fun notes(): NoteDao
    abstract fun advisor(): AdvisorDao
    abstract fun training(): TrainingDao

    @Transaction
    open fun inTx(block: () -> Unit) = block()

    companion object {
        fun open(context: Context, name: String, passphrase: ByteArray): HealthDb {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, HealthDb::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addMigrations(*MIGRATIONS)
                .build()
        }

        fun inMemory(context: Context): HealthDb =
            Room.inMemoryDatabaseBuilder(context, HealthDb::class.java).allowMainThreadQueries().build()
    }
}
