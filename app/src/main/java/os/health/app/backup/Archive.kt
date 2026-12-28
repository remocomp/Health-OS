package os.health.app.backup

import android.content.Context
import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import os.health.app.data.BatchEntity
import os.health.app.data.CareItemEntity
import os.health.app.data.EventEntity
import os.health.app.data.LabReportEntity
import os.health.app.data.LabResultEntity
import os.health.app.data.SourceEntity
import os.health.app.data.TranscriptEntity
import os.health.app.vault.Vault
import os.health.app.vault.VaultMeta
import os.health.core.crypto.VaultCrypto
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class ArchiveHeader(
    val format: String = "HOS-ARCHIVE",
    val version: Int = 1,
    val vaultId: String,
    val createdAt: Long,
    val dbSchemaVersion: Int,
    val meta: VaultMeta,
)

@Serializable
data class Snapshot(
    val batches: List<BatchEntity>, val sources: List<SourceEntity>, val reports: List<LabReportEntity>,
    val results: List<LabResultEntity>, val transcripts: List<TranscriptEntity>, val events: List<EventEntity>,
    val care: List<CareItemEntity>,
    val regimens: List<os.health.app.data.RegimenEntity> = emptyList(),
    val observations: List<os.health.app.data.ObservationEntity> = emptyList(),
    val notes: List<os.health.app.data.MarkerNoteEntity> = emptyList(),
    val advisorReports: List<os.health.app.data.AdvisorReportEntity> = emptyList(),
    val experiments: List<os.health.app.data.ExperimentEntity> = emptyList(),
    val settings: List<os.health.app.data.SettingEntity> = emptyList(),
    val trainingPrograms: List<os.health.app.data.TrainingProgramEntity> = emptyList(),
    val trainingExercises: List<os.health.app.data.TrainingExerciseEntity> = emptyList(),
    val trainingWeights: List<os.health.app.data.TrainingWeightEntity> = emptyList(),
    val trainingCheckpoints: List<os.health.app.data.TrainingCheckpointEntity> = emptyList(),
    val trainingMeasures: List<os.health.app.data.TrainingMeasureEntity> = emptyList(),
)

@Serializable
data class Integrity(val dataSha256: String, val blobs: Map<String, String>)

/**
 * Independent encrypted archive: everything except audio, caches and credentials. The data and
 * the integrity list are sealed with the vault key; originals stay in their sealed form. The
 * recovery-wrapped keyset is included, the recovery code never is.
 */
object Archive {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun export(ctx: Context, vault: Vault, uri: Uri): Int {
        val db = vault.db
        val snap = Snapshot(db.labs().allBatches(), db.labs().allSources(), db.labs().allReports(), db.labs().allResults(),
            db.events().allTranscripts(), db.events().allEvents(), db.care().all(), db.regimens().all(), db.observations().all(), db.notes().all(), db.advisor().reports(), db.advisor().experiments(), db.advisor().settings(),
            db.training().programs(), db.training().allExercises(), db.training().allWeights(), db.training().allCheckpoints(), db.training().allMeasures())
        val data = VaultCrypto.seal(vault.aead, vault.id, "archive-data", json.encodeToString(Snapshot.serializer(), snap).toByteArray())
        val blobIds = snap.sources.mapNotNull { it.blobId }
        val blobs = blobIds.associateWith { VaultCrypto.sha256Hex(vault.rawBlob(it)) }
        val integrity = VaultCrypto.seal(vault.aead, vault.id, "archive-integrity",
            json.encodeToString(Integrity.serializer(), Integrity(VaultCrypto.sha256Hex(data), blobs)).toByteArray())
        val header = ArchiveHeader(vaultId = vault.id, createdAt = System.currentTimeMillis(), dbSchemaVersion = os.health.app.data.SCHEMA_VERSION, meta = vault.meta)
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
            ZipOutputStream(out).use { z ->
                fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
                put("header.json", json.encodeToString(ArchiveHeader.serializer(), header).toByteArray())
                put("keyset.recovery", vault.recoveryWrappedKeyset())
                put("integrity.bin", integrity)
                put("data.bin", data)
                blobIds.forEach { put("blobs/$it", vault.rawBlob(it)) }
            }
        }
        return snap.sources.size + snap.results.size + snap.events.size + snap.care.size
    }

    class RestoreError(message: String) : Exception(message)

    /** Verifies everything in memory first; only a fully verified archive is installed. */
    fun restore(ctx: Context, uri: Uri, code: String): Vault {
        if (Vault.exists(ctx)) throw RestoreError("This phone already has a vault. Restore is for a clean install.")
        val files = mutableMapOf<String, ByteArray>()
        var total = 0L
        ctx.contentResolver.openInputStream(uri)!!.use { input ->
            ZipInputStream(input).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.name.contains("..") || e.name.startsWith("/")) throw RestoreError("Unsafe archive")
                    val bos = ByteArrayOutputStream(); val buf = ByteArray(65536)
                    while (true) { val n = z.read(buf); if (n < 0) break; total += n
                        if (total > 2_000_000_000L) throw RestoreError("Archive too large"); bos.write(buf, 0, n) }
                    files[e.name] = bos.toByteArray()
                }
            }
        }
        val header = try { json.decodeFromString(ArchiveHeader.serializer(), files["header.json"]!!.decodeToString()) }
            catch (e: Exception) { throw RestoreError("Not a Health OS backup") }
        if (header.format != "HOS-ARCHIVE" || header.version != 1) throw RestoreError("Unsupported backup version")
        if (header.dbSchemaVersion > os.health.app.data.SCHEMA_VERSION) throw RestoreError("Backup is from a newer app version")
        val wrapped = files["keyset.recovery"] ?: throw RestoreError("Backup is incomplete")
        val keyset = try { VaultCrypto.unwrapWithRecoveryCode(wrapped, code, header.vaultId) }
            catch (e: Exception) { throw RestoreError("Recovery code does not match this backup") }
        val aead = VaultCrypto.aead(keyset)
        val data = files["data.bin"] ?: throw RestoreError("Backup is incomplete")
        val integrity = json.decodeFromString(Integrity.serializer(),
            VaultCrypto.open(aead, header.vaultId, "archive-integrity", files["integrity.bin"]!!).decodeToString())
        if (VaultCrypto.sha256Hex(data) != integrity.dataSha256) throw RestoreError("Backup data is corrupted")
        val snap = json.decodeFromString(Snapshot.serializer(), VaultCrypto.open(aead, header.vaultId, "archive-data", data).decodeToString())
        for ((blobId, sha) in integrity.blobs) {
            val b = files["blobs/$blobId"] ?: throw RestoreError("An original file is missing from the backup")
            if (VaultCrypto.sha256Hex(b) != sha) throw RestoreError("An original file is corrupted")
        }
        // Every original must decrypt under its own id: proves links between rows and files.
        for (s in snap.sources) if (s.blobId != null) VaultCrypto.open(aead, header.vaultId, s.id, files["blobs/${s.blobId}"]!!)
        if (snap.results.any { r -> snap.reports.none { it.id == r.reportId } }) throw RestoreError("Backup links are broken")

        val vault = Vault.installRestored(ctx, header.meta, wrapped, code)
        try {
            vault.db.runInTransaction {
                snap.batches.forEach(vault.db.labs()::insertBatch)
                snap.sources.forEach(vault.db.labs()::insertSource)
                snap.reports.forEach(vault.db.labs()::insertReport)
                snap.results.forEach(vault.db.labs()::insertResult)
                snap.transcripts.forEach(vault.db.events()::insertTranscript)
                snap.events.forEach(vault.db.events()::insertEvent)
                snap.care.forEach(vault.db.care()::upsert)
                snap.regimens.forEach(vault.db.regimens()::insert)
                snap.observations.forEach(vault.db.observations()::upsert)
                snap.notes.forEach(vault.db.notes()::upsert)
                snap.advisorReports.forEach(vault.db.advisor()::upsertReport)
                snap.experiments.forEach(vault.db.advisor()::upsertExperiment)
                snap.settings.forEach(vault.db.advisor()::putSetting)
                snap.trainingPrograms.forEach(vault.db.training()::upsertProgram)
                snap.trainingExercises.forEach(vault.db.training()::upsertExercise)
                snap.trainingWeights.forEach(vault.db.training()::addWeight)
                snap.trainingCheckpoints.forEach(vault.db.training()::upsertCheckpoint)
                snap.trainingMeasures.forEach(vault.db.training()::upsertMeasure)
            }
            integrity.blobs.keys.forEach { vault.putRawBlob(it, files.getValue("blobs/$it")) }
        } catch (e: Exception) {
            vault.close(); Vault.root(ctx).deleteRecursively(); ctx.deleteDatabase(Vault.dbName(header.vaultId))
            throw RestoreError("Restore failed and was rolled back")
        }
        return vault
    }
}
