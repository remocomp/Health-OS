package os.health.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import os.health.app.data.Repo
import os.health.app.data.TimelineEntry
import os.health.core.labs.SeriesAnalysis
import java.math.RoundingMode

fun kindLabel(kind: String, he: Boolean): String = when (kind) {
    "CAFFEINE" -> if (he) "קפאין" else "Caffeine"
    "SLEEP_AWAKENING" -> if (he) "התעוררות" else "Woke up"
    "SLEEP_QUALITY" -> if (he) "שינה" else "Sleep"
    "STRESS" -> if (he) "לחץ" else "Stress"
    "EXERCISE" -> if (he) "אימון" else "Exercise"
    "SYMPTOM" -> if (he) "תסמין" else "Symptom"
    "SUPPLEMENT_DOSE" -> if (he) "תוסף" else "Supplement"
    "REGIMEN" -> if (he) "תוספים ותרופות" else "Supplements"
    "CARE_VISIT" -> if (he) "ביקור" else "Visit"
    "NOTE" -> if (he) "הערה" else "Note"
    "LAB_REPORT" -> if (he) "בדיקות" else "Lab report"
    "FOLLOW_UP" -> if (he) "מעקב" else "Follow-up"
    else -> kind
}

@Composable
fun TimelineScreen(entries: List<TimelineEntry>, hebrew: Boolean, onOpen: (TimelineEntry) -> Unit) {
    var query by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("ALL") }
    val shown = entries.filter { e ->
        (topic == "ALL" || (topic == "LABS") == (e.kind == "LAB_REPORT")) &&
            (query.isBlank() || (e.detail + " " + e.title + " " + kindLabel(e.kind, hebrew)).contains(query.trim(), ignoreCase = true))
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Timeline", "ציר זמן")) }
        item {
            OutlinedTextField(query, { query = it }, label = { Text(tr("Search", "חיפוש")) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL" to tr("All", "הכול"), "LABS" to tr("Labs", "בדיקות"), "LOGS" to tr("Logs", "רישומים")).forEach { (k, l) ->
                    FilterChip(topic == k, { topic = k }, { Text(l) })
                }
            }
        }
        if (shown.isEmpty()) item { Note(tr("No entries.", "אין רשומות.")) }
        items(shown, key = { it.id }) { e ->
            val date = e.at?.let { fmtDateTime(it, hebrew, e.hasTime) + if (e.approximate) tr(" (approx.)", " (משוער)") else "" }
                ?: tr("Date unknown", "תאריך לא ידוע")
            RowItem(kindLabel(e.kind, hebrew) + " · " + date, e.detail) { onOpen(e) }
        }
        item { Gap(24) }
    }
}

@Composable
fun AskScreen(
    hebrew: Boolean,
    search: (String) -> List<Repo.Hit>,
    analyses: List<SeriesAnalysis>,
    onOpenHit: (Repo.Hit) -> Unit,
    onSeries: (String) -> Unit,
    onVisit: () -> Unit,
    onPrevention: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Repo.Hit>?>(null) }
    var mode by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Ask", "שאלה")) }
        item {
            OutlinedTextField(q, { q = it }, label = { Text(tr("Search your record", "חיפוש ברשומה")) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 56.dp))
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { hits = search(q); mode = "search" }, enabled = q.isNotBlank()) { Text(tr("Search", "חיפוש")) }
            }
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip({ mode = "compare"; hits = null }, { Text(tr("Compare labs", "השוואת בדיקות")) })
                AssistChip(onPrevention, { Text(tr("Follow-ups", "מעקבים")) })
                AssistChip(onVisit, { Text(tr("Prepare doctor visit", "הכנה לביקור")) })
            }
            Note(tr("Factual mode: exact records, dates and comparisons. No AI engine is set up, so there is no interpretation. Asking never changes your record.",
                "מצב עובדתי: רשומות, תאריכים והשוואות מדויקים. לא הוגדר מנוע בינה מלאכותית, ולכן אין פרשנות. שאלה לעולם לא משנה את הרשומה."))
        }
        if (mode == "search") {
            val h = hits.orEmpty()
            if (h.isEmpty()) item { Note(tr("No matching records.", "לא נמצאו רשומות תואמות.")) }
            items(h) { hit -> RowItem(hit.title, ltr(hit.detail) + (hit.date?.let { " · $it" } ?: ""), tr("Source", "מקור")) { onOpenHit(hit) } }
        }
        if (mode == "compare") {
            val withDiff = analyses.filter { it.difference != null }
            if (withDiff.isEmpty()) item { Note(tr("No test has two comparable results yet.", "אין עדיין בדיקה עם שתי תוצאות שניתן להשוות.")) }
            items(withDiff) { a ->
                val d = a.difference!!
                val sign = if (d.absolute.signum() > 0) "+" else ""
                val name = if (hebrew) a.series.analyte?.nameHe ?: a.series.displayName else a.series.displayName
                RowItem(name, ltr("$sign${d.absolute.setScale(displayScale(a.series.points), RoundingMode.HALF_UP).toPlainString()} ${a.series.displayUnit ?: ""}") +
                    " · ${fmtDate(d.previous.source.drawDate!!, hebrew)} → ${fmtDate(d.latest.source.drawDate!!, hebrew)}") { onSeries(a.series.key) }
            }
        }
        item { Gap(24) }
    }
}

@Composable
fun VisitSummaryScreen(initial: String, onShare: (String) -> Unit, onBack: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    var confirm by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Visit summary", "סיכום לביקור"), onBack) }
        item {
            Note(tr("Edit freely. It is built only from verified records and what you reported. Nothing leaves the phone unless you share it.",
                "אפשר לערוך בחופשיות. הסיכום נבנה רק מרשומות מאומתות וממה שדיווחת. דבר לא יוצא מהטלפון אלא אם משתפים."))
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 320.dp))
            if (!confirm) OutlinedButton(onClick = { confirm = true }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("Share…", "שיתוף…")) }
            else {
                Note(tr("This shares plain, unencrypted text with the app you choose.", "השיתוף שולח טקסט פתוח, לא מוצפן, לאפליקציה שתבחר."), warn = true)
                Button(onClick = { onShare(text); confirm = false }, modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("Share as plain text", "שיתוף כטקסט פתוח")) }
            }
        }
    }
}

/** Short, editable visit summary from verified data only. No interpretation, no advice. */
fun buildVisitSummary(repo: Repo, he: Boolean): String {
    val sb = StringBuilder()
    val analyses = repo.analyses()
    val today = java.time.LocalDate.now(repo.zone)
    sb.appendLine(if (he) "סיכום לביקור · $today" else "Visit summary · $today").appendLine()
    sb.appendLine(if (he) "בדיקות (האחרונה, ומה השתנה מהקודמת):" else "Lab results (latest, and change from previous):")
    if (analyses.isEmpty()) sb.appendLine(if (he) "• אין תוצאות מאומתות" else "• No verified results")
    analyses.forEach { a ->
        val last = a.series.points.last()
        val name = if (he) a.series.analyte?.nameHe ?: a.series.displayName else a.series.displayName
        val date = last.source.drawDate?.toString() ?: "?"
        val diff = a.difference?.let { d -> " (" + (if (d.absolute.signum() > 0) "+" else "") + d.absolute.setScale(displayScale(a.series.points), RoundingMode.HALF_UP).toPlainString() +
            (if (he) " מאז " else " since ") + d.previous.source.drawDate + ")" } ?: ""
        sb.appendLine("• $name: ${valueText(last, a.series.displayUnit, displayScale(a.series.points)).replace("⁦", "").replace("⁩", "")} · $date$diff")
    }
    val since = today.minusDays(90)
    val logs = repo.timeline().filter { it.kind in setOf("SYMPTOM", "SUPPLEMENT_DOSE", "SLEEP_QUALITY", "STRESS") && (it.at?.toLocalDate()?.isAfter(since) ?: false) }
    sb.appendLine().appendLine(if (he) "דיווחים שלי ב־90 הימים האחרונים:" else "What I reported in the last 90 days:")
    if (logs.isEmpty()) sb.appendLine(if (he) "• אין" else "• None")
    logs.take(15).forEach { sb.appendLine("• ${it.at?.toLocalDate()} ${kindLabel(it.kind, he)}: ${it.detail}") }
    val open = repo.reviewQueue().size
    sb.appendLine().appendLine(if (he) "אי ודאות:" else "Uncertainties:")
    sb.appendLine(if (open > 0) (if (he) "• ערכים שעדיין לא אומתו מול המקור: $open (לא נכללו)" else "• Values not yet verified against the source: $open (not included)")
        else (if (he) "• כל הערכים שנכללו אומתו" else "• All included values were verified"))
    sb.appendLine().appendLine(if (he) "שאלות לרופא/ה:" else "Questions for the doctor:").appendLine("• ")
    return sb.toString()
}
