package os.health.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import os.health.core.care.CareStatus
import os.health.core.labs.SeriesAnalysis
import os.health.core.labs.SeriesPoint
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class HubSection(val title: String, val count: Int, val route: Route)

@Composable
fun HealthHub(sections: List<HubSection>, onOpen: (Route) -> Unit, onUpload: () -> Unit, onWrite: () -> Unit,
              extras: List<Pair<String, Route>> = emptyList()) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Health", "בריאות")) }
        if (sections.isEmpty()) item { Note(tr("Nothing recorded yet. Add lab reports or a log to begin.", "עדיין לא נרשם דבר. אפשר להתחיל בהעלאת בדיקות או ברישום.")) }
        items(sections) { s -> RowItem(s.title, null, ltr(s.count.toString())) { onOpen(s.route) } }
        item {
            Section(tr("Add", "הוספה"))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onUpload, modifier = Modifier.weight(1f)) { Text(tr("Upload tests", "העלאת בדיקות")) }
                OutlinedButton(onClick = onWrite, modifier = Modifier.weight(1f)) { Text(tr("Write", "כתיבה")) }
            }
        }
        items(extras.filter { e -> sections.none { it.route == e.second } }) { (t, r) -> RowItem(t, null, null) { onOpen(r) } }
    }
}

/** Decimal places worth showing for a series: those of its original, unconverted values (max 2). */
fun displayScale(points: List<SeriesPoint>): Int =
    points.filter { !it.converted && it.source.value.number != null }.maxOfOrNull { maxOf(0, it.source.value.number!!.stripTrailingZeros().scale()) }
        ?.coerceAtMost(2) ?: 1

fun valueText(p: SeriesPoint, unit: String?, scale: Int? = null): String {
    val v = p.source.value
    val n = p.displayValue
    if (n != null && p.converted) {
        // Never show more precision than the lab reported: approximate, with the original beside it.
        val sc = scale ?: 0
        return ltr("≈" + n.setScale(sc, RoundingMode.HALF_UP).toPlainString() + " " + (unit ?: "") + " (" +
            v.number!!.stripTrailingZeros().toPlainString() + " " + (p.source.unit ?: "") + ")")
    }
    val shown = when {
        n != null -> n.setScale(maxOf(0, minOf(2, n.stripTrailingZeros().scale())), RoundingMode.HALF_UP).toPlainString()
        v.number != null -> (v.qualifier?.symbol?.takeIf { it != "=" } ?: "") + v.number!!.stripTrailingZeros().toPlainString()
        else -> v.text
    }
    return ltr(listOfNotNull(shown, (if (n != null) unit else p.source.unit)?.takeIf { v.number != null }).joinToString(" "))
}

fun systemName(s: String, he: Boolean) = when (s) {
    "metabolic" -> if (he) "מטבולי" else "Metabolic"
    "lipids" -> if (he) "שומנים בדם" else "Lipids"
    "kidney" -> if (he) "כליות" else "Kidney"
    "vitamins" -> if (he) "ויטמינים" else "Vitamins"
    "iron" -> if (he) "ברזל" else "Iron"
    "blood count" -> if (he) "ספירת דם" else "Blood count"
    "thyroid" -> if (he) "בלוטת התריס" else "Thyroid"
    "liver" -> if (he) "כבד" else "Liver"
    "hormones" -> if (he) "הורמונים" else "Hormones"
    "electrolytes" -> if (he) "מלחים ומינרלים" else "Electrolytes"
    "proteins" -> if (he) "חלבונים" else "Proteins"
    "coagulation" -> if (he) "קרישה" else "Coagulation"
    "inflammation" -> if (he) "דלקת" else "Inflammation"
    "immunology" -> if (he) "חיסון ונוגדנים" else "Immunology"
    "muscle" -> if (he) "שריר" else "Muscle"
    "urine" -> if (he) "שתן" else "Urine"
    else -> if (he) "אחר" else "Other"
}

@Composable
fun SeriesDetail(a: SeriesAnalysis, hebrew: Boolean, onPoint: (SeriesPoint) -> Unit, onBack: () -> Unit,
                 insight: os.health.core.insights.MarkerInsight? = null, onSaveNote: (String, String) -> Unit = { _, _ -> }) {
    val name = if (hebrew) a.series.analyte?.nameHe ?: a.series.displayName else a.series.displayName
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(name, onBack) }
        item { SeriesChart(a, onPoint, insight?.linked.orEmpty(), insight?.range?.takeIf { insight.latest.converted.not() }) }
        insight?.let { m -> item { MarkerInsightBlock(m, hebrew, onSaveNote) } }
        a.difference?.let { d ->
            item {
                Section(tr("Latest compared with previous", "האחרונה לעומת הקודמת"))
                val sign = if (d.absolute.signum() > 0) "+" else ""
                val abs = d.absolute.setScale(displayScale(a.series.points), RoundingMode.HALF_UP).toPlainString()
                val pct = d.percent?.let { " (${if (it.signum() > 0) "+" else ""}${it.toPlainString()}%)" } ?: ""
                KeyValue(tr("Difference", "הפרש"), ltr("$sign$abs ${a.series.displayUnit ?: ""}$pct"))
                KeyValue(tr("Between", "בין"), "${fmtDate(d.previous.source.drawDate!!, hebrew)} → ${fmtDate(d.latest.source.drawDate!!, hebrew)}")
                if (a.comparableDraws < 3) Note(tr("Two results describe a difference, not a trend.", "שתי תוצאות מתארות הפרש, לא מגמה."))
                if (d.labChanged) Note(tr("Different laboratories.", "מעבדות שונות."), warn = true)
                if (d.methodChanged) Note(tr("Method differs or is unknown.", "השיטה שונה או לא ידועה."), warn = true)
                if (d.unitConverted) Note(tr("Converted to ${a.series.displayUnit} with a tested factor.", "הומר ל־${ltr(a.series.displayUnit ?: "")} במקדם שנבדק."))
            }
        }
        a.trend?.let { item { Note(tr("Trend: ${it.description} (rule ${it.ruleId} v${it.ruleVersion})", "מגמה: ${it.description}")) } }
        val notes = if (insight != null) a.notes.filterNot { it.startsWith("Fewer than") || it.startsWith("No validated trend rule") } else a.notes
        if (notes.isNotEmpty()) item {
            Section(tr("Notes", "הערות"))
            notes.forEach { Text("• " + noteText(it, hebrew), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) }
        }
        item { Section(tr("All results", "כל התוצאות")) }
        items(a.series.points.reversed()) { p ->
            val s = p.source
            val date = s.drawDate?.let { fmtDate(it, hebrew) + if (s.datePrecision != os.health.core.labs.DatePrecision.DAY) tr(" (approx.)", " (משוער)") else "" }
                ?: tr("date missing", "תאריך חסר")
            val ref = s.referenceText?.let { tr("Lab range ", "טווח המעבדה ") + ltr(it) }
            RowItem(valueText(p, a.series.displayUnit, displayScale(a.series.points)), listOfNotNull(date, s.labName, ref).joinToString(" · "),
                status = tr("Source", "מקור")) { onPoint(p) }
        }
        item { Gap(24) }
    }
}

private fun noteText(n: String, he: Boolean): String {
    if (!he) return n
    return when {
        n.startsWith("Fewer than") -> "פחות משלוש בדיקות שניתן להשוות: היסטוריה בלבד, ללא מגמה"
        n.startsWith("No validated trend rule") -> "אין כלל מגמה מאומת לבדיקה זו: היסטוריה בלבד"
        n.contains("reported as a limit") -> "ערכים שדווחו כגבול (למשל ${ltr("<5")}) מוצגים אך לא משמשים לחישוב"
        n.contains("approximate date") -> "תוצאות עם תאריך משוער לא משמשות לחישוב"
        n.startsWith("More than one value") -> "יותר מערך אחד באותו יום; ימים אלה לא נכללים בהשוואה"
        else -> n
    }
}

/** Points only, placed by real date. No lines between points, so gaps are never drawn as data. */
@Composable
fun SeriesChart(a: SeriesAnalysis, onPoint: (SeriesPoint) -> Unit, regimens: List<os.health.core.insights.RegimenRef> = emptyList(),
                labRange: os.health.core.insights.RefRange? = null) {
    val pts = a.series.points.filter { it.displayValue != null && it.source.drawDate != null }
    if (pts.size < 2) return
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline
    val warnColor = MaterialTheme.colorScheme.error
    val first = pts.first().source.drawDate!!; val last = pts.last().source.drawDate!!
    val span = maxOf(1L, ChronoUnit.DAYS.between(first, last))
    val dMin = pts.minOf { it.displayValue!! }; val dMax = pts.maxOf { it.displayValue!! }
    val dSpan = (dMax - dMin).takeIf { it.signum() > 0 } ?: dMax.abs().takeIf { it.signum() > 0 } ?: BigDecimal.ONE
    // A lab limit is drawn when it sits near the data (within half the data's spread); far limits would flatten the points.
    val near = dSpan.multiply(BigDecimal("0.5"))
    val limits = listOfNotNull(labRange?.low, labRange?.high).filter { it >= dMin - near && it <= dMax + near }
    val min = (limits + dMin).min(); val max = (limits + dMax).max()
    val range = (max - min).takeIf { it.signum() > 0 } ?: BigDecimal.ONE
    val desc = tr("Chart of ${pts.size} results", "תרשים של ${pts.size} תוצאות")
    var positions by remember { mutableStateOf(listOf<Pair<Offset, SeriesPoint>>()) }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val sc = displayScale(a.series.points)
    Canvas(Modifier.fillMaxWidth().height(200.dp).padding(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 30.dp)
        .semantics { contentDescription = desc }
        .pointerInput(pts) { detectTapGestures { tap -> positions.minByOrNull { (o, _) -> (o - tap).getDistance() }?.let { (o, p) -> if ((o - tap).getDistance() < 80f) onPoint(p) } } }) {
        val w = size.width; val h = size.height
        listOf(0f, 0.5f, 1f).forEach { f -> drawLine(grid, Offset(0f, h * f), Offset(w, h * f), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))) }
        val pos = pts.map { p ->
            val x = w * ChronoUnit.DAYS.between(first, p.source.drawDate!!).toFloat() / span
            val y = h - h * ((p.displayValue!! - min).toFloat() / range.toFloat())
            Offset(x, y) to p
        }
        positions = pos
        limits.forEach { lim ->
            val y = h - h * ((lim - min).toFloat() / range.toFloat())
            drawLine(warnColor, Offset(0f, y), Offset(w, y), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            val t = measurer.measure(lim.stripTrailingZeros().toPlainString(), labelStyle.copy(color = warnColor))
            drawText(t, topLeft = Offset(0f, (y - t.size.height - 2f).coerceAtLeast(0f)))
        }
        // Start of a related supplement or medication, by date only.
        regimens.mapNotNull { r -> r.start?.takeIf { !it.isBefore(first) && !it.isAfter(last) }?.let { it to r.name } }.forEach { (d, name) ->
            val x = w * ChronoUnit.DAYS.between(first, d).toFloat() / span
            drawLine(grid, Offset(x, -20f), Offset(x, h), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
            val t = measurer.measure(name.take(14), labelStyle)
            drawText(t, topLeft = Offset((x + 6f).coerceAtMost(w - t.size.width), -24f - t.size.height / 2f))
        }
        var lastValueRight = -100f; var lastValueAbove = true; var lastDateRight = -100f
        pos.forEach { (o, p) ->
            drawCircle(color, 9f, o); drawCircle(color.copy(alpha = 0.25f), 16f, o, style = Stroke(2f))
            val label = measurer.measure(p.displayValue!!.setScale(sc, RoundingMode.HALF_UP).toPlainString(), labelStyle)
            val lx = (o.x - label.size.width / 2f).coerceIn(0f, w - label.size.width)
            // Alternate above and below when two labels would touch.
            val clash = lx < lastValueRight + 4f
            val above = if (clash) !lastValueAbove else o.y - 22f - label.size.height >= 0
            val ly = if (above) o.y - 18f - label.size.height else o.y + 18f
            drawText(label, topLeft = Offset(lx, ly.coerceIn(0f, h - label.size.height)))
            lastValueRight = lx + label.size.width; lastValueAbove = above
            val d = measurer.measure(p.source.drawDate.toString().substring(0, 7), labelStyle)
            val dx = (o.x - d.size.width / 2f).coerceIn(0f, w - d.size.width)
            if (dx > lastDateRight + 6f) { drawText(d, topLeft = Offset(dx, h + 6f)); lastDateRight = dx + d.size.width }
        }
    }
}

data class CareRow(val id: String, val title: String, val due: LocalDate?, val status: CareStatus)

@Composable
fun PreventionScreen(items: List<CareRow>, hebrew: Boolean, onAdd: (String, LocalDate?) -> Unit, onDone: (String) -> Unit, onBack: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var months by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Prevention", "מעקב מונע"), onBack) }
        if (items.isEmpty()) item { Note(tr("No follow-ups yet. Nothing is assumed: add the ones you want reminders for.",
            "אין עדיין מעקבים. שום דבר לא מונח מראש: מוסיפים רק את מה שרוצים תזכורת עבורו.")) }
        items(items) { c ->
            val status = when (c.status) {
                CareStatus.UNSCHEDULED -> tr("No record yet", "אין רישום עדיין")
                CareStatus.SCHEDULED -> c.due?.let { fmtDate(it, hebrew) } ?: ""
                CareStatus.DUE -> tr("Due", "הגיע המועד")
                CareStatus.SNOOZED -> tr("Later", "נדחה")
                CareStatus.DONE -> tr("Done", "בוצע")
            }
            RowItem(c.title, c.due?.let { tr("Due ", "מועד ") + fmtDate(it, hebrew) }, status, warn = c.status == CareStatus.DUE)
            if (c.status != CareStatus.DONE) androidx.compose.material3.TextButton(onClick = { onDone(c.id) },
                modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("Mark as done", "סימון שבוצע")) }
        }
        item {
            Section(tr("Add a follow-up", "הוספת מעקב"))
            Column(Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text(tr("What (e.g. dermatologist)", "מה (למשל רופא עור)")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(months, { months = it.filter(Char::isDigit).take(3) }, label = { Text(tr("In how many months (optional)", "בעוד כמה חודשים (לא חובה)")) }, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    onAdd(title.trim(), months.toIntOrNull()?.let { LocalDate.now().plusMonths(it.toLong()) }); title = ""; months = ""
                }, enabled = title.isNotBlank(), modifier = Modifier.padding(top = 8.dp)) { Text(tr("Add", "הוספה")) }
            }
        }
    }
}
