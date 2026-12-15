package os.health.core.voice

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Deterministic English log parser (v1). It recognises a bounded vocabulary and never guesses:
 * anything it cannot read confidently becomes a NOTE for the review inbox. Times are resolved
 * on local calendar dates in the capture's zone, never by subtracting fixed 24 hour blocks.
 */
object EnglishParser {
    const val VERSION = "en-1"

    private val numberWords = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
        "eighteen" to 18, "nineteen" to 19, "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90, "hundred" to 100,
    )
    private const val NUM = "(\\d+(?:[.,]\\d+)?|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|half)"

    private fun num(s: String): Double? = when (s.lowercase()) {
        "half" -> 0.5
        else -> s.replace(',', '.').toDoubleOrNull() ?: numberWords[s.lowercase()]?.toDouble()
    }

    // ---------- clause splitting with exact spans ----------

    internal data class Clause(val text: String, val start: Int) {
        val span get() = start until start + text.length
        val lower get() = text.lowercase()
    }

    private val splitter = Regex("""[.;!?]+\s*|,\s+(?:and\s+|then\s+)*|\s+and\s+(?:then\s+)?|\s+but\s+|\s+then\s+""", RegexOption.IGNORE_CASE)
    private val correctionStart = Regex("""^(actually|i mean|no wait|wait|sorry|correction)\b""", RegexOption.IGNORE_CASE)

    internal fun clauses(text: String): List<Clause> {
        val out = mutableListOf<Clause>()
        var pos = 0
        for (m in splitter.findAll(text)) {
            if (m.range.first > pos) out += Clause(text.substring(pos, m.range.first), pos)
            pos = m.range.last + 1
        }
        if (pos < text.length) out += Clause(text.substring(pos), pos)
        // A correction belongs to the clause it corrects: "I took five... actually half".
        val merged = mutableListOf<Clause>()
        for (c in out.filter { it.text.isNotBlank() }) {
            val trimmed = c.text.trimStart()
            val lead = c.text.length - trimmed.length
            val clean = Clause(trimmed.trimEnd(), c.start + lead)
            if (merged.isNotEmpty() && correctionStart.containsMatchIn(clean.text)) {
                val prev = merged.removeLast()
                merged += Clause(text.substring(prev.start, clean.start + clean.text.length), prev.start)
            } else merged += clean
        }
        return merged
    }

    // ---------- time ----------

    private enum class Part { MORNING, AFTERNOON, EVENING, NIGHT }

    private data class DayRef(val date: LocalDate, val precision: TimePrecision, val part: Part?, val night: Boolean)

    private fun dayRef(c: String, capture: ZonedDateTime): DayRef? {
        val today = capture.toLocalDate()
        fun d(n: Long, part: Part? = null, p: TimePrecision = TimePrecision.DAY, night: Boolean = false) =
            DayRef(today.minusDays(n), p, part, night)
        Regex("""\bthe day before yesterday\b""").find(c)?.let { return d(2) }
        Regex("""\byesterday (morning|afternoon|evening|night)\b""").find(c)?.let {
            return when (it.groupValues[1]) {
                "morning" -> d(1, Part.MORNING); "afternoon" -> d(1, Part.AFTERNOON)
                "evening" -> d(1, Part.EVENING); else -> d(1, Part.NIGHT, night = true)
            }
        }
        if (Regex("""\byesterday\b""").containsMatchIn(c)) return d(1)
        if (Regex("""\b(last night|tonight|overnight|during the night|in the night|at night)\b""").containsMatchIn(c)) return DayRef(today, TimePrecision.DAY, Part.NIGHT, true)
        if (Regex("""\bthis morning\b""").containsMatchIn(c)) return d(0, Part.MORNING)
        if (Regex("""\bthis afternoon\b""").containsMatchIn(c)) return d(0, Part.AFTERNOON)
        if (Regex("""\bthis evening\b""").containsMatchIn(c)) return d(0, Part.EVENING)
        if (Regex("""\btoday\b""").containsMatchIn(c)) return d(0)
        Regex("""\b$NUM days? ago\b""").find(c)?.let { m -> num(m.groupValues[1])?.let { return d(it.toLong()) } }
        Regex("""\b$NUM weeks? ago\b""").find(c)?.let { m ->
            num(m.groupValues[1])?.let { return d((it * 7).toLong(), p = TimePrecision.APPROXIMATE_DAY) }
        }
        if (Regex("""\blast week\b""").containsMatchIn(c)) return d(7, p = TimePrecision.APPROXIMATE_DAY)
        Regex("""\b(?:on |last )?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""").find(c)?.let {
            val dow = DayOfWeek.valueOf(it.groupValues[1].uppercase())
            var x = today.minusDays(1)
            while (x.dayOfWeek != dow) x = x.minusDays(1)
            return DayRef(x, TimePrecision.DAY, null, false)
        }
        return null
    }

    private data class Clock(val hour: Int, val minute: Int, val meridiem: String?, val approx: Boolean, val part: Part?)

    private val clockRegex = Regex("""\b(at|around|about|by|approximately)\s+$NUM(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.|o'?clock)?(?:\s+in the (morning|afternoon|evening)|\s+at night)?""")
    private val bareMeridiem = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)""")

    private fun clock(c: String): Clock? {
        if (Regex("""\b(at )?(noon|midday)\b""").containsMatchIn(c)) return Clock(12, 0, "pm", false, null)
        if (Regex("""\b(at )?midnight\b""").containsMatchIn(c)) return Clock(0, 0, "am", false, Part.NIGHT)
        val m = clockRegex.find(c) ?: bareMeridiem.find(c)?.let { b ->
            return Clock(b.groupValues[1].toInt(), b.groupValues[2].ifEmpty { "0" }.toInt(), b.groupValues[3].first().toString(), false, null)
        } ?: return null
        val h = num(m.groupValues[2])?.takeIf { it == Math.floor(it) }?.toInt() ?: return null
        if (h !in 0..23) return null
        // "at 95 kilos" is not a clock: reject when a unit follows.
        val after = c.substring(m.range.last + 1).trimStart()
        if (Regex("""^(kg|kilos?|kilograms?|lbs?|pounds|mg|reps?|times|minutes?|km)\b""").containsMatchIn(after)) return null
        val minute = m.groupValues[3].ifEmpty { "0" }.toInt()
        val mer = m.groupValues[4].takeIf { it.startsWith("a") || it.startsWith("p") }?.first()?.toString()
        val part = when {
            m.groupValues[5] == "morning" -> Part.MORNING
            m.groupValues[5] == "afternoon" -> Part.AFTERNOON
            m.groupValues[5] == "evening" -> Part.EVENING
            m.value.endsWith("at night") -> Part.NIGHT
            else -> null
        }
        return Clock(h, minute, mer, m.groupValues[1] in setOf("around", "about", "approximately"), part)
    }

    private fun resolveTime(c: String, day: DayRef?, capture: ZonedDateTime): Pair<EventTime, Boolean> {
        val ck = clock(c)
        val zone = capture.zone
        if (ck == null) {
            val date = day?.date ?: capture.toLocalDate()
            val prec = day?.precision ?: TimePrecision.DAY
            return EventTime(ZonedDateTime.of(date, LocalTime.NOON, zone), prec) to false
        }
        val part = ck.part ?: day?.part
        var assumption: String? = null
        val hour24 = when {
            ck.meridiem == "p" && ck.hour < 12 -> ck.hour + 12
            ck.meridiem == "a" && ck.hour == 12 -> 0
            ck.meridiem != null || ck.hour >= 13 || ck.hour == 0 -> ck.hour
            part == Part.AFTERNOON || part == Part.EVENING -> if (ck.hour < 12) ck.hour + 12 else ck.hour
            part == Part.MORNING -> ck.hour
            part == Part.NIGHT -> when (ck.hour) { in 1..6 -> ck.hour; 12 -> 0; else -> ck.hour + 12 }
            ck.hour in 7..11 -> { assumption = "assumed morning"; ck.hour }
            ck.hour == 12 -> { assumption = "assumed noon"; 12 }
            else -> { assumption = "assumed afternoon"; ck.hour + 12 }
        }
        val lt = LocalTime.of(hour24, ck.minute)
        val prec = if (ck.approx) TimePrecision.HOUR else TimePrecision.MINUTE
        var ambiguous = false
        val date: LocalDate = when {
            day != null && !day.night -> day.date
            day != null && day.night -> {
                // The most recent past occurrence of that clock time, on local calendar dates.
                var d = capture.toLocalDate()
                if (ZonedDateTime.of(d, lt, zone).isAfter(capture)) d = d.minusDays(1)
                d
            }
            else -> {
                val d = capture.toLocalDate()
                if (ZonedDateTime.of(d, lt, zone).isAfter(capture)) ambiguous = true
                d
            }
        }
        return EventTime(ZonedDateTime.of(date, lt, zone), prec, assumption) to ambiguous
    }

    // ---------- vocabulary ----------

    private val caffeineWord = "(coffee|coffees|espresso|espressos|cappuccino|latte|americano|caffeine|black tea|green tea|energy drink|cola)"
    private val negation = Regex("""\b(didn'?t|did not|no|not|haven'?t|have not|without|skipped|zero)\b""")
    private val intent = Regex("""\b(maybe|might|going to|gonna|plan(?:ning)? to|will|i'll|want to|thinking (?:of|about)|tomorrow|should)\b""")
    private val cessation = Regex("""\b(stopped|quit|gave up|cut out|stopped taking|stopped drinking)\b""")
    private val otherPerson = Regex("""\bmy (wife|husband|son|daughter|kids?|child|children|mother|father|mom|mum|dad|brother|sister|partner|friend|baby)\b|\b(he|she|they) (has|had|have|is|was|were|feels?|felt)\b""")
    private val bodyPart = "(lower back|upper back|back|elbow|knee|shoulder|neck|wrist|ankle|hip|foot|hand|head|stomach|chest|throat|calf|hamstring)"
    private val pain = "(hurt|hurts|hurting|ached|aches|aching|was sore|is sore|sore|bothered me|bothers me|bothering me|bugged me|pain|painful|acted up|played up|twinged)"
    private val symptomNouns = Regex("""\b(headache|migraine|nausea|nauseous|dizzy|dizziness|heartburn|cramps?|fever|cough|congestion|bloated|bloating|rash)\b""")
    private val exercise = Regex("""\b(back squats?|front squats?|squats?|deadlifts?|bench press|bench|overhead press|press|rows?|pull-?ups?|chin-?ups?|lunges?|hip thrusts?)\b""")
    private val load = Regex("""\b$NUM\s*(kg|kilos?|kilograms?|lbs?|pounds)\b""")
    private val reps = Regex("""\b$NUM\s*(reps?|repetitions|times)\b""")
    private val sets = Regex("""\b$NUM\s*sets?\b""")
    private val sleepQuality = Regex("""\bslept (badly|poorly|bad|terribly|horribly|well|great|ok|okay|fine|good)\b|\b(bad|poor|terrible|good|great|restless) (night|sleep)\b|\bcouldn'?t sleep\b""")
    private val stress = Regex("""\b(stressed|stressful|anxious|under pressure|tense|overwhelmed)\b""")
    private val took = Regex("""\b(took|had|taking)\b""")
    private val doseUnit = "(mg|mcg|µg|ug|g|iu|ml|drops?|capsules?|caps|pills?|tablets?|tabs|softgels?|scoops?|servings?)"
    private val medChange = Regex("""\b(started|increased|decreased|reduced|doubled|halved|changed) (the )?(dose|dosage|taking|my)\b""")
    private val visit = Regex("""\b(?:was at|went to|saw|visited|had (?:an? )?(?:appointment|visit) (?:with|at)|been to|at) (?:the )?(hygienist|dental hygienist|dentist|dermatologist|skin doctor|doctor|gp|physio|physiotherapist|optometrist|eye doctor)\b""")
    private val followUp = Regex("""\b(?:come back|return|go back|next (?:visit|appointment|cleaning)|again|follow[- ]?up)\b.*?\bin\s+(half a year|six months|$NUM\s+(months?|weeks?|years?)|a year|a month)\b""")

    // ---------- parse ----------

    fun parse(text: String, capture: ZonedDateTime): ParseResult {
        val events = mutableListOf<ParsedEvent>()
        var carried: DayRef? = null
        var regimenCarry: RegimenParser.Action? = null
        var other = false
        var follow: FollowUp? = null

        for (cl in clauses(text)) {
            val c = cl.lower
            val ownDay = dayRef(c, capture)
            val day = ownDay ?: carried
            if (ownDay != null) carried = ownDay
            val (time, ambiguous) = resolveTime(c, day, capture)
            val confirmDate = if (ambiguous) ConfirmReason.AMBIGUOUS_DATE else null
            fun ev(kind: EventKind, a: Assertion, payload: Map<String, String>, subjective: Boolean, confirm: ConfirmReason? = confirmDate, t: EventTime = time) =
                ParsedEvent(kind, a, t, payload + ("_text" to cl.text), cl.span, subjective, confirm)

            if (otherPerson.containsMatchIn(c) && (Regex("\\b$pain\\b").containsMatchIn(c) || symptomNouns.containsMatchIn(c) || Regex("\\bsick|ill|unwell|fever\\b").containsMatchIn(c))) {
                other = true; continue // never record another person's symptoms in this account
            }

            val before = events.size
            val hasCaffeine = Regex("\\b$caffeineWord\\b").find(c)

            // Visits and follow-ups
            visit.find(c)?.let { v ->
                events += ev(EventKind.CARE_VISIT, Assertion.OCCURRED, mapOf("with" to v.groupValues[1]), false,
                    t = EventTime(ZonedDateTime.of((day?.date ?: capture.toLocalDate()), LocalTime.NOON, capture.zone), TimePrecision.DAY))
            }
            followUp.find(c)?.let { f ->
                val phrase = f.groupValues[1]
                val (months, weeks) = when {
                    phrase == "half a year" || phrase == "six months" -> 6 to null
                    phrase == "a year" -> 12 to null
                    phrase == "a month" -> 1 to null
                    else -> {
                        val n = num(f.groupValues[2])?.toInt()
                        when {
                            n == null -> null to null
                            f.groupValues[3].startsWith("week") -> null to n
                            f.groupValues[3].startsWith("year") -> n * 12 to null
                            else -> n to null
                        }
                    }
                }
                val type = events.lastOrNull { it.kind == EventKind.CARE_VISIT }?.payload?.get("with") ?: "visit"
                if (months != null || weeks != null) follow = FollowUp(months, weeks, type, cl.span)
            }

            when {
                hasCaffeine != null && cessation.containsMatchIn(c) && !intent.containsMatchIn(c) -> {
                    val t = if (ownDay == null) EventTime(null, TimePrecision.UNKNOWN) else time.copy(at = time.at?.toLocalDate()?.atStartOfDay(capture.zone))
                    events += ev(EventKind.CAFFEINE, Assertion.CESSATION_REPORTED, mapOf("substance" to hasCaffeine.value), false, t = t)
                }
                hasCaffeine != null && intent.containsMatchIn(c) ->
                    events += ev(EventKind.CAFFEINE, Assertion.INTENT, mapOf("substance" to hasCaffeine.value), false,
                        t = EventTime(null, TimePrecision.UNKNOWN))
                hasCaffeine != null && negation.containsMatchIn(c) ->
                    events += ev(EventKind.CAFFEINE, Assertion.DID_NOT_OCCUR, mapOf("substance" to hasCaffeine.value), false,
                        t = EventTime(ZonedDateTime.of(day?.date ?: capture.toLocalDate(), LocalTime.NOON, capture.zone), TimePrecision.DAY))
                hasCaffeine != null && (took.containsMatchIn(c) || Regex("\\b(drank|drink|drinking|got|grabbed)\\b").containsMatchIn(c)) -> {
                    val mg = Regex("""\b(\d+)\s*mg\b""").find(c)?.groupValues?.get(1)
                    val count = Regex("""\b$NUM\s+$caffeineWord""").find(c)?.let { num(it.groupValues[1]) }
                    val p = buildMap {
                        put("substance", hasCaffeine.value)
                        put("caffeineMg", mg ?: "unknown")
                        if (count != null && count >= 1) put("servings", count.toInt().toString())
                    }
                    events += ev(EventKind.CAFFEINE, Assertion.OCCURRED, p, false)
                }
            }

            if (Regex("""\bwoke( up)?\b""").containsMatchIn(c) && clock(c) != null) {
                val at = time.at!!
                val nightOf = if (at.hour < 12) at.toLocalDate().minusDays(1) else at.toLocalDate()
                events += ev(EventKind.SLEEP_AWAKENING, Assertion.OCCURRED, mapOf("sleepEpisodeNightOf" to nightOf.toString()), false)
            }
            sleepQuality.find(c)?.let { m ->
                val q = m.value
                val good = Regex("well|great|ok|okay|fine|good").containsMatchIn(q) && !Regex("couldn").containsMatchIn(q)
                val night = (day?.date ?: capture.toLocalDate()).let { if (day == null || day.night) it.minusDays(1) else it }
                events += ev(EventKind.SLEEP_QUALITY, Assertion.OCCURRED, mapOf("quality" to if (good) "good" else "poor",
                    "sleepEpisodeNightOf" to night.toString()), true,
                    t = EventTime(ZonedDateTime.of(night.plusDays(1), LocalTime.of(7, 0), capture.zone), TimePrecision.DAY))
            }
            stress.find(c)?.let {
                events += ev(EventKind.STRESS, Assertion.OCCURRED, mapOf("word" to it.value), true,
                    t = if (ownDay == null && clock(c) == null) EventTime(capture, TimePrecision.MINUTE) else time)
            }

            exercise.find(c)?.let { ex ->
                val l = load.find(c); val r = reps.find(c); val s = sets.find(c)
                if (l != null || r != null) {
                    val p = buildMap {
                        put("exercise", ex.value)
                        l?.let { put("load", num(it.groupValues[1]).toString().removeSuffix(".0")); put("loadUnit", if (it.groupValues[2].startsWith("k")) "kg" else "lb") }
                        r?.let { put("reps", num(it.groupValues[1])!!.toInt().toString()) }
                        s?.let { put("sets", num(it.groupValues[1])!!.toInt().toString()) } // only when stated
                    }
                    events += ev(EventKind.EXERCISE, Assertion.OCCURRED, p, false)
                }
            }

            val partMatch = Regex("""\b(?:my )?$bodyPart\b[^.]*?\b$pain\b|\b$pain\b[^.]*?\b(?:in )?(?:my )?$bodyPart\b""").find(c)
            val noun = symptomNouns.find(c)
            if (partMatch != null || noun != null) {
                val site = partMatch?.let { m -> m.groupValues.drop(1).firstOrNull { g -> Regex("^$bodyPart$").matches(g) } }
                val p = buildMap {
                    put("symptom", if (site != null) "pain or discomfort" else noun!!.value)
                    site?.let { put("site", it) } // side is never inferred
                    if (Regex("""\bagain\b""").containsMatchIn(c)) put("recurrence", "reported")
                }
                val neg = Regex("""\b(no|didn'?t|not|without)\b""").containsMatchIn(c) && partMatch == null
                events += ev(EventKind.SYMPTOM, if (neg) Assertion.DID_NOT_OCCUR else Assertion.OCCURRED, p, true)
            }

            val reg = if (hasCaffeine == null && !Regex("""\btook\b""").containsMatchIn(c)) RegimenParser.parse(cl.text, regimenCarry) else null
            regimenCarry = reg?.action
            if (reg != null) {
                val day = ownDay ?: carried
                val t = when (reg.action) {
                    RegimenParser.Action.START, RegimenParser.Action.STOP ->
                        EventTime(ZonedDateTime.of(day?.date ?: capture.toLocalDate(), LocalTime.NOON, capture.zone), day?.precision ?: TimePrecision.DAY)
                    else -> EventTime(ZonedDateTime.of(capture.toLocalDate(), LocalTime.NOON, capture.zone), TimePrecision.DAY)
                }
                val p = buildMap {
                    put("action", reg.action.name); put("name", reg.name)
                    reg.amount?.let { put("amount", it) }; reg.unit?.let { put("unit", it) }
                    reg.schedule?.let { put("schedule", it) }; reg.reason?.let { put("reason", it) }
                    put("kind", if (reg.medication) "MEDICATION" else "SUPPLEMENT")
                }
                events += ev(EventKind.REGIMEN, Assertion.OCCURRED, p, false,
                    confirm = if (reg.action == RegimenParser.Action.CHANGE) ConfirmReason.MEDICATION_CHANGE else null, t = t)
            }

            if (reg == null && hasCaffeine == null && took.containsMatchIn(c) && (Regex("""\b$NUM\b""").containsMatchIn(c) || medChange.containsMatchIn(c))) {
                val hasCorrection = Regex("""\b(actually|i mean|no wait|sorry)\b""").containsMatchIn(c)
                val amount = Regex("""\btook\s+$NUM\s*$doseUnit?(?:\s+(?:of\s+)?([a-z][a-z0-9 -]{1,40}))?""").find(c)
                val p = buildMap {
                    if (amount != null && !hasCorrection) {
                        put("quantity", num(amount.groupValues[1]).toString().removeSuffix(".0"))
                        amount.groupValues[2].takeIf { it.isNotEmpty() }?.let { put("unit", it) }
                        amount.groupValues[3].trim().takeIf { it.isNotEmpty() }?.let { put("product", it) }
                    } else put("quantity", "unresolved")
                }
                val reason = when {
                    medChange.containsMatchIn(c) -> ConfirmReason.MEDICATION_CHANGE
                    hasCorrection || amount == null -> ConfirmReason.DOSE_UNRESOLVED
                    amount.groupValues[2].isEmpty() -> ConfirmReason.UNIT_MISSING
                    else -> confirmDate
                }
                if (amount != null || hasCorrection || medChange.containsMatchIn(c)) {
                    events += ev(EventKind.SUPPLEMENT_DOSE, Assertion.OCCURRED, p, false, confirm = reason)
                }
            }

            if (events.size == before && follow?.span != cl.span) {
                val words = c.split(Regex("\\s+")).count { it.isNotBlank() }
                if (words >= 2) events += ev(EventKind.NOTE, Assertion.OCCURRED, emptyMap(), true,
                    confirm = null, t = EventTime(capture, TimePrecision.MINUTE))
            }
        }
        return ParseResult(events, follow, other, VERSION)
    }
}
