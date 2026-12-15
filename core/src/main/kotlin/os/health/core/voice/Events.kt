package os.health.core.voice

import java.time.ZonedDateTime

enum class EventKind { CAFFEINE, SLEEP_AWAKENING, SLEEP_QUALITY, STRESS, EXERCISE, SYMPTOM, SUPPLEMENT_DOSE, REGIMEN, CARE_VISIT, NOTE }

enum class Assertion {
    /** The person says it happened. */
    OCCURRED,
    /** The person says it did not happen (confirmed non-exposure). */
    DID_NOT_OCCUR,
    /** Only a plan or a maybe. Never changes the record of what happened. */
    INTENT,
    /** "I stopped X a week ago": the stop is reported, the days since are NOT confirmed abstinent. */
    CESSATION_REPORTED,
}

enum class TimePrecision { MINUTE, HOUR, DAY, APPROXIMATE_DAY, UNKNOWN }

data class EventTime(
    val at: ZonedDateTime?,
    val precision: TimePrecision,
    /** Human readable note on anything assumed, e.g. "assumed afternoon". */
    val assumption: String? = null,
)

enum class ConfirmReason { DOSE_UNRESOLVED, UNIT_MISSING, MEDICATION_CHANGE, OTHER_PERSON, AMBIGUOUS_DATE }

data class ParsedEvent(
    val kind: EventKind,
    val assertion: Assertion,
    val time: EventTime,
    val payload: Map<String, String>,
    /** Exact character range in the original transcript this event came from. */
    val span: IntRange,
    val subjective: Boolean,
    val confirm: ConfirmReason? = null,
) {
    val text get() = payload["_text"].orEmpty()
}

data class FollowUp(val monthsAfter: Int?, val weeksAfter: Int?, val visitType: String, val span: IntRange)

data class ParseResult(
    val events: List<ParsedEvent>,
    val followUp: FollowUp?,
    /** True when the utterance describes someone else's health. Nothing about them is saved. */
    val mentionsOtherPerson: Boolean,
    val parserVersion: String,
) {
    val needsConfirmation get() = events.any { it.confirm != null } || mentionsOtherPerson
}
