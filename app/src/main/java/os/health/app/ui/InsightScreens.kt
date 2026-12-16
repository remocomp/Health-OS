package os.health.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import os.health.app.data.Repo
import os.health.core.insights.Direction
import os.health.core.insights.InsightReport
import os.health.core.insights.MarkerInsight
import os.health.core.insights.RecheckReason
import os.health.core.insights.Side
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

fun fmtMonth(d: LocalDate, he: Boolean): String =
    d.format(DateTimeFormatter.ofPattern("MMM yyyy", if (he) Locale.forLanguageTag("he") else Locale.ENGLISH))

fun markerName(m: MarkerInsight, he: Boolean): String {
    val s = m.analysis.series
    return if (he) s.analyte?.nameHe?.let { n -> if (s.displayName.contains("(")) n + " (" + s.displayName.substringAfter("(") else n } ?: s.displayName
    else s.displayName
}

/** The lab's own number and unit, since the lab's range is in that unit. */
private fun labValue(m: MarkerInsight): String {
    val p = m.latest.source
    val n = p.value.number ?: return p.value.text
    val q = p.value.qualifier?.symbol?.takeIf { it != "=" } ?: ""
    return ltr(listOfNotNull(q + n.stripTrailingZeros().toPlainString(), p.unit).joinToString(" "))
}

fun outText(m: MarkerInsight, he: Boolean): String? {
    val o = m.outOfRange ?: return null
    val side = when (o.side) { Side.HIGH -> if (he) "מעל" else "above"; Side.LOW -> if (he) "מתחת ל" else "below" }
    return if (he) "${labValue(m)} · ${if (o.side == Side.HIGH) "$side " else side}טווח המעבדה (${ltr(o.range.text())})"
    else "${labValue(m)} · $side the lab range (${o.range.text()})"
}

fun changeText(m: MarkerInsight, he: Boolean): String? {
    val c = m.change ?: return null
    val pct = ltr(c.percent.abs().toPlainString() + "%")
    val years = listOfNotNull(c.first.source.drawDate?.year, c.last.source.drawDate?.year).distinct().joinToString("–")
    val near = if (c.nearLimit) (if (he) ", קרוב לגבול" else ", close to the limit") else ""
    return if (he) "${if (c.direction == Direction.UP) "עלה" else "ירד"} $pct ב־${ltr(c.draws.toString())} בדיקות (${ltr(years)})$near"
    else "${if (c.direction == Direction.UP) "Rose" else "Fell"} $pct over ${c.draws} tests ($years)$near"
}

private fun plural(n: Int, he: Boolean, one: String, many: String, oneHe: String, manyHe: String) =
    if (he) (if (n == 1) oneHe else "${ltr(n.toString())} $manyHe") else (if (n == 1) "1 $one" else "$n $many")

@Composable
fun LabsOverview(
    report: InsightReport?,
    hebrew: Boolean,
    reviewCount: Int,
    onSeries: (String) -> Unit,
    onReview: () -> Unit,
    onUpload: () -> Unit,
    onSummary: () -> Unit,
    onBack: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(setOf<String>()) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Blood tests", "בדיקות דם"), onBack) }
        if (reviewCount > 0) item {
            RowItem(if (reviewCount == 1) tr("1 value needs checking against the source", "ערך אחד דורש אימות מול המקור")
                else tr("$reviewCount values need checking against the source", "יש ${ltr(reviewCount.toString())} ערכים שדורשים אימות"),
                null, tr("Check", "לאימות"), warn = true, onClick = onReview)
        }
        if (report == null || report.markers.isEmpty()) {
            item {
                Note(tr("No verified lab results yet.", "אין עדיין תוצאות מאומתות."))
                OutlinedButton(onClick = onUpload, modifier = Modifier.padding(16.dp)) { Text(tr("Upload tests", "העלאת בדיקות")) }
            }
            return@LazyColumn
        }
        item {
            val span = listOfNotNull(report.firstDate?.year, report.lastDate?.year).distinct().joinToString("–")
            Note(listOfNotNull(
                report.reports.takeIf { it > 0 }?.let { plural(it, hebrew, "report", "reports", "דוח אחד", "דוחות") },
                plural(report.markers.size, hebrew, "marker", "markers", "מדד אחד", "מדדים"),
                ltr(span),
                report.lastDate?.let { tr("latest ", "אחרונה ") + fmtMonth(it, hebrew) },
            ).joinToString(" · "))
        }

        item { Section(tr("Needs attention", "דורש תשומת לב")) }
        if (report.attention.isEmpty()) item {
            Note(tr("Nothing outside your lab's range in the latest results.", "אין ערכים מחוץ לטווח המעבדה בתוצאות האחרונות."))
        }
        items(report.attention, key = { "a" + it.analysis.series.key }) { m ->
            val date = m.latest.source.drawDate?.let { fmtMonth(it, hebrew) }
            RowItem(markerName(m, hebrew), listOfNotNull(outText(m, hebrew) ?: changeText(m, hebrew), date,
                m.note?.let { tr("Note: ", "הערה: ") + it }).joinToString(" · "),
                status = if (m.outOfRange != null) tr("Out of range", "מחוץ לטווח") else tr("Near limit", "קרוב לגבול"),
                warn = m.outOfRange != null) { onSeries(m.analysis.series.key) }
        }

        if (report.changes.isNotEmpty()) {
            item { Section(tr("Consistent changes", "שינויים עקביים")) }
            items(report.changes, key = { "c" + it.analysis.series.key }) { m ->
                RowItem(markerName(m, hebrew), listOfNotNull(changeText(m, hebrew), m.note?.let { tr("Note: ", "הערה: ") + it }).joinToString(" · "),
                    status = if (m.change!!.direction == Direction.UP) "↑" else "↓") { onSeries(m.analysis.series.key) }
            }
        }

        if (report.recheck.isNotEmpty()) {
            item { Section(tr("Worth testing next time", "לבדוק בפעם הבאה")) }
            val names = { reason: RecheckReason -> report.recheck.filter { it.reason == reason }.flatMap { it.markers }.map { markerName(it, hebrew) }.distinct() }
            listOf(RecheckReason.OUT_OF_RANGE, RecheckReason.CHANGING).forEach { reason ->
                val list = names(reason)
                if (list.isNotEmpty()) item(key = "r$reason") {
                    RowItem(if (reason == RecheckReason.OUT_OF_RANGE) tr("Out of range last time", "מחוץ לטווח בפעם האחרונה")
                        else tr("Changing consistently", "בשינוי עקבי"), list.joinToString(", "), status = ltr(list.size.toString()),
                        warn = reason == RecheckReason.OUT_OF_RANGE)
                }
            }
            items(report.recheck.filter { it.reason == RecheckReason.DUE }, key = { r -> "rd" + r.system }) { r ->
                val names = r.markers.map { markerName(it, hebrew) }
                val shown = names.take(5).joinToString(", ") + if (names.size > 5) tr(" and ${names.size - 5} more", " ועוד ${ltr((names.size - 5).toString())}") else ""
                RowItem(systemName(r.system, hebrew), listOfNotNull(shown,
                    r.lastDate?.let { tr("last tested ", "נבדק לאחרונה ") + fmtMonth(it, hebrew) }).joinToString(" · "),
                    status = tr("A year or more", "שנה ומעלה"))
            }
        }

        item { Section(tr("By system", "לפי מערכת")) }
        report.systems.forEach { s ->
            item(key = "s" + s.system) {
                val status = when {
                    s.outOfRange > 0 -> tr("${s.outOfRange} out of range", "${ltr(s.outOfRange.toString())} מחוץ לטווח")
                    s.changing > 0 -> tr("${s.changing} changing", "${ltr(s.changing.toString())} בשינוי")
                    else -> tr("No flags", "ללא חריגות")
                }
                val expanded = s.system in open
                RowItem((if (expanded) "▾ " else "▸ ") + systemName(s.system, hebrew),
                    listOfNotNull(plural(s.markers.size, hebrew, "marker", "markers", "מדד אחד", "מדדים"),
                        s.lastDate?.let { fmtMonth(it, hebrew) }).joinToString(" · "),
                    status, warn = s.outOfRange > 0) { open = if (expanded) open - s.system else open + s.system }
            }
            if (s.system in open) items(s.markers, key = { "m" + it.analysis.series.key }) { m ->
                val a = m.analysis
                val last = a.series.points.last()
                val date = last.source.drawDate?.let { fmtDate(it, hebrew) } ?: tr("date missing", "תאריך חסר")
                val more = if (a.series.points.size > 1) tr(" · ${a.series.points.size} results", " · ${ltr(a.series.points.size.toString())} תוצאות") else ""
                RowItem("   " + markerName(m, hebrew), valueText(last, a.series.displayUnit, displayScale(a.series.points)) + " · " + date + more,
                    status = when {
                        m.outOfRange != null -> tr("Out of range", "מחוץ לטווח")
                        m.change != null -> if (m.change!!.direction == Direction.UP) "↑" else "↓"
                        else -> null
                    }, warn = m.outOfRange != null) { onSeries(a.series.key) }
            }
        }

        item {
            Gap(8)
            OutlinedButton(onClick = onSummary, modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("One-page summary for the doctor", "סיכום בעמוד אחד לרופא")) }
            Note(tr("Out of range means outside the range printed by your own lab. A consistent change means the same direction over 3 or more tests and at least 15%. These describe the numbers; they are not a diagnosis.",
                "\"מחוץ לטווח\" לפי הטווח שהמעבדה שלך הדפיסה. \"שינוי עקבי\" הוא כיוון אחיד ב־3 בדיקות או יותר ושינוי של 15% לפחות. אלה תיאורים של המספרים, לא אבחנה."))
            Gap(24)
        }
    }
}

/** Status, related supplements and the user's own note, shown under a marker's chart. */
@Composable
fun MarkerInsightBlock(m: MarkerInsight, hebrew: Boolean, onSaveNote: (String, String) -> Unit) {
    Column {
        Section(tr("Status", "מצב"))
        m.range?.let { KeyValue(tr("Lab range (latest report)", "טווח המעבדה (בדוח האחרון)"), ltr(it.text() + " " + (m.latest.source.unit ?: ""))) }
        outText(m, hebrew)?.let { Note(tr("Outside the range: ", "מחוץ לטווח: ") + it, warn = true) }
        changeText(m, hebrew)?.let { Note(it) }
        if (m.range == null && m.outOfRange == null) Note(tr("This report printed no range that can be read, so nothing is flagged.", "בדוח הזה אין טווח שאפשר לקרוא, ולכן שום דבר לא מסומן."))
        if (m.linked.isNotEmpty()) {
            Section(tr("Related supplements and medications", "תוספים ותרופות קשורים"))
            m.linked.forEach { r ->
                RowItem(r.name, listOfNotNull(r.start?.let { tr("from ", "מ־") + fmtDate(it, hebrew) }, r.stop?.let { tr("to ", "עד ") + fmtDate(it, hebrew) })
                    .joinToString(" ").ifBlank { tr("start date not recorded", "תאריך התחלה לא נרשם") },
                    status = if (r.active) tr("Active", "פעיל") else tr("Stopped", "הופסק"))
            }
            Note(tr("Shown on the chart by date. It does not mean one caused the other.", "מסומן בגרף לפי התאריך. זה לא אומר שאחד גרם לשני."))
        }
        Section(tr("My note", "הערה שלי"))
        var text by remember(m.noteKey, m.note) { mutableStateOf(m.note.orEmpty()) }
        OutlinedTextField(text, { text = it.take(300) }, placeholder = { Text(tr("e.g. taking 5 g creatine since 2023", "למשל: לוקח 5 גרם קריאטין מ־2023")) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        if (text.trim() != m.note.orEmpty()) Button(onClick = { onSaveNote(m.noteKey, text) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(tr("Save note", "שמירת הערה"))
        }
    }
}

/** One page for a visit, from verified data and the user's own notes only. No interpretation, no advice. */
fun buildVisitSummary(repo: Repo, he: Boolean): String {
    val r = repo.insights()
    val today = LocalDate.now(repo.zone)
    val sb = StringBuilder()
    fun plain(s: String) = s.replace("⁦", "").replace("⁩", "")
    fun line(m: MarkerInsight, extra: String?) = sb.appendLine(plain("• ${markerName(m, he)}: ${extra ?: valueText(m.latest, m.analysis.series.displayUnit, displayScale(m.analysis.series.points))}" +
        (m.latest.source.drawDate?.let { " · $it" } ?: "") + (m.note?.let { (if (he) " · הערה: " else " · note: ") + it } ?: "")))
    sb.appendLine(if (he) "סיכום בדיקות · $today" else "Lab summary · $today")
    sb.appendLine(plain(listOfNotNull(if (r.reports > 0) (if (he) "${r.reports} דוחות" else "${r.reports} reports") else null,
        if (he) "${r.markers.size} מדדים" else "${r.markers.size} markers",
        listOfNotNull(r.firstDate, r.lastDate).joinToString("–")).joinToString(" · "))).appendLine()

    sb.appendLine(if (he) "מחוץ לטווח המעבדה בבדיקה האחרונה:" else "Outside the lab's range in the latest test:")
    val out = r.markers.filter { it.outOfRange != null }.sortedByDescending { it.latest.source.drawDate }
    if (out.isEmpty()) sb.appendLine(if (he) "• אין" else "• None")
    out.forEach { line(it, outText(it, he)) }

    sb.appendLine().appendLine(if (he) "שינויים עקביים (3 בדיקות ומעלה, 15% ומעלה):" else "Consistent changes (3+ tests, 15%+):")
    val ch = r.markers.filter { it.change != null }.sortedByDescending { it.change!!.percent.abs() }
    if (ch.isEmpty()) sb.appendLine(if (he) "• אין" else "• None")
    ch.forEach { line(it, changeText(it, he)) }

    val noted = r.markers.filter { it.note != null && it.outOfRange == null && it.change == null }
    if (noted.isNotEmpty()) {
        sb.appendLine().appendLine(if (he) "הערות שלי על מדדים נוספים:" else "My notes on other markers:")
        noted.forEach { line(it, null) }
    }

    val regs = repo.activeRegimens()
    sb.appendLine().appendLine(if (he) "תוספים ותרופות שאני לוקח:" else "Supplements and medications I take:")
    if (regs.isEmpty()) sb.appendLine(if (he) "• לא נרשמו" else "• None recorded")
    regs.forEach { g -> sb.appendLine("• " + listOfNotNull(g.name, listOfNotNull(g.amount, g.unit).joinToString(" ").ifBlank { null }, g.schedule,
        g.startDate?.let { (if (he) "מ־" else "since ") + it }).joinToString(", ")) }

    val again = r.recheck.filter { it.reason == RecheckReason.DUE }
    if (again.isNotEmpty()) {
        sb.appendLine().appendLine(if (he) "נבדקו בעבר, ולא נבדקו שנה ומעלה:" else "Tested before, not in the last year or more:")
        again.forEach { g -> sb.appendLine("• ${systemName(g.system, he)}: " + g.markers.joinToString(", ") { markerName(it, he) } + (g.lastDate?.let { " ($it)" } ?: "")) }
    }

    val since = today.minusDays(90)
    val logs = repo.timeline().filter { it.kind in setOf("SYMPTOM", "SUPPLEMENT_DOSE", "SLEEP_QUALITY", "STRESS") && (it.at?.toLocalDate()?.isAfter(since) ?: false) }
    if (logs.isNotEmpty()) {
        sb.appendLine().appendLine(if (he) "דיווחים שלי ב־90 הימים האחרונים:" else "What I reported in the last 90 days:")
        logs.take(15).forEach { sb.appendLine("• ${it.at?.toLocalDate()} ${kindLabel(it.kind, he)}: ${it.detail}") }
    }

    val open = repo.reviewQueue().size
    if (open > 0) sb.appendLine().appendLine(if (he) "ערכים שעדיין לא אומתו מול המקור ולא נכללו: $open" else "Values not yet verified against the source, not included: $open")
    sb.appendLine().appendLine(if (he) "שאלות לרופא/ה:" else "Questions for the doctor:").appendLine("• ")
    return sb.toString()
}
