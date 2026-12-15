package os.health.core.voice

/**
 * Recognises statements about ongoing supplements and medicines:
 *   "I take magnesium glycinate 400 mg every night, vitamin D 2000 IU in the morning and omega 3 daily"
 *   "I started creatine 5 grams a day yesterday", "I stopped zinc because of nausea",
 *   "I increased vitamin D to 4000 IU".
 * A single intake ("I took 2 capsules") stays a SUPPLEMENT_DOSE event in EnglishParser.
 */
object RegimenParser {
    enum class Action { REPORTED, START, STOP, CHANGE }

    data class Item(
        val action: Action,
        val name: String,
        val amount: String?,
        val unit: String?,
        val schedule: String?,
        val reason: String?,
        val medication: Boolean,
    )

    private const val NUM = "(\\d+(?:[.,]\\d+)?|a|an|one|two|three|four|five|six|seven|eight|nine|ten|half|a half|one and a half)"
    private val words = mapOf("a" to "1", "an" to "1", "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5",
        "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10", "half" to "0.5", "a half" to "0.5", "one and a half" to "1.5")
    private const val UNIT = "(mg|milligrams?|mcg|micrograms?|µg|ug|g|grams?|iu|i\\.u\\.|international units?|ml|drops?|capsules?|caps|pills?|tablets?|tabs|softgels?|scoops?|servings?|gummies|gummy|sprays?|puffs?)"

    private val start = Regex("""\b(?:i\s+)?(?:started|start|began|have started|i've started)\s+(?:taking\s+|on\s+)?""")
    private val stop = Regex("""\b(?:i\s+)?(?:stopped taking|stopped|quit|discontinued|gave up|came off|went off|no longer take)\s+""")
    private val change = Regex("""\b(?:i\s+)?(?:increased|decreased|reduced|lowered|upped|raised|changed|doubled|halved|switched)\s+(?:my\s+|the\s+)?(?:dose of\s+)?""")
    private val reported = Regex("""\b(?:i\s+take|i'm taking|i am taking|i'm on|i am on|i take|i use|currently taking|every day i take)\s+""")

    private val schedule = Regex("""\b(every (?:morning|evening|night|day|other day|week)|each (?:morning|evening|night|day)|daily|nightly|weekly|once a (?:day|week)|twice a (?:day|week)|three times a (?:day|week)|(?:\d|one|two|three) times a (?:day|week)|a day|per day|in the (?:morning|evening|afternoon)|at night|before (?:bed|sleep|breakfast|lunch|dinner)|after (?:breakfast|lunch|dinner|meals?|training|workouts?)|with (?:breakfast|lunch|dinner|food|meals?)|on an empty stomach|on (?:weekdays|weekends|training days))(?:\s+(?:and|or)\s+(?:in the (?:morning|evening)|at night|before bed))?""")
    private val dose = Regex("""\b$NUM\s*$UNIT\b""")
    private val reason = Regex("""\b(?:because(?: of)?|due to|since|for)\s+(.+)$""")
    private val medicationWord = Regex("""\b(medication|medicine|prescription|prescribed|antibiotic|drug)\b""")
    private val filler = Regex("""^(?:of|a|an|the|my|some|also|then|and|to|on)\s+""")
    private val trailingFiller = Regex("""\s+(?:of|a|an|the|my|and|to|at|in|on|every|each|with|before|after|since|for)$""")
    private val timeWords = Regex("""\b(today|yesterday|this morning|tonight|last night|last week|a week ago|\d+ days? ago|(?:a|one|two|three|\d+) weeks? ago|again)\b""")
    private val notAName = setOf("it", "that", "them", "this", "those", "these", "one", "some", "pills", "capsules", "supplements")

    /** Which action a clause states, if any. */
    fun actionOf(c: String): Pair<Action, Int>? {
        stop.find(c)?.let { return Action.STOP to it.range.last + 1 }
        change.find(c)?.let { return Action.CHANGE to it.range.last + 1 }
        start.find(c)?.let { return Action.START to it.range.last + 1 }
        reported.find(c)?.let { return Action.REPORTED to it.range.last + 1 }
        return null
    }

    /**
     * Parses one clause. [inherited] is the action of the previous clause, so that a list such as
     * "I take A 400 mg, B 2000 IU and C daily" yields three items.
     */
    fun parse(clause: String, inherited: Action?): Item? {
        val c = clause.lowercase().trim().trimEnd('.', ',')
        val found = actionOf(c)
        val action = found?.first ?: inherited ?: return null
        var rest = if (found != null) c.substring(found.second) else c
        if (found == null && dose.find(rest) == null && schedule.find(rest) == null) return null // a bare list item needs a dose or schedule

        var why: String? = null
        if (action == Action.STOP) reason.find(rest)?.let { why = it.groupValues[1].trim(); rest = rest.substring(0, it.range.first) }
        val sched = schedule.find(rest)?.value
        val d = dose.find(rest)
        // "to 4000 iu" in a change statement
        val amount = d?.groupValues?.get(1)?.let { words[it] ?: it.replace(',', '.') }
        val unit = d?.groupValues?.get(2)?.let(::normalizeUnit)

        var name = rest
        listOfNotNull(d?.value, sched).forEach { name = name.replace(it, " ") }
        name = name.replace(timeWords, " ").replace(Regex("""\bto\b\s*$"""), " ")
            .replace(Regex("""\b(supplements?|tablets? of|capsules? of|a day|per day)\b"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        repeat(3) { name = name.replace(filler, "").replace(trailingFiller, "").trim() }
        name = name.replace(Regex("""\s+to$"""), "").trim()
        if (name.isBlank() || name in notAName || name.length > 60) return null
        if (Regex("""\b(coffee|espresso|caffeine|alcohol|smoking|sugar)\b""").containsMatchIn(name)) return null // habits, not regimens
        return Item(action, name, amount, unit, sched, why, medicationWord.containsMatchIn(c))
    }

    fun normalizeUnit(u: String): String = when {
        u.startsWith("milligram") || u == "mg" -> "mg"
        u.startsWith("microgram") || u in setOf("mcg", "µg", "ug") -> "mcg"
        u == "g" || u.startsWith("gram") -> "g"
        u in setOf("iu", "i.u.") || u.startsWith("international") -> "IU"
        u == "ml" -> "ml"
        u.startsWith("drop") -> "drops"
        u.startsWith("cap") -> "capsules"
        u.startsWith("pill") -> "pills"
        u.startsWith("tab") -> "tablets"
        u.startsWith("softgel") -> "softgels"
        u.startsWith("scoop") -> "scoops"
        u.startsWith("serving") -> "servings"
        u.startsWith("gumm") -> "gummies"
        u.startsWith("spray") -> "sprays"
        u.startsWith("puff") -> "puffs"
        else -> u
    }

    fun normalizeName(n: String) = n.lowercase().replace(Regex("""[^\p{L}\p{N} ]"""), " ").replace(Regex("""\s+"""), " ").trim()
}
