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
    const val MAPPING_VERSION = "map-2026.12-3"

    private fun bd(s: String) = BigDecimal(s)
    private fun div(s: String) = Conversion(BigDecimal.ONE.divide(BigDecimal(s), Conversion.MC))
    private fun a(code: String, en: String, he: String, system: String, unit: String, vararg syn: String) =
        Analyte(code, en, he, system, unit, emptyMap(), syn.toSet())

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
        // ---- added Dec 2026 for the imported Clalit, Cintramédica and Synlab reports ----
        Analyte("FT4", "Free T4", "T4 חופשי", "thyroid", "ng/dL", mapOf("pmol/L" to div("12.87")),
            setOf("t4- free", "t4 free", "f t4 tiroxina livre", "tiroxina livre ft4")),
        a("ALB_PCT", "Albumin (electrophoresis %)", "אלבומין (אלקטרופורזה %)", "proteins", "%", "albumina %"),
        a("A1G", "Alpha-1 globulin", "אלפא 1 גלובולין", "proteins", "g/dL", "alfa 1 globulina"),
        a("A1G_PCT", "Alpha-1 globulin %", "אלפא 1 גלובולין %", "proteins", "%", "alfa 1 globulina %"),
        a("A2G", "Alpha-2 globulin", "אלפא 2 גלובולין", "proteins", "g/dL", "alfa 2 globulina"),
        a("A2G_PCT", "Alpha-2 globulin %", "אלפא 2 גלובולין %", "proteins", "%", "alfa 2 globulina %"),
        a("B1G", "Beta-1 globulin", "בטא 1 גלובולין", "proteins", "g/dL", "beta 1 globulina"),
        a("B1G_PCT", "Beta-1 globulin %", "בטא 1 גלובולין %", "proteins", "%", "beta 1 globulina %"),
        a("B2G", "Beta-2 globulin", "בטא 2 גלובולין", "proteins", "g/dL", "beta 2 globulina"),
        a("B2G_PCT", "Beta-2 globulin %", "בטא 2 גלובולין %", "proteins", "%", "beta 2 globulina %"),
        a("GAMMAG", "Gamma globulin", "גמא גלובולין", "proteins", "g/dL", "gama globulina"),
        a("GAMMAG_PCT", "Gamma globulin %", "גמא גלובולין %", "proteins", "%", "gama globulina %"),
        a("AG_RATIO", "Albumin/globulin ratio", "יחס אלבומין/גלובולין", "proteins", "ratio", "rel.albumina glob.", "relacao albumina globulina"),
        a("WBC", "White blood cells", "תאי דם לבנים", "blood count", "10^9/L", "wbc", "leucocitos", "white blood cells"),
        a("RBC", "Red blood cells", "תאי דם אדומים", "blood count", "10^12/L", "rbc", "eritrocitos"),
        a("HCT", "Hematocrit", "המטוקריט", "blood count", "%", "hct", "hematocrito"),
        a("MCV", "MCV", "MCV", "blood count", "fL", "mcv", "vgm", "vol. glob. medio vgm"),
        a("MCH", "MCH", "MCH", "blood count", "pg", "mch", "hgm", "hgb. glob. media hgm"),
        a("MCHC", "MCHC", "MCHC", "blood count", "g/dL", "mchc", "chgm", "conc. hgb. glob. media chgm"),
        a("RDW", "RDW", "RDW", "blood count", "%", "rdw", "rdw indice distrib. eritrocit."),
        a("PLT", "Platelets", "טסיות", "blood count", "10^9/L", "plt", "plaquetas", "platelets"),
        a("MPV", "MPV", "MPV", "blood count", "fL", "mpv", "vpm vol. plaq. medio"),
        a("PDW", "PDW", "PDW", "blood count", "%", "pdw", "pdw indice distrib. plaq."),
        a("PCT_PLT", "Plateletcrit", "פלטלטוקריט", "blood count", "%", "pct", "plaquetocrito"),
        a("NEUT_ABS", "Neutrophils", "נויטרופילים", "blood count", "10^9/L", "neut.abs", "neutrofilos abs"),
        a("NEUT_PCT", "Neutrophils %", "נויטרופילים %", "blood count", "%", "neut%", "neutrofilos %"),
        a("LYM_ABS", "Lymphocytes", "לימפוציטים", "blood count", "10^9/L", "lymp.abs", "linfocitos abs"),
        a("LYM_PCT", "Lymphocytes %", "לימפוציטים %", "blood count", "%", "lym%", "linfocitos %"),
        a("MONO_ABS", "Monocytes", "מונוציטים", "blood count", "10^9/L", "mono.abs", "monocitos abs"),
        a("MONO_PCT", "Monocytes %", "מונוציטים %", "blood count", "%", "mono%", "monocitos %"),
        a("EOS_ABS", "Eosinophils", "אאוזינופילים", "blood count", "10^9/L", "eos.abs", "eosinofilos abs"),
        a("EOS_PCT", "Eosinophils %", "אאוזינופילים %", "blood count", "%", "eos %", "eosinofilos %"),
        a("BASO_ABS", "Basophils", "בזופילים", "blood count", "10^9/L", "baso abs", "basofilos abs"),
        a("BASO_PCT", "Basophils %", "בזופילים %", "blood count", "%", "baso %", "basofilos %"),
        a("ESR", "ESR", "שקיעת דם", "blood count", "mm/h", "esr", "velocidade de sedimentacao vs"),
        a("UREA", "Urea", "אוריאה", "kidney", "mg/dL", "urea", "ureia"),
        a("URIC", "Uric acid", "חומצה אורית", "kidney", "mg/dL", "uric acid", "acido urico"),
        a("EGFR", "eGFR", "eGFR", "kidney", "mL/min/1.73m²", "gfr estimada ckd-epi 2021"),
        a("CYSC", "Cystatin C", "ציסטטין C", "kidney", "mg/L", "cistatina c"),
        a("NA", "Sodium", "נתרן", "electrolytes", "mmol/L", "sodium", "sodio na+", "sodio"),
        a("K", "Potassium", "אשלגן", "electrolytes", "mmol/L", "potassium", "potassio k+", "potassio"),
        a("CL", "Chloride", "כלוריד", "electrolytes", "mmol/L", "chloride", "cloretos cl-", "cloretos", "cloretos (cl-)"),
        a("CA", "Calcium", "סידן", "electrolytes", "mg/dL", "calcium", "calcio total"),
        a("CA_ION", "Ionized calcium", "סידן מיונן", "electrolytes", "mg/dL", "calcio ionizado"),
        a("PHOS", "Phosphorus", "זרחן", "electrolytes", "mg/dL", "phosphorus", "fosforo"),
        a("MG", "Magnesium", "מגנזיום", "electrolytes", "mg/dL", "magnesium", "magnesio"),
        a("PROT", "Total protein", "חלבון כללי", "proteins", "g/dL", "protein-total", "proteinas totais"),
        a("ALB", "Albumin", "אלבומין", "proteins", "g/dL", "albumin", "albumina"),
        a("GLOB", "Globulin", "גלובולין", "proteins", "g/dL", "globulin"),
        a("NONHDL", "Non-HDL cholesterol", "כולסטרול שאינו HDL", "lipids", "mg/dL", "non-hdl_cholesterol"),
        a("CHOL_HDL_RATIO", "Total/HDL cholesterol ratio", "יחס כולסטרול/HDL", "lipids", "", "razao col.total col.hdl"),
        a("LPA", "Lipoprotein(a)", "ליפופרוטאין(a)", "lipids", "mg/dL", "lipoproteina a lp a", "lipoproteina a"),
        a("APOA1", "Apolipoprotein A", "אפוליפופרוטאין A", "lipids", "mg/dL", "apolipoproteina a"),
        a("APOB", "Apolipoprotein B", "אפוליפופרוטאין B", "lipids", "mg/dL", "apolipoproteina b"),
        a("GGT", "GGT", "GGT", "liver", "U/L", "ggt", "gama glutamil transpeptidase"),
        a("ALP", "Alkaline phosphatase", "פוספטאזה בסיסית", "liver", "U/L", "alk. phosphatase", "fosfatase alcalina"),
        a("LDH", "LDH", "LDH", "liver", "U/L", "ldh"),
        a("CK", "Creatine kinase", "CPK", "muscle", "U/L", "ck-creat.kinase cpk"),
        a("BILI_T", "Bilirubin, total", "בילירובין כללי", "liver", "mg/dL", "bilirubin total", "bilirrubina total"),
        a("BILI_D", "Bilirubin, direct", "בילירובין ישיר", "liver", "mg/dL", "bilirubin-direct", "bilirrubina direta"),
        a("BILI_I", "Bilirubin, indirect", "בילירובין עקיף", "liver", "mg/dL", "bilirrubina indireta"),
        a("IRON", "Iron", "ברזל", "iron", "µg/dL", "iron", "ferro serico"),
        a("TRANSFERRIN", "Transferrin", "טרנספרין", "iron", "mg/dL", "transferrin", "transferrina"),
        a("TIBC", "Total iron binding capacity", "TIBC", "iron", "µg/dL", "capacidade total fixacao ferro"),
        a("TSAT", "Transferrin saturation", "רוויית טרנספרין", "iron", "%", "iron saturation"),
        a("FOLATE", "Folate", "חומצה פולית", "vitamins", "ng/mL", "folic acid", "acido folico", "acido folico folatos"),
        a("FT3", "Free T3", "T3 חופשי", "thyroid", "pg/mL", "f t3 triiodotironina livre"),
        a("RT3", "Reverse T3", "T3 הפוך", "thyroid", "ng/mL", "t3 reversa rt3"),
        a("TPO_AB", "Anti-TPO", "נוגדני TPO", "thyroid", "IU/mL", "anti-peroxidase atpo"),
        a("TG_AB", "Anti-thyroglobulin", "נוגדני תירוגלובולין", "thyroid", "IU/mL", "anti-tiroglobulina atg"),
        a("TESTO", "Testosterone, total", "טסטוסטרון כללי", "hormones", "ng/mL", "testosterone total", "testosterona total"),
        a("TESTO_FREE", "Testosterone, free", "טסטוסטרון חופשי", "hormones", "pg/mL", "testosterona livre"),
        a("SHBG", "SHBG", "SHBG", "hormones", "nmol/L", "shbg", "shbg-globulina ligada as hormonas sexuais"),
        a("FAI", "Free androgen index", "מדד אנדרוגן חופשי", "hormones", "", "free androgen index"),
        a("DHEAS", "DHEA sulphate", "DHEA-S", "hormones", "µg/dL", "dhea sulphate"),
        a("DHEA", "DHEA", "DHEA", "hormones", "ng/mL", "dehidroepiandrosterona dhea"),
        a("CORTISOL", "Cortisol", "קורטיזול", "hormones", "µg/dL", "cortisol-blood", "cortisol manha 7h-10h"),
        a("E2", "Estradiol", "אסטרדיול", "hormones", "pg/mL", "17-beta estradiol e2"),
        a("INSULIN", "Fasting insulin", "אינסולין בצום", "metabolic", "mIU/L", "insulina em jejum"),
        a("IGF1", "IGF-1", "IGF-1", "hormones", "ng/mL", "somatomedina c igf-1"),
        a("HCY", "Homocysteine", "הומוציסטאין", "metabolic", "µmol/L", "homocisteina"),
        a("CRP", "CRP", "CRP", "inflammation", "mg/dL", "c-reactive protein"),
        a("HSCRP", "hs-CRP", "CRP רגיש", "inflammation", "mg/dL", "proteina c reactiva ultrasensivel"),
        a("FIBRINOGEN", "Fibrinogen", "פיברינוגן", "coagulation", "mg/dL", "fibrinogeneo"),
        a("PT_SEC", "Prothrombin time", "זמן פרותרומבין", "coagulation", "s", "tempo de protrombina"),
        a("INR", "INR", "INR", "coagulation", "", "inr international normalised ratio"),
        a("APTT", "aPTT", "aPTT", "coagulation", "s", "tempo tromboplastina parcial-aptt"),
        a("RF", "Rheumatoid factor", "גורם שגרוני", "immunology", "IU/mL", "rheumatoid factor"),
        a("C3", "Complement C3", "משלים C3", "immunology", "mg/dL", "complement c3"),
        a("C4", "Complement C4", "משלים C4", "immunology", "mg/dL", "complement c4"),
        a("TTG_IGA", "Tissue transglutaminase IgA", "נוגדני tTG IgA", "immunology", "U/mL", "transglutaminase_iga"),
    )

    /** Spellings seen in real reports for analytes defined above. Matching stays exact. */
    private val extraSynonyms: Map<String, Set<String>> = mapOf(
        "GLU" to setOf("glucose"),
        "HBA1C" to setOf("hemoglobin a1c %", "hemoglobina a1c glicada", "hemoglobina glicada a1c"),
        "CHOL" to setOf("colesterol total"),
        "LDL" to setOf("cholesterol-ldl calc", "cholesterol ldl", "colesterol ldl"),
        "HDL" to setOf("cholesterol hdl", "colesterol da fraccao hdl", "colesterol hdl"),
        "TG" to setOf("trigliceridos"),
        "CREA" to setOf("creatinina"),
        "VITD25" to setOf("vitamin d 25-oh", "vitamina d3 25-oh"),
        "B12" to setOf("vitamina b12 cianocobalamina"),
        "HB" to setOf("hemoglobina"),
        "TSH" to setOf("tsh tireoestimulina", "hormona tirostimulante tsh"),
        "ALT" to setOf("gpt alt", "alt gpt alanina aminotransferase", "alanina-aminotransferase alt gpt"),
        "AST" to setOf("got ast", "ast got aspartato aminotransferase", "aspartato-aminotransferase ast got"),
    )

    private val bySynonym: Map<String, Analyte> = buildMap {
        for (a in all) for (s in a.synonyms + extraSynonyms[a.code].orEmpty()) {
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
        // 1 K/µL = 10^3/µL = 10^9/L and 1 M/µL = 10^6/µL = 10^12/L: the same quantity spelled differently.
        "k/ul" to "10^9/L", "k/µl" to "10^9/L", "x10^9/l" to "10^9/L", "x109/l" to "10^9/L", "10^9/l" to "10^9/L",
        "m/ul" to "10^12/L", "m/µl" to "10^12/L", "x10^6/µl" to "10^12/L", "x10^6/ul" to "10^12/L", "x10¹²/l" to "10^12/L", "10^12/l" to "10^12/L",
        "fl" to "fL", "pg" to "pg", "mm/h" to "mm/h", "s" to "s", "mg/l" to "mg/L", "ug/dl" to "µg/dL", "µg/dl" to "µg/dL",
        "μg/dl" to "µg/dL", "ng/dl" to "ng/dL", "ui/ml" to "IU/mL", "iu/ml" to "IU/mL", "u/ml" to "U/mL", "/µl" to "/µL", "/ul" to "/µL",
        "ml/mn/1,73m2" to "mL/min/1.73m²", "ml/min/1.73m2" to "mL/min/1.73m²",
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
