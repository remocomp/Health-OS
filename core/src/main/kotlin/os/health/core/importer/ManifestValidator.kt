package os.health.core.importer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

data class FieldError(val path: String, val message: String) {
    override fun toString() = "$path: $message"
}

sealed interface ValidationOutcome {
    data class Valid(val manifest: ImportManifest) : ValidationOutcome
    data class Invalid(val errors: List<FieldError>) : ValidationOutcome
}

/**
 * Strict validator for HealthOS_Import.json v1. It works on the raw JSON tree first, so that
 * every problem is reported with its exact field path, and only then decodes.
 */
object ManifestValidator {
    const val SUPPORTED_MAJOR = 1
    const val MAX_DOCUMENTS = 500
    const val MAX_RESULTS_PER_DOCUMENT = 2000
    const val MAX_STRING = 4000

    private val rootKeys = setOf("schemaVersion", "documents")
    private val documentKeys = setOf(
        "id", "path", "language", "collectedOn", "datePrecision", "issuedOn",
        "labName", "accession", "results",
    )
    private val resultKeys = setOf(
        "page", "rawRow", "rawName", "rawValue", "qualifier", "decimalValue", "unit",
        "referenceText", "flag", "specimen", "method", "fasting",
    )

    /** Keys that would let imported data grant itself trust. Always rejected, anywhere. */
    private val forbiddenKeys = setOf(
        "reviewState", "approved", "verified", "status", "account", "accountId", "vaultId",
        "owner", "patient", "patientName", "patientId", "script", "scripts", "url", "href",
        "uri", "sha256", "hash",
    )

    val languages = setOf("he", "en", "pt")
    val precisions = setOf("day", "month", "year")
    val qualifiers = setOf("=", "<", "<=", ">", ">=")

    private val json = Json { ignoreUnknownKeys = false }

    fun validate(text: String): ValidationOutcome {
        val errors = mutableListOf<FieldError>()
        val root: JsonElement = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            return ValidationOutcome.Invalid(listOf(FieldError("$", "not valid JSON")))
        }
        if (root !is JsonObject) return ValidationOutcome.Invalid(listOf(FieldError("$", "must be an object")))

        checkKeys(root, rootKeys, "$", errors)
        val version = (root["schemaVersion"] as? JsonPrimitive)?.intOrNull
        when {
            version == null -> errors += FieldError("$.schemaVersion", "required integer")
            version != SUPPORTED_MAJOR -> errors += FieldError(
                "$.schemaVersion", "unsupported major version $version (supported: $SUPPORTED_MAJOR)",
            )
        }
        val docs = root["documents"]
        if (docs !is JsonArray) {
            errors += FieldError("$.documents", "required array")
            return ValidationOutcome.Invalid(errors)
        }
        if (docs.isEmpty()) errors += FieldError("$.documents", "must contain at least one document")
        if (docs.size > MAX_DOCUMENTS) errors += FieldError("$.documents", "more than $MAX_DOCUMENTS documents")

        val seenIds = mutableSetOf<String>()
        val seenPaths = mutableSetOf<String>()
        docs.forEachIndexed { i, d -> validateDocument(d, "$.documents[$i]", seenIds, seenPaths, errors) }

        if (errors.isNotEmpty()) return ValidationOutcome.Invalid(errors)
        return try {
            ValidationOutcome.Valid(json.decodeFromString(ImportManifest.serializer(), text))
        } catch (e: Exception) {
            ValidationOutcome.Invalid(listOf(FieldError("$", "could not decode: ${e.message?.take(200)}")))
        }
    }

    private fun validateDocument(
        d: JsonElement, p: String, ids: MutableSet<String>, paths: MutableSet<String>,
        errors: MutableList<FieldError>,
    ) {
        if (d !is JsonObject) { errors += FieldError(p, "must be an object"); return }
        checkKeys(d, documentKeys, p, errors)
        val id = requiredString(d, "id", p, errors)
        if (id != null && !ids.add(id)) errors += FieldError("$p.id", "duplicate document id '$id'")

        optionalString(d, "path", p, errors)?.let { path ->
            safePathProblem(path)?.let { errors += FieldError("$p.path", it) }
            if (!paths.add(path)) errors += FieldError("$p.path", "two documents point to the same file")
        }
        optionalString(d, "language", p, errors)?.let {
            if (it !in languages) errors += FieldError("$p.language", "must be one of $languages")
        }
        val precision = optionalString(d, "datePrecision", p, errors)
        if (precision != null && precision !in precisions) {
            errors += FieldError("$p.datePrecision", "must be one of $precisions")
        }
        optionalString(d, "collectedOn", p, errors)?.let { date ->
            if (precision == null) errors += FieldError("$p.datePrecision", "required when collectedOn is set")
            else dateProblem(date, precision)?.let { errors += FieldError("$p.collectedOn", it) }
        }
        optionalString(d, "issuedOn", p, errors)?.let { date ->
            dateProblem(date, "day")?.let { errors += FieldError("$p.issuedOn", it) }
        }
        optionalString(d, "labName", p, errors)
        optionalString(d, "accession", p, errors)

        val results = d["results"]
        if (results != null && results !is JsonNull) {
            if (results !is JsonArray) { errors += FieldError("$p.results", "must be an array"); return }
            if (results.size > MAX_RESULTS_PER_DOCUMENT) errors += FieldError("$p.results", "too many rows")
            results.forEachIndexed { j, r -> validateResult(r, "$p.results[$j]", errors) }
        }
    }

    private fun validateResult(r: JsonElement, p: String, errors: MutableList<FieldError>) {
        if (r !is JsonObject) { errors += FieldError(p, "must be an object"); return }
        checkKeys(r, resultKeys, p, errors)
        val page = (r["page"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        if (page == null) errors += FieldError("$p.page", "required integer")
        else if (page < 1) errors += FieldError("$p.page", "pages are 1-based")
        requiredString(r, "rawRow", p, errors)
        requiredString(r, "rawName", p, errors)
        requiredString(r, "rawValue", p, errors)
        optionalString(r, "qualifier", p, errors)?.let {
            if (it !in qualifiers) errors += FieldError("$p.qualifier", "must be one of $qualifiers")
        }
        optionalString(r, "decimalValue", p, errors)?.let {
            if (!Regex("""^-?\d+(\.\d+)?([eE][-+]?\d+)?$""").matches(it)) {
                errors += FieldError("$p.decimalValue", "must be a decimal string with a dot, e.g. \"5.2\"")
            }
        }
        if (r["decimalValue"] is JsonPrimitive && !(r["decimalValue"] as JsonPrimitive).isString && r["decimalValue"] !is JsonNull) {
            errors += FieldError("$p.decimalValue", "must be a string, not a number, to preserve precision")
        }
        listOf("unit", "referenceText", "flag", "specimen", "method").forEach { optionalString(r, it, p, errors) }
        r["fasting"]?.let {
            if (it !is JsonNull && (it as? JsonPrimitive)?.booleanOrNull == null) {
                errors += FieldError("$p.fasting", "must be true, false or null")
            }
        }
    }

    private fun checkKeys(o: JsonObject, allowed: Set<String>, p: String, errors: MutableList<FieldError>) {
        for (k in o.keys) {
            when {
                k in forbiddenKeys -> errors += FieldError("$p.$k", "not accepted from imported data")
                k !in allowed -> errors += FieldError("$p.$k", "unknown field")
            }
        }
    }

    private fun requiredString(o: JsonObject, k: String, p: String, errors: MutableList<FieldError>): String? {
        val v = o[k]
        if (v !is JsonPrimitive || !v.isString || v.content.isBlank()) {
            errors += FieldError("$p.$k", "required non-empty string"); return null
        }
        if (v.content.length > MAX_STRING) { errors += FieldError("$p.$k", "too long"); return null }
        return v.content
    }

    private fun optionalString(o: JsonObject, k: String, p: String, errors: MutableList<FieldError>): String? {
        val v = o[k] ?: return null
        if (v is JsonNull) return null
        if (v !is JsonPrimitive || !v.isString) {
            if (k != "decimalValue") errors += FieldError("$p.$k", "must be a string or null")
            return null
        }
        if (v.content.length > MAX_STRING) { errors += FieldError("$p.$k", "too long"); return null }
        return v.content
    }

    /** Relative path inside the ZIP. Returns a problem description or null when safe. */
    fun safePathProblem(path: String): String? {
        if (path.isBlank()) return "empty path"
        if (path.length > 255) return "path too long"
        if (path.contains('\\')) return "use forward slashes"
        if (path.startsWith("/")) return "absolute paths are not allowed"
        if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(path)) return "URLs and drive letters are not allowed"
        if (path.contains('\u0000')) return "invalid character"
        val parts = path.split('/')
        if (parts.any { it == ".." || it == "." || it.isEmpty() }) return "path must not contain '.', '..' or empty segments"
        val ext = path.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("pdf", "jpg", "jpeg", "png")) return "only pdf, jpg, jpeg and png originals are accepted"
        return null
    }

    fun dateProblem(value: String, precision: String): String? = try {
        when (precision) {
            "day" -> { require(Regex("""^\d{4}-\d{2}-\d{2}$""").matches(value)); LocalDate.parse(value); null }
            "month" -> { require(Regex("""^\d{4}-\d{2}$""").matches(value)); YearMonth.parse(value); null }
            "year" -> { require(Regex("""^\d{4}$""").matches(value)); null }
            else -> "unknown precision"
        }
    } catch (e: IllegalArgumentException) {
        "must match the precision '$precision' (${pattern(precision)})"
    } catch (e: DateTimeParseException) {
        "not a real calendar date"
    }

    private fun pattern(p: String) = when (p) { "day" -> "YYYY-MM-DD"; "month" -> "YYYY-MM"; else -> "YYYY" }
}
