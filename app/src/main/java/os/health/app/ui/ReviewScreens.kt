package os.health.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import os.health.app.data.LabReportEntity
import os.health.app.data.LabResultEntity
import os.health.app.data.RowDecision
import os.health.app.importer.BatchSummary
import os.health.core.importer.RowIssue
import os.health.core.labs.NumberReader
import os.health.core.labs.ParsedNumber

@Composable
fun ImportPreview(s: BatchSummary, hebrew: Boolean, onCommit: () -> Unit, onDiscard: () -> Unit, onBack: () -> Unit) {
    var mine by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Import summary", "סיכום ייבוא"), onBack) }
        item {
            val range = if (s.firstDate != null) "${s.firstDate} → ${s.lastDate}" else tr("no dates", "ללא תאריכים")
            KeyValue(tr("Reports", "דוחות"), ltr("${s.completed} / ${s.documents}"))
            KeyValue(tr("Collection dates", "תאריכי לקיחה"), ltr(range))
            if (s.undatedDocuments > 0) KeyValue(tr("Without a collection date", "ללא תאריך לקיחה"), ltr(s.undatedDocuments.toString()))
            KeyValue(tr("Different tests", "בדיקות שונות"), ltr(s.uniqueMarkers.toString()))
            KeyValue(tr("Results", "תוצאות"), ltr(s.results.toString()))
            KeyValue(tr("Ready to confirm", "מוכנות לאישור"), ltr(s.reliable.toString()))
            KeyValue(tr("Need checking", "דורשות אימות"), ltr(s.needsReview.toString()))
            if (s.conflicts > 0) KeyValue(tr("Conflicting values", "ערכים סותרים"), ltr(s.conflicts.toString()))
            if (s.duplicateDocuments + s.duplicateRows > 0) KeyValue(tr("Already in the record (skipped)", "כבר קיימים (דולגו)"), ltr("${s.duplicateDocuments + s.duplicateRows}"))
            if (s.pendingOriginals > 0) KeyValue(tr("Original file pending", "קובץ מקור חסר"), ltr(s.pendingOriginals.toString()))
        }
        if (s.failed.isNotEmpty()) {
            item { Section(tr("Not imported", "לא יובאו")) }
            items(s.failed) { f -> Note("${f.name ?: f.documentId ?: ""}: ${f.reason}", warn = true) }
        }
        item {
            Gap()
            Note(tr("Values needing checking are not used anywhere until you confirm each one beside its source.",
                "ערכים שדורשים אימות לא משמשים לשום דבר עד שמאשרים כל אחד מול המקור."))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(mine, { mine = it })
                Text(tr("These reports are mine (not another person's)", "הדוחות האלה שלי (לא של אדם אחר)"), style = MaterialTheme.typography.bodyLarge)
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onCommit, enabled = mine && s.completed > 0, modifier = Modifier.weight(1f)) {
                    Text(tr("Confirm ${s.reliable} values", "אישור ${ltr(s.reliable.toString())} ערכים"))
                }
                OutlinedButton(onClick = onDiscard, modifier = Modifier.weight(1f)) { Text(tr("Discard import", "ביטול הייבוא")) }
            }
        }
    }
}

data class ReviewItem(val row: LabResultEntity, val report: LabReportEntity?)

@Composable
fun ReviewList(items: List<ReviewItem>, hebrew: Boolean, onOpen: (String) -> Unit, onBack: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Values to check", "ערכים לאימות"), onBack) }
        if (items.isEmpty()) item { Note(tr("Nothing waiting.", "אין ערכים ממתינים.")) }
        items(items) { (r, rep) ->
            RowItem(r.rawName, ltr(r.rawRow) + " · " + (rep?.collectedOn ?: tr("date missing", "תאריך חסר")),
                if (r.reviewState == "CONFLICT") tr("Conflict", "סתירה") else tr("Check", "לאימות"), warn = true) { onOpen(r.id) }
        }
    }
}

fun issueText(i: String, he: Boolean) = runCatching { RowIssue.valueOf(i) }.getOrNull()?.let { if (he) it.he else it.en } ?: i

@Composable
fun ReviewRowScreen(item: ReviewItem, page: Bitmap?, hebrew: Boolean, onDecision: (RowDecision) -> Unit, onBack: () -> Unit) {
    val r = item.row
    val read = NumberReader.read(r.rawValue)
    var value by remember { mutableStateOf((read as? ParsedNumber.Ok)?.value?.toPlainString() ?: r.decimalValue ?: "") }
    var unit by remember { mutableStateOf(r.unit ?: "") }
    var qualifier by remember { mutableStateOf(r.qualifier ?: (read as? ParsedNumber.Ok)?.qualifier?.symbol ?: "=") }
    val valid = NumberReader.read(value) is ParsedNumber.Ok
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(r.rawName, onBack) }
        item {
            Section(tr("Exactly as written in the report", "בדיוק כפי שכתוב בדוח"))
            Note(ltr(r.rawRow))
            if (r.issues.isNotBlank()) r.issues.split(',').forEach { Note(issueText(it, hebrew), warn = true) }
            if (r.reviewState == "CONFLICT") Note(tr("Another value exists for this test on the same date. Keep both, or choose this one to replace it.",
                "קיים ערך אחר לבדיקה הזו באותו תאריך. אפשר להשאיר את שניהם, או לבחור בערך הזה במקומו."), warn = true)
        }
        item { SourcePage(page, tr("Page ${r.page}", "עמוד ${ltr(r.page.toString())}")) }
        item {
            Section(tr("Confirm the value", "אישור הערך"))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("<", "<=", "=", ">=", ">").forEach { q ->
                        TextButton(onClick = { qualifier = q }) { Text(if (q == qualifier) "[$q]" else q, fontFamily = FontFamily.Monospace) }
                    }
                }
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value, { value = it }, label = { Text(tr("Value", "ערך")) }, isError = !valid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(unit, { unit = it }, label = { Text(tr("Unit", "יחידה")) }, modifier = Modifier.weight(1f))
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onDecision(RowDecision.Accept(value, qualifier, unit.ifBlank { null })) }, enabled = valid, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Matches the report: confirm", "תואם לדוח: אישור"))
                }
                if (r.reviewState == "CONFLICT") OutlinedButton(onClick = { onDecision(RowDecision.KeepThisOne) }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("This value replaces the other one", "הערך הזה מחליף את הקודם"))
                }
                OutlinedButton(onClick = { onDecision(RowDecision.TextOnly) }, modifier = Modifier.fillMaxWidth()) { Text(tr("Keep as text only", "שמירה כטקסט בלבד")) }
                TextButton(onClick = { onDecision(RowDecision.Reject) }, modifier = Modifier.fillMaxWidth()) { Text(tr("Not a result, discard row", "זו לא תוצאה, להסיר")) }
            }
        }
    }
}

@Composable
fun SourcePage(page: Bitmap?, label: String) {
    Section(label)
    if (page == null) Note(tr("The original file is not available for this row.", "קובץ המקור לא זמין לשורה הזו."))
    else Row(Modifier.horizontalScroll(rememberScrollState())) {
        Image(page.asImageBitmap(), label, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
    }
}

@Composable
fun SourceViewer(page: Bitmap?, pageNo: Int, quote: String?, transcript: String?, onBack: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Source", "מקור"), onBack) }
        if (quote != null) item { Section(tr("Row", "שורה")); Note(ltr(quote)) }
        if (transcript != null) item { Section(tr("Original transcript", "התמלול המקורי")); Note(transcript) }
        if (transcript == null) item { SourcePage(page, tr("Page $pageNo", "עמוד ${ltr(pageNo.toString())}")) }
    }
}
