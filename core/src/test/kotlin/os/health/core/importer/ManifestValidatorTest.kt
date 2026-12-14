package os.health.core.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ManifestValidatorTest {
    private val good = """
    {"schemaVersion":1,"documents":[{"id":"d1","path":"originals/sample.pdf","language":"pt",
     "collectedOn":"2024-06-15","datePrecision":"day","results":[{"page":1,"rawRow":"Glicose 91 mg/dL 70–99",
     "rawName":"Glicose","rawValue":"91","qualifier":"=","decimalValue":"91","unit":"mg/dL",
     "referenceText":"70–99","specimen":null,"method":null}]}]}
    """.trimIndent()

    private fun errors(json: String) = (ManifestValidator.validate(json) as ValidationOutcome.Invalid).errors.map { it.toString() }

    @Test fun acceptsSpecExample() { assertIs<ValidationOutcome.Valid>(ManifestValidator.validate(good)) }

    @Test fun rejectsUnsupportedMajorVersion() {
        assertTrue(errors(good.replace("\"schemaVersion\":1", "\"schemaVersion\":2")).any { it.startsWith("$.schemaVersion: unsupported") })
    }

    @Test fun rejectsDuplicateIds() {
        val two = good.replace("\"documents\":[{", "\"documents\":[{\"id\":\"d1\"},{")
        assertTrue(errors(two).any { it == "$.documents[1].id: duplicate document id 'd1'" })
    }

    @Test fun rejectsUnsafePaths() {
        listOf("../x.pdf", "/etc/x.pdf", "https://x.com/a.pdf", "a\\\\b.pdf", "a/./b.pdf", "a//b.pdf", "c:/x.pdf", "x.exe", "x.zip")
            .forEach { p -> assertTrue(ManifestValidator.safePathProblem(p.replace("\\\\", "\\")) != null, p) }
        assertEquals(null, ManifestValidator.safePathProblem("originals/2024/report 1.PDF"))
    }

    @Test fun rejectsInvalidCalendarDates() {
        assertTrue(errors(good.replace("2024-06-15", "2023-02-29")).any { it == "$.documents[0].collectedOn: not a real calendar date" })
        assertTrue(errors(good.replace("2024-06-15", "2024-06")).any { it.startsWith("$.documents[0].collectedOn: must match") })
        assertIs<ValidationOutcome.Valid>(ManifestValidator.validate(good.replace("\"2024-06-15\",\"datePrecision\":\"day\"", "\"2024-06\",\"datePrecision\":\"month\"")))
    }

    @Test fun rejectsSelfGrantedTrust() {
        assertTrue(errors(good.replace("\"id\":\"d1\",", "\"id\":\"d1\",\"reviewState\":\"approved\",")).any { it.contains("reviewState: not accepted") })
        assertTrue(errors(good.replace("\"id\":\"d1\",", "\"id\":\"d1\",\"patientName\":\"X\",")).any { it.contains("patientName: not accepted") })
        assertTrue(errors(good.replace("\"page\":1,", "\"page\":1,\"url\":\"http://a\",")).any { it.contains("url: not accepted") })
    }

    @Test fun requiresRawFieldsAndOneBasedPages() {
        val e = errors(good.replace("\"page\":1", "\"page\":0").replace("\"rawName\":\"Glicose\"", "\"rawName\":\"\""))
        assertTrue(e.contains("$.documents[0].results[0].page: pages are 1-based"))
        assertTrue(e.contains("$.documents[0].results[0].rawName: required non-empty string"))
    }

    @Test fun decimalMustBeDotString() {
        assertTrue(errors(good.replace("\"decimalValue\":\"91\"", "\"decimalValue\":91")).any { it.contains("decimalValue: must be a string") })
        assertTrue(errors(good.replace("\"decimalValue\":\"91\"", "\"decimalValue\":\"9,1\"")).any { it.contains("decimalValue: must be a decimal string") })
    }

    @Test fun rejectsGarbage() {
        assertEquals(listOf("$: not valid JSON"), errors("{nope"))
    }
}

class SchemaFilesTest {
    private fun file(p: String) = java.io.File(System.getProperty("user.dir")).resolve("../docs/import/$p").readText()
    @Test fun schemaAndTemplateAreValidJson() {
        kotlinx.serialization.json.Json.parseToJsonElement(file("HealthOS_Import.v1.schema.json"))
        // The blank template is intentionally incomplete and must be rejected with precise errors, not crash.
        val errors = (ManifestValidator.validate(file("HealthOS_Import.template.json")) as ValidationOutcome.Invalid).errors.map { it.path }
        assertTrue("$.documents[0].results[0].rawRow" in errors)
    }
}
