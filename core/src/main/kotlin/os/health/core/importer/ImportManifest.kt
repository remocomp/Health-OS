package os.health.core.importer

import kotlinx.serialization.Serializable

/**
 * HealthOS_Import.json v1. Everything here is untrusted input: it is validated by
 * [ManifestValidator] before anything reaches staging, and nothing in it can set
 * review state, ownership or account.
 */
@Serializable
data class ImportManifest(
    val schemaVersion: Int,
    val documents: List<ImportDocument>,
)

@Serializable
data class ImportDocument(
    val id: String,
    val path: String? = null,
    val language: String? = null,
    val collectedOn: String? = null,
    val datePrecision: String? = null,
    val issuedOn: String? = null,
    val labName: String? = null,
    val accession: String? = null,
    val results: List<ImportResult> = emptyList(),
)

@Serializable
data class ImportResult(
    val page: Int,
    val rawRow: String,
    val rawName: String,
    val rawValue: String,
    val qualifier: String? = null,
    val decimalValue: String? = null,
    val unit: String? = null,
    val referenceText: String? = null,
    val flag: String? = null,
    val specimen: String? = null,
    val method: String? = null,
    val fasting: Boolean? = null,
)
