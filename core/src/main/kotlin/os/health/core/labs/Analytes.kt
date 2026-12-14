package os.health.core.labs

import java.math.BigDecimal
import java.math.MathContext
import java.text.Normalizer

/** Affine conversion into the canonical unit: canonical = value * factor + offset. */
data class Conversion(val factor: BigDecimal, val offset: BigDecimal = BigDecimal.ZERO) {
    fun apply(v: BigDecimal): BigDecimal = v.multiply(factor, MC).add(offset, MC)
    companion object { val MC = MathContext(12) }
}

data class Analyte(
    val code: String,
    val nameEn: String,
    val nameHe: String,
    val system: String,
    val canonicalUnit: String,
    /** Other units, already in canonical spelling, that convert with a tested factor. */
    val conversions: Map<String, Conversion>,
    val synonyms: Set<String>,
)

/**
 * Versioned analyte and unit mapping. Matching is exact after normalization: an unknown name
 * stays unmapped and goes to review, it is never fuzzily guessed. Every conversion factor here
 * has its own unit test.
 */
object Analytes {
    const val MAPPING_VERSION = "map-2026.12-1"

    private fun bd(s: String) = BigDecimal(s)
    private fun div(s: String) = Conversion(BigDecimal.ONE.divide(BigDecimal(s), Conversion.MC))

    val all: List<Analyte> = listOf(
        Analyte("GLU", "Glucose", "גלוקוז", "metabolic", "mg/dL",
            mapOf("mmol/L" to Conversion(bd("18.016"))),
            setOf("glucose", "glucose fasting", "fasting glucose", "glicose", "glicemia", "glicemia em jejum",
                "glicose em jejum", "גלוקוז", "גלוקוז בצום", "סוכר", "glu")),
        Analyte("HBA1C", "HbA1c", "המוגלובין מסוכרר", "metabolic", "%",
            mapOf("mmol/mol" to Conversion(bd("0.09148"), bd("2.152"))),
            setOf("hba1c", "hemoglobin a1c", "haemoglobin a1c", "glycated hemoglobin", "hemoglobina glicada",
                "hemoglobina a1c", "hemoglobina glicosilada", "המוגלובין מסוכרר", "a1c")),
        Analyte("CHOL", "Total cholesterol", "כולסטרול כללי", "lipids", "mg/dL",
            mapOf("mmol/L" to Conversion(bd("38.67"))),
            setOf("cholesterol", "total cholesterol", "cholesterol total", "colesterol total", "colesterol",
                "כולסטרול", "כולסטרול כללי", "כולסטרול טוטאלי")),
        Analyte("LDL", "LDL cholesterol", "כולסטרול LDL", "lipids", "mg/dL",
            mapOf("mmol/L" to Conversion(bd("38.67"))),
            setOf("ldl", "ldl cholesterol", "ldl-c", "ldl c", "colesterol ldl", "ldl colesterol",
                "כולסטרול ldl", "ldl כולסטרול")),
        Analyte("HDL", "HDL cholesterol", "כולסטרול HDL", "lipids", "mg/dL",
            mapOf("mmol/L" to Conversion(bd("38.67"))),
            setOf("hdl", "hdl cholesterol", "hdl-c", "hdl c", "colesterol hdl", "hdl colesterol",
                "כולסטרול hdl", "hdl כולסטרול")),
        Analyte("TG", "Triglycerides", "טריגליצרידים", "lipids", "mg/dL",
            mapOf("mmol/L" to Conversion(bd("88.57"))),
            setOf("triglycerides", "triglicerideos", "trigliceridos", "triglicéridos", "טריגליצרידים", "tg")),
        Analyte("CREA", "Creatinine", "קריאטינין", "kidney", "mg/dL",
            mapOf("µmol/L" to div("88.42")),
            setOf("creatinine", "creatinina", "קריאטינין", "creatinine serum")),
        Analyte("VITD25", "Vitamin D (25-OH)", "ויטמין D", "vitamins", "ng/mL",
            mapOf("nmol/L" to div("2.496")),
            setOf("vitamin d", "25-oh vitamin d", "25 oh vitamin d", "vitamin d 25-hydroxy", "25-hydroxyvitamin d",
                "vitamina d", "vitamina d 25-oh", "25-hidroxivitamina d", "25 hidroxivitamina d", "ויטמין d",
                "ויטמין d 25", "ויטמין d3")),
        Analyte("B12", "Vitamin B12", "ויטמין B12", "vitamins", "pg/mL",
            mapOf("pmol/L" to Conversion(bd("1.355"))),
            setOf("vitamin b12", "b12", "vitamina b12", "cianocobalamina", "cobalamin", "ויטמין b12")),
        Analyte("FERRITIN", "Ferritin", "פריטין", "iron", "ng/mL",
            mapOf("µg/L" to Conversion(BigDecimal.ONE)),
            setOf("ferritin", "ferritina", "פריטין")),
        Analyte("HB", "Hemoglobin", "המוגלובין", "blood count", "g/dL",
            mapOf("g/L" to div("10")),
            setOf("hemoglobin", "haemoglobin", "hemoglobina", "המוגלובין", "hgb", "hb")),
        Analyte("TSH", "TSH", "TSH", "thyroid", "mIU/L",
            emptyMap(),
            setOf("tsh", "tirotropina", "tsh tirotropina", "thyrotropin")),
        Analyte("ALT", "ALT", "ALT", "liver", "U/L",
            emptyMap(),
            setOf("alt", "alt gpt", "gpt", "tgp", "alt tgp", "alanina aminotransferase", "alanine aminotransferase")),
        Analyte("AST", "AST", "AST", "liver", "U/L",
            emptyMap(),
            setOf("ast", "ast got", "got", "tgo", "ast tgo", "aspartato aminotransferase", "aspartate aminotransferase")),
    )

    private val bySynonym: Map<String, Analyte> = buildMap {
        for (a in all) for (s in a.synonyms) {
            val key = normalizeName(s)
            val prev = put(key, a)
            check(prev == null || prev === a) { "synonym collision: $s" }
        }
    }

    fun byCode(code: String) = all.firstOrNull { it.code == code }

    fun match(rawName: String): Analyte? = bySynonym[normalizeName(rawName)]

    fun normalizeName(s: String): String {
        val noMarks = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "") // Latin accents and Hebrew niqqud
        return noMarks.lowercase()
            .replace(Regex("""[()\[\]:,;*/]"""), " ")
            .replace(Regex("""\s+-\s+|\s+-|-\s+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private val unitAliases: Map<String, String> = mapOf(
        "mg/dl" to "mg/dL", "mmol/l" to "mmol/L", "umol/l" to "µmol/L", "µmol/l" to "µmol/L",
        "μmol/l" to "µmol/L", "ng/ml" to "ng/mL", "nmol/l" to "nmol/L", "pg/ml" to "pg/mL",
        "pmol/l" to "pmol/L", "g/dl" to "g/dL", "g/l" to "g/L", "%" to "%", "mmol/mol" to "mmol/mol",
        "u/l" to "U/L", "ui/l" to "U/L", "iu/l" to "U/L", "mui/l" to "mIU/L", "miu/l" to "mIU/L",
        "µui/ml" to "mIU/L", "uui/ml" to "mIU/L", "μui/ml" to "mIU/L", "uiu/ml" to "mIU/L",
        "µiu/ml" to "mIU/L", "μiu/ml" to "mIU/L", "ug/l" to "µg/L", "µg/l" to "µg/L", "μg/l" to "µg/L",
    )

    /** Canonical spelling of a unit, or null when it is not one we know. */
    fun normalizeUnit(raw: String?): String? {
        if (raw == null) return null
        val k = raw.trim().lowercase().replace(" ", "")
        return unitAliases[k]
    }

    /**
     * Converts into the analyte's canonical unit, or null when the unit is unknown or has no
     * tested equivalence for this analyte. Null means "keep as a separate series".
     */
    fun toCanonical(analyte: Analyte, value: BigDecimal, unit: String?): BigDecimal? {
        val u = normalizeUnit(unit) ?: return null
        if (u == analyte.canonicalUnit) return value
        return analyte.conversions[u]?.apply(value)
    }
}
