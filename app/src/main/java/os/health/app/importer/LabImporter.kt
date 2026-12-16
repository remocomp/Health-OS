package os.health.app.importer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import os.health.app.data.BatchEntity
import os.health.app.data.LabReportEntity
import os.health.app.data.LabResultEntity
import os.health.app.data.SourceEntity
import os.health.app.vault.Vault
import os.health.core.importer.ImportManifest
import os.health.core.importer.ManifestValidator
import os.health.core.importer.RowClassifier
import os.health.core.importer.ValidationOutcome
import os.health.core.labs.Analytes
import os.health.core.crypto.VaultCrypto
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.util.UUID
import java.util.zip.ZipInputStream

@Serializable
data class FailedItem(val documentId: String?, val name: String?, val reason: String)

@Serializable
data class BatchSummary(
    val documents: Int,
    val completed: Int,
    val failed: List<FailedItem>,
    val duplicateDocuments: Int,
    val pendingOriginals: Int,
    val firstDate: String?,
    val lastDate: String?,
    val undatedDocuments: Int,
    val uniqueMarkers: Int,
    val results: Int,
    val reliable: Int,
    val needsReview: Int,
    val duplicateRows: Int,
    val conflicts: Int,
)

sealed interface StageResult {
    data class Staged(val batchId: String, val summary: BatchSummary) : StageResult
    data class Rejected(val errors: List<String>) : StageResult
}

/**
 * Lab intake through the HealthOS_Import manifest, as a ZIP with originals or as a bare JSON
 * (originals then marked pending). Everything is staged first; nothing reaches analysis until
 * the user confirms ownership and commits. Re-running the same file adds nothing.
 */
class LabImporter(private val vault: Vault, private val now: () -> Long = System::currentTimeMillis) {

    companion object {
        const val MANIFEST_NAME = "HealthOS_Import.json"
        const val MAX_ENTRIES = 300
        const val MAX_ENTRY_BYTES = 40L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 250L * 1024 * 1024
        private val archiveExt = setOf("zip", "gz", "tgz", "7z", "rar", "tar", "jar", "apk", "xz", "bz2")
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    }

    class UnsafeArchive(msg: String) : Exception(msg)

    /** Reads a ZIP defensively: counts real bytes (never trusts headers) and refuses bombs and nesting. */
    fun readZip(input: InputStream): Pair<Map<String, ByteArray>, List<FailedItem>> {
        val files = linkedMapOf<String, ByteArray>()
        val failed = mutableListOf<FailedItem>()
        var total = 0L; var count = 0
        ZipInputStream(input).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                if (++count > MAX_ENTRIES) throw UnsafeArchive("more than $MAX_ENTRIES files")
                if (e.isDirectory) continue
                val name = e.name
                val ext = name.substringAfterLast('.', "").lowercase()
                if (name.split('/').any { it == ".." } || name.startsWith("/") || name.contains('\\') || name.contains('\u0000')) {
                    throw UnsafeArchive("unsafe path in archive")
                }
                if (ext in archiveExt) { failed += FailedItem(null, name, "nested archives are not accepted"); continue }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var entryBytes = 0L
                while (true) {
                    val n = zin.read(buf)
                    if (n < 0) break
                    entryBytes += n; total += n
                    if (entryBytes > MAX_ENTRY_BYTES) throw UnsafeArchive("a file in the archive is larger than 40 MB")
                    if (total > MAX_TOTAL_BYTES) throw UnsafeArchive("archive expands beyond 250 MB")
                    out.write(buf, 0, n)
                }
                if (files.put(name, out.toByteArray()) != null) throw UnsafeArchive("duplicate file name in archive")
            }
        }
        return files to failed
    }

    fun stageZip(input: InputStream): StageResult {
        val (files, failedEntries) = try { readZip(input) } catch (e: UnsafeArchive) {
            return StageResult.Rejected(listOf(e.message ?: "unsafe archive"))
        } catch (e: Exception) {
            return StageResult.Rejected(listOf("not a readable ZIP file"))
        }
        val manifestKey = files.keys.firstOrNull { it == MANIFEST_NAME }
            ?: files.keys.singleOrNull { it.endsWith(".json") && !it.contains('/') }
            ?: return StageResult.Rejected(listOf("the ZIP has no $MANIFEST_NAME at its top level"))
        return stage(files.getValue(manifestKey).decodeToString(), files, failedEntries)
    }

    fun stageJson(text: String): StageResult = stage(text, emptyMap(), emptyList())

    private fun sniff(bytes: ByteArray): String? = when {
        bytes.size > 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte() -> "application/pdf"
        bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() -> "image/png"
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        else -> null
    }

    private fun isEncryptedPdf(bytes: ByteArray): Boolean {
        val tail = String(bytes, maxOf(0, bytes.size - 4096), minOf(4096, bytes.size), Charsets.ISO_8859_1)
        val head = String(bytes, 0, minOf(bytes.size, 1 shl 20), Charsets.ISO_8859_1)
        return tail.contains("/Encrypt") || head.contains("/Encrypt ")
    }

    private fun stage(manifestText: String, files: Map<String, ByteArray>, failedEntries: List<FailedItem>): StageResult {
        val manifest: ImportManifest = when (val v = ManifestValidator.validate(manifestText)) {
            is ValidationOutcome.Invalid -> return StageResult.Rejected(v.errors.map { it.toString() })
            is ValidationOutcome.Valid -> v.manifest
        }
        val db = vault.db
        val dao = db.labs()
        val batchId = UUID.randomUUID().toString()
        val zone = vault.meta.zone
        val failed = failedEntries.toMutableList()
        var completed = 0; var dupDocs = 0; var pending = 0
        var results = 0; var reliable = 0; var review = 0; var dupRows = 0; var conflicts = 0
        val markers = mutableSetOf<String>()
        val dates = mutableListOf<String>()
        var undated = 0

        // Existing comparable rows, to detect overlapping reports without double counting.
        val reportsById = dao.allReports().associateBy { it.id }
        val existing = dao.allResults().filter { it.reviewState in setOf("VERIFIED", "STAGED_RELIABLE", "NEEDS_REVIEW", "CONFLICT") }
            .mapNotNull { r -> reportsById[r.reportId]?.let { rep -> Triple(r, rep.collectedOn, rep) } }
            .toMutableList()

        db.runInTransaction {
            dao.insertBatch(BatchEntity(batchId, vault.id, "LAB_IMPORT", "STAGED", "{}", now()))
            for (doc in manifest.documents) {
                var sourceId: String? = null
                val docPath = doc.path
                if (docPath != null) {
                    val bytes = files[docPath]
                    if (bytes == null) {
                        if (files.isNotEmpty()) { failed += FailedItem(doc.id, docPath, "original file missing from the ZIP"); continue }
                        pending++
                    } else {
                        val mime = sniff(bytes)
                        val ext = docPath.substringAfterLast('.').lowercase()
                        val expected = if (ext == "pdf") "application/pdf" else if (ext == "png") "image/png" else "image/jpeg"
                        if (mime == null || mime != expected) { failed += FailedItem(doc.id, docPath, "file content does not match its type"); continue }
                        if (mime == "application/pdf" && isEncryptedPdf(bytes)) {
                            failed += FailedItem(doc.id, docPath, "password protected PDF: unlock it on the phone, then import again"); continue
                        }
                        val sha = VaultCrypto.sha256Hex(bytes)
                        val dup = dao.sourceByHash(sha)
                        if (dup != null) { dupDocs++; continue } // exact duplicate original: skip
                        sourceId = UUID.randomUUID().toString()
                        val blobId = vault.putBlob(sourceId, bytes)
                        dao.insertSource(SourceEntity(sourceId, vault.id, if (mime == "application/pdf") "PDF" else "IMAGE",
                            sha, blobId, mime, docPath.substringAfterLast('/'), batchId, now(), zone))
                    }
                } else pending++

                val reportId = UUID.randomUUID().toString()
                dao.insertReport(LabReportEntity(reportId, vault.id, batchId, sourceId, doc.id, doc.collectedOn, doc.datePrecision,
                    doc.issuedOn, doc.labName, doc.accession, doc.language, now()))
                val collected = doc.collectedOn
                if (collected != null) dates += collected else undated++
                completed++

                for (row in doc.results) {
                    val c = RowClassifier.classify(doc, row)
                    val nameKey = c.analyte?.code ?: ("raw:" + Analytes.normalizeName(row.rawName))
                    markers += nameKey
                    var state = if (c.reliable) "STAGED_RELIABLE" else "NEEDS_REVIEW"
                    if (doc.collectedOn != null) {
                        // Same test, same draw date, same specimen and a comparable unit = the same measurement.
                        val unitKey = unitCategory(c.analyte?.code, row.unit)
                        val same = existing.filter { (r, d, _) ->
                            d == doc.collectedOn && (r.analyteCode ?: ("raw:" + Analytes.normalizeName(r.rawName))) == nameKey &&
                                (r.specimen ?: "") == (row.specimen ?: "") && unitCategory(r.analyteCode, r.unit) == unitKey
                        }
                        if (same.isNotEmpty()) {
                            val identical = same.any { (r, _, _) -> sameValue(r.decimalValue ?: r.rawValue, row.decimalValue ?: row.rawValue) &&
                                Analytes.normalizeUnit(r.unit) == Analytes.normalizeUnit(row.unit) }
                            if (identical) { dupRows++; continue } // same draw, same value: never double count
                            state = "CONFLICT"; conflicts++
                        }
                    }
                    val entity = LabResultEntity(
                        UUID.randomUUID().toString(), vault.id, reportId, row.page, row.rawRow, row.rawName, row.rawValue,
                        row.qualifier ?: c.value?.qualifier?.symbol, row.decimalValue ?: c.value?.number?.toPlainString(),
                        row.unit, row.referenceText, row.flag, row.specimen, row.method, row.fasting, c.analyte?.code,
                        Analytes.MAPPING_VERSION, state, c.issues.joinToString(",") { it.name }, 1, null, now(), zone,
                    )
                    dao.insertResult(entity)
                    existing += Triple(entity, doc.collectedOn, reportsById[reportId] ?: LabReportEntity(reportId, vault.id, batchId,
                        sourceId, doc.id, doc.collectedOn, doc.datePrecision, null, null, null, null, 0))
                    results++
                    when (state) { "STAGED_RELIABLE" -> reliable++; "NEEDS_REVIEW" -> review++ }
                }
            }
            val sorted = dates.sorted()
            val summary = BatchSummary(manifest.documents.size, completed, failed, dupDocs, pending, sorted.firstOrNull(),
                sorted.lastOrNull(), undated, markers.size, results, reliable, review, dupRows, conflicts)
            dao.updateBatch(dao.batch(batchId)!!.copy(summaryJson = json.encodeToString(BatchSummary.serializer(), summary)))
        }
        return StageResult.Staged(batchId, summary(batchId))
    }

    fun summary(batchId: String): BatchSummary =
        json.decodeFromString(BatchSummary.serializer(), vault.db.labs().batch(batchId)!!.summaryJson)

    private fun unitCategory(code: String?, unit: String?): String {
        val a = code?.let { Analytes.byCode(it) }
        val u = Analytes.normalizeUnit(unit)
        return when {
            a != null && (u == a.canonicalUnit || (u != null && a.conversions.containsKey(u))) -> a.canonicalUnit
            else -> u ?: unit?.trim()?.lowercase().orEmpty()
        }
    }

    private fun sameValue(a: String, b: String): Boolean {
        val x = a.trim().replace(',', '.').toBigDecimalOrNull(); val y = b.trim().replace(',', '.').toBigDecimalOrNull()
        return if (x != null && y != null) x.compareTo(y) == 0 else a.trim().equals(b.trim(), ignoreCase = true)
    }

    /** Ownership confirmed: reliable rows become verified in one action. Review rows stay for review. */
    fun commit(batchId: String) {
        val dao = vault.db.labs()
        vault.db.runInTransaction {
            dao.resultsOfBatch(batchId).filter { it.reviewState == "STAGED_RELIABLE" }
                .forEach { dao.updateResult(it.copy(reviewState = "VERIFIED")) }
            dao.updateBatch(dao.batch(batchId)!!.copy(state = "COMMITTED"))
        }
    }

    /** Rollback by batch: removes its rows, reports, sources and encrypted originals. */
    fun rollback(batchId: String) {
        val dao = vault.db.labs()
        val blobs = dao.sourcesOfBatch(batchId).mapNotNull { it.blobId }
        vault.db.runInTransaction {
            dao.deleteResultsOfBatch(batchId); dao.deleteReportsOfBatch(batchId); dao.deleteSourcesOfBatch(batchId)
            dao.updateBatch(dao.batch(batchId)!!.copy(state = "ROLLED_BACK"))
        }
        blobs.forEach(vault::deleteBlob)
    }
}

private fun String.toBigDecimalOrNull(): BigDecimal? = try { BigDecimal(this) } catch (e: NumberFormatException) { null }
