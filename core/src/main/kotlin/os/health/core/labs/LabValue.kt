package os.health.core.labs

import java.math.BigDecimal

enum class Qualifier(val symbol: String) {
    EQ("="), LT("<"), LE("<="), GT(">"), GE(">=");

    val isExact get() = this == EQ

    companion object {
        fun fromSymbol(s: String?): Qualifier? = entries.firstOrNull { it.symbol == s?.trim() }
    }
}

/** A parsed result value. Qualitative results keep [text] and have no [number]. */
data class LabValue(
    val qualifier: Qualifier?,
    val number: BigDecimal?,
    val text: String,
) {
    val isNumeric get() = number != null
    val isExactNumber get() = number != null && qualifier == Qualifier.EQ
}

sealed interface ParsedNumber {
    data class Ok(val qualifier: Qualifier, val value: BigDecimal) : ParsedNumber
    /** Text that is clearly not numeric, e.g. "Negativo", "positive". */
    data class Qualitative(val text: String) : ParsedNumber
    /** Something that looks numeric but can't be read with confidence. Goes to review. */
    data class Ambiguous(val reason: String) : ParsedNumber
}

/**
 * Deterministic reader for a raw result cell. Handles decimal commas, qualifiers,
 * scientific notation ("1.2x10^3", "1,2E3") and plain integers. Never guesses: anything
 * with two plausible readings is [ParsedNumber.Ambiguous].
 */
object NumberReader {
    private val qualifierRegex = Regex("""^\s*(<=|>=|≤|≥|<|>|=)?\s*(.*)$""")
    private val sciX = Regex("""^([0-9]+(?:[.,][0-9]+)?)\s*[x×*]\s*10\^?\s*([-+]?[0-9]+)$""", RegexOption.IGNORE_CASE)
    private val sciE = Regex("""^([0-9]+(?:[.,][0-9]+)?)[eE]([-+]?[0-9]+)$""")
    private val plain = Regex("""^-?[0-9]+(?:[.,][0-9]+)?$""")
    private val grouped = Regex("""^[1-9][0-9]{0,2}([.,])[0-9]{3}([.,][0-9]+)?$""")

    fun read(raw: String): ParsedNumber {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ParsedNumber.Ambiguous("empty value")
        val m = qualifierRegex.matchEntire(trimmed)!!
        val q = when (m.groupValues[1]) {
            "<" -> Qualifier.LT; "<=", "≤" -> Qualifier.LE
            ">" -> Qualifier.GT; ">=", "≥" -> Qualifier.GE
            else -> Qualifier.EQ
        }
        val body = m.groupValues[2].trim().replace(" ", "")
        if (body.none { it.isDigit() }) return ParsedNumber.Qualitative(trimmed)

        sciX.matchEntire(body)?.let { return sci(q, it.groupValues[1], it.groupValues[2]) }
        sciE.matchEntire(body)?.let { return sci(q, it.groupValues[1], it.groupValues[2]) }

        // "1.234" or "1,234": thousands separator or decimal? Both are real in PT/EN reports.
        grouped.matchEntire(body)?.let { g ->
            if (g.groupValues[2].isEmpty()) return ParsedNumber.Ambiguous("'$body' could be a thousands separator or a decimal")
            val sep = g.groupValues[1]; val dec = g.groupValues[2].first().toString()
            if (sep == dec) return ParsedNumber.Ambiguous("'$body' has repeated separators")
            return ParsedNumber.Ok(q, BigDecimal(body.replace(sep, "").replace(dec, ".")))
        }
        if (plain.matches(body)) return ParsedNumber.Ok(q, BigDecimal(body.replace(',', '.')))
        // Words with incidental digits ("carrier of mutation A1298C", "not found (< 0,1 g/L)") are text results.
        if (Regex("""\p{L}{3,}""").containsMatchIn(body)) return ParsedNumber.Qualitative(trimmed)
        return ParsedNumber.Ambiguous("could not read '$trimmed'")
    }

    private fun sci(q: Qualifier, mantissa: String, exp: String): ParsedNumber =
        ParsedNumber.Ok(q, BigDecimal(mantissa.replace(',', '.')).scaleByPowerOfTen(exp.toInt()))
}
