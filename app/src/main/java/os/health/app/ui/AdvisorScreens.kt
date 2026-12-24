package os.health.app.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import os.health.app.data.AdvisorReportEntity
import os.health.app.data.Repo
import os.health.app.vault.ProviderConfig
import os.health.core.advisor.AdvisorProfile
import os.health.core.advisor.AdvisorReply
import os.health.core.advisor.AdvisorReplies
import java.time.Instant
import java.time.ZoneId

data class AdvisorHomeData(
    val provider: ProviderConfig?,
    val consented: Boolean,
    val reports: List<AdvisorReportEntity>,
    val experiments: List<Repo.ExperimentView>,
)

fun providerLabel(name: String) = when (name) { "gemini" -> "Gemini"; "anthropic" -> "Claude"; else -> "OpenAI / compatible" }

private fun whenText(ms: Long, he: Boolean) = fmtDate(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate(), he)

@Composable
fun AdvisorHome(
    data: AdvisorHomeData?,
    hebrew: Boolean,
    busy: String?,
    onReview: () -> Unit,
    onAsk: () -> Unit,
    onSetup: () -> Unit,
    onPreview: () -> Unit,
    onOpen: (String) -> Unit,
    onEndExperiment: (String, String) -> Unit,
    onBack: () -> Unit,
    status: String? = null,
) {
    var ending by remember { mutableStateOf<Repo.ExperimentView?>(null) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Advisor", "יועץ"), onBack) }
        if (data == null) return@LazyColumn
        if (data.provider == null) {
            item {
                Note(tr("The advisor reads your tests, watch data, supplements and notes, and answers with specific guidance: what matters, what to change, which supplements to keep or drop, and what to test next. It needs an AI key of your own (Gemini has a free one).",
                    "היועץ קורא את הבדיקות, נתוני השעון, התוספים וההערות שלך, ומחזיר הנחיות ספציפיות: מה חשוב, מה לשנות, אילו תוספים להמשיך או להפסיק, ומה לבדוק בפעם הבאה. צריך מפתח AI משלך (ל־Gemini יש מפתח חינמי)."))
                Button(onClick = onSetup, modifier = Modifier.padding(16.dp)) { Text(tr("Connect an AI", "חיבור ל־AI")) }
            }
            return@LazyColumn
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { if (data.consented) onReview() else onPreview() }, enabled = busy == null, modifier = Modifier.weight(1f)) {
                    Text(tr("Full review", "סקירה מלאה"))
                }
                OutlinedButton(onClick = onAsk, enabled = busy == null, modifier = Modifier.weight(1f)) { Text(tr("Ask", "שאלה")) }
            }
            if (busy != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
                Note(status ?: tr("Analysing everything. This can take up to a minute or two.", "מנתח את כל הנתונים. זה יכול לקחת עד דקה או שתיים."))
            }
        }
        val latest = data.reports.firstOrNull { it.kind == "REVIEW" }
        val latestReply = latest?.let { AdvisorReplies.parse(it.body) }
        if (latest != null && latestReply != null) {
            item {
                Section(tr("Latest review", "הסקירה האחרונה") + " · " + whenText(latest.createdAt, hebrew))
                Note(latestReply.summary)
                TextButton(onClick = { onOpen(latest.id) }, modifier = Modifier.padding(horizontal = 12.dp)) { Text(tr("Open the full review", "לסקירה המלאה")) }
            }
        } else item { Note(tr("No review yet. Tap Full review to start.", "עדיין אין סקירה. \"סקירה מלאה\" כדי להתחיל.")) }

        val active = data.experiments.filter { it.e.status == "ACTIVE" }
        if (active.isNotEmpty()) {
            item { Section(tr("Experiments", "ניסויים")) }
            items(active, key = { it.e.id }) { v ->
                RowItem(v.e.title, listOfNotNull(
                    v.e.change,
                    v.e.baseline?.let { tr("start: ", "בהתחלה: ") + ltr(it) },
                    v.latest?.let { tr("now: ", "עכשיו: ") + ltr(it) },
                    v.e.retestDate?.let { tr("retest ", "בדיקה חוזרת ") + fmtDate(java.time.LocalDate.parse(it), hebrew) },
                ).joinToString(" · "), status = tr("Active", "פעיל")) { ending = v }
            }
        }
        val done = data.experiments.filter { it.e.status != "ACTIVE" }
        if (done.isNotEmpty()) items(done, key = { it.e.id }) { v ->
            RowItem(v.e.title, listOfNotNull(v.e.baseline?.let { tr("start: ", "בהתחלה: ") + ltr(it) }, v.latest?.let { tr("after: ", "אחרי: ") + ltr(it) }).joinToString(" · "),
                status = if (v.e.status == "DONE") tr("Done", "הסתיים") else tr("Stopped", "הופסק"))
        }

        if (data.reports.isNotEmpty()) {
            item { Section(tr("History", "היסטוריה")) }
            items(data.reports, key = { it.id }) { r ->
                val title = if (r.kind == "REVIEW") tr("Full review", "סקירה מלאה") else (r.question ?: "")
                val sub = if (r.kind == "REVIEW") AdvisorReplies.parse(r.body)?.summary?.take(90) else r.body.take(90)
                RowItem(title, listOfNotNull(whenText(r.createdAt, hebrew), sub).joinToString(" · ")) { onOpen(r.id) }
            }
        }
        item {
            Gap(8)
            Note(tr("Connected: ", "מחובר: ") + providerLabel(data.provider.name) + " · " + ltr(data.provider.model.removePrefix("models/")))
            Row(Modifier.padding(horizontal = 12.dp)) {
                TextButton(onClick = onSetup) { Text(tr("Settings and profile", "הגדרות ופרופיל")) }
                TextButton(onClick = onPreview) { Text(tr("What is sent", "מה נשלח")) }
            }
            Note(tr("The advisor is an AI reading your own data. It can be wrong. Medicines and values far outside range are for your doctor.",
                "היועץ הוא AI שקורא את הנתונים שלך. הוא יכול לטעות. תרופות וערכים רחוקים מהטווח הם החלטה של הרופא."))
            Gap(24)
        }
    }
    ending?.let { v ->
        var note by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { ending = null }, title = { Text(v.e.title) },
            text = {
                Column {
                    Text(listOfNotNull(v.e.baseline?.let { tr("Start: ", "בהתחלה: ") + it }, v.latest?.let { tr("Now: ", "עכשיו: ") + it })
                        .joinToString("\n").ifBlank { tr("No new result yet.", "עדיין אין תוצאה חדשה.") })
                    OutlinedTextField(note, { note = it.take(200) }, placeholder = { Text(tr("What happened (optional)", "מה קרה (לא חובה)")) })
                }
            },
            confirmButton = { TextButton(onClick = { onEndExperiment(v.e.id, "DONE" + "|" + note); ending = null }) { Text(tr("Mark done", "הסתיים")) } },
            dismissButton = { TextButton(onClick = { onEndExperiment(v.e.id, "STOPPED" + "|" + note); ending = null }) { Text(tr("Stop", "הפסקה")) } })
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) { Column(Modifier.padding(14.dp)) { content() } }
}

private fun verdictLabel(v: String, he: Boolean) = when (v.lowercase()) {
    "keep" -> if (he) "להמשיך" else "Keep"
    "adjust" -> if (he) "לשנות" else "Adjust"
    "stop" -> if (he) "להפסיק" else "Stop"
    "consider" -> if (he) "לשקול" else "Consider"
    else -> v
}

private fun priorityLabel(p: String, he: Boolean) = when (p.lowercase()) {
    "high" -> if (he) "עדיפות גבוהה" else "High priority"
    "low" -> if (he) "עדיפות נמוכה" else "Low priority"
    else -> if (he) "עדיפות בינונית" else "Medium priority"
}

private fun strengthLabel(s: String, he: Boolean) = when (s.lowercase()) {
    "strong" -> if (he) "ראיות חזקות" else "strong evidence"
    "moderate" -> if (he) "ראיות בינוניות" else "moderate evidence"
    "weak" -> if (he) "ראיות חלשות" else "weak evidence"
    else -> null
}

@Composable
fun AdvisorReportScreen(
    r: AdvisorReportEntity,
    hebrew: Boolean,
    started: Set<String>,
    onStart: (AdvisorReply.SuggestedExperiment) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val reply = if (r.kind == "REVIEW") AdvisorReplies.parse(r.body) else null
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(if (r.kind == "REVIEW") tr("Full review", "סקירה מלאה") else tr("Answer", "תשובה"), onBack) }
        item { Note(whenText(r.createdAt, hebrew) + " · " + providerLabel(r.provider) + " · " + ltr(r.model.removePrefix("models/"))) }
        if (r.kind == "ASK") {
            item {
                Section(tr("Question", "שאלה")); Text(r.question.orEmpty(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp))
                Section(tr("Answer", "תשובה")); Text(r.body, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 20.dp))
            }
        } else if (reply == null) {
            item { Note(tr("This review could not be read.", "אי אפשר לקרוא את הסקירה הזו."), warn = true) }
        } else {
            item { Section(tr("The picture", "התמונה הכללית")); Note(reply.summary) }
            if (reply.findings.isNotEmpty()) item { Section(tr("What matters", "מה חשוב")) }
            items(reply.findings) { f ->
                Card {
                    Text(f.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(priorityLabel(f.priority, hebrew), strengthLabel(f.strength, hebrew)).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = if (f.priority.equals("high", true)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (f.detail.isNotBlank()) { Gap(4); Text(f.detail, style = MaterialTheme.typography.bodyMedium) }
                    if (f.evidence.isNotBlank()) { Gap(4); Text(tr("Data: ", "נתונים: ") + f.evidence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (f.action.isNotBlank()) { Gap(6); Text(tr("What to do: ", "מה לעשות: ") + f.action, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
                }
            }
            if (reply.supplements.isNotEmpty()) item { Section(tr("Supplements", "תוספים")) }
            items(reply.supplements) { s ->
                Card {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(verdictLabel(s.verdict, hebrew), style = MaterialTheme.typography.labelLarge,
                            color = if (s.verdict.lowercase() in setOf("stop", "adjust")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                    if (s.reason.isNotBlank()) Text(s.reason, style = MaterialTheme.typography.bodyMedium)
                    if (s.action.isNotBlank()) { Gap(4); Text(s.action, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
                }
            }
            if (reply.experiments.isNotEmpty()) item { Section(tr("Experiments to try", "ניסויים מוצעים")) }
            items(reply.experiments) { e ->
                Card {
                    Text(e.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(e.change, style = MaterialTheme.typography.bodyMedium)
                    if (e.measure.isNotBlank()) Text(tr("How to judge: ", "איך נדע: ") + e.measure, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(tr("${e.weeks} weeks", "${ltr(e.weeks.toString())} שבועות") + (e.marker.takeIf { it.isNotBlank() }?.let { " · " + ltr(it) } ?: ""),
                        style = MaterialTheme.typography.labelMedium)
                    if (e.title in started) Text(tr("Started", "התחיל"), color = MaterialTheme.colorScheme.primary)
                    else TextButton(onClick = { onStart(e) }) { Text(tr("Start this experiment", "להתחיל את הניסוי")) }
                }
            }
            if (reply.nextTests.isNotEmpty()) item {
                Section(tr("Next blood test", "לבדיקה הבאה"))
                reply.nextTests.forEach { t -> KeyValueWrap(t.test, t.why) }
            }
            if (reply.doctorQuestions.isNotEmpty()) item {
                Section(tr("Questions for the doctor", "שאלות לרופא"))
                reply.doctorQuestions.forEachIndexed { i, q -> Text("${i + 1}. $q", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp)) }
            }
            if (reply.caveats.isNotBlank()) item { Gap(8); Note(reply.caveats) }
        }
        item {
            Gap(8)
            TextButton(onClick = onDelete, modifier = Modifier.padding(horizontal = 12.dp)) { Text(tr("Delete", "מחיקה"), color = MaterialTheme.colorScheme.error) }
            Gap(24)
        }
    }
}

@Composable
private fun KeyValueWrap(k: String, v: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
        Text(k, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        if (v.isNotBlank()) Text(v, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AdvisorAskScreen(hebrew: Boolean, busy: Boolean, consented: Boolean, onSend: (String) -> Unit, onPreview: () -> Unit, onBack: () -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(tr("Ask the advisor", "שאלה ליועץ"), onBack)
        Note(tr("It answers with all your data in view: tests, watch, supplements and notes.", "היועץ עונה כשכל הנתונים שלך מולו: בדיקות, שעון, תוספים והערות."))
        OutlinedTextField(q, { q = it.take(600) }, minLines = 3,
            placeholder = { Text(tr("e.g. Why am I taking magnesium? Should I add omega 3?", "למשל: למה אני לוקח מגנזיום? כדאי להוסיף אומגה 3?")) },
            modifier = Modifier.fillMaxWidth().padding(16.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(tr("Why am I taking each supplement?", "למה אני לוקח כל תוסף?"), tr("What should I change first?", "מה לשנות קודם?"))
                .forEach { s -> FilterChip(selected = false, onClick = { q = s }, label = { Text(s, maxLines = 1) }) }
        }
        Button(onClick = { if (consented) onSend(q.trim()) else onPreview() }, enabled = q.isNotBlank() && !busy, modifier = Modifier.padding(16.dp)) {
            Text(tr("Send", "שליחה"))
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    }
}

@Composable
fun AdvisorPreviewScreen(context: String?, hebrew: Boolean, onConfirm: () -> Unit, onBack: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ScreenHeader(tr("What is sent", "מה נשלח"), onBack)
            Note(tr("This exact text goes to the AI you connected, together with the instructions. No name or identity numbers, no files. Your key and the reply stay on this phone.",
                "זה הטקסט המדויק שנשלח ל־AI שחיברת, יחד עם ההוראות. בלי שם, בלי מספרי זהות ובלי קבצים. המפתח והתשובה נשארים בטלפון."))
            Button(onClick = onConfirm, modifier = Modifier.padding(16.dp)) { Text(tr("OK, allow sending", "מאשר, אפשר לשלוח")) }
            Text(context ?: "…", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()))
            Gap(24)
        }
    }
}

@Composable
fun AdvisorSetupScreen(
    current: ProviderConfig?,
    profile: AdvisorProfile,
    hebrew: Boolean,
    onTest: (ProviderConfig, (List<String>?, String?) -> Unit) -> Unit,
    onSave: (ProviderConfig, AdvisorProfile) -> Unit,
    onBack: () -> Unit,
) {
    var provider by rememberSaveable { mutableStateOf(current?.name ?: "gemini") }
    var key by rememberSaveable { mutableStateOf(current?.apiKey ?: "") }
    var base by rememberSaveable { mutableStateOf(current?.baseUrl ?: "") }
    var model by rememberSaveable { mutableStateOf(current?.model ?: "") }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var birth by rememberSaveable { mutableStateOf(profile.birthYear?.toString() ?: "") }
    var sex by rememberSaveable { mutableStateOf(profile.sex ?: "") }
    var height by rememberSaveable { mutableStateOf(profile.heightCm?.toString() ?: "") }
    var weight by rememberSaveable { mutableStateOf(profile.weightKg?.toString() ?: "") }
    var training by rememberSaveable { mutableStateOf(profile.training ?: "") }
    var diet by rememberSaveable { mutableStateOf(profile.diet ?: "") }
    var goals by rememberSaveable { mutableStateOf(profile.goals ?: "") }
    var other by rememberSaveable { mutableStateOf(profile.other ?: "") }
    val f = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    fun cfg() = ProviderConfig(provider, base.trim(), model, key.trim(), enabled = true)

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ScreenHeader(tr("Advisor settings", "הגדרות יועץ"), onBack)
            Section(tr("AI provider", "ספק AI"))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                os.health.app.advisor.AiClient.PROVIDERS.forEach { p ->
                    FilterChip(selected = provider == p, onClick = { provider = p; models = emptyList(); model = ""; status = null }, label = { Text(providerLabel(p)) })
                }
            }
            Note(when (provider) {
                "gemini" -> tr("Free key: aistudio.google.com → Get API key → Create API key. Copy it here. On the free tier Google may use what is sent to improve its products.",
                    "מפתח חינמי: aistudio.google.com ← Get API key ← Create API key. מעתיקים לכאן. בשכבה החינמית Google רשאית להשתמש במה שנשלח לשיפור המוצרים שלה.")
                "anthropic" -> tr("Paid key from console.anthropic.com (pay per use).", "מפתח בתשלום לפי שימוש מ־console.anthropic.com.")
                else -> tr("Any OpenAI-compatible service. Change the address for others (e.g. OpenRouter).", "כל שירות תואם OpenAI. אפשר לשנות כתובת לשירות אחר (למשל OpenRouter).")
            })
            OutlinedTextField(key, { key = it }, label = { Text(tr("API key", "מפתח API")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = f)
            if (provider == "openai") OutlinedTextField(base, { base = it }, label = { Text(tr("Address (optional)", "כתובת (לא חובה)")) },
                placeholder = { Text("https://api.openai.com/v1") }, singleLine = true, modifier = f)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = {
                    status = if (hebrew) "בודק…" else "Checking…"
                    onTest(cfg()) { list, err ->
                        if (list != null) {
                            models = list
                            if (model.isBlank() || model !in list) model = os.health.core.advisor.ModelPicker.pick(provider, list) ?: list.firstOrNull().orEmpty()
                            status = if (hebrew) "מחובר. ${ltr(list.size.toString())} מודלים." else "Connected. ${list.size} models."
                        } else status = (if (hebrew) "נכשל: " else "Failed: ") + err
                    }
                }, enabled = key.isNotBlank()) { Text(tr("Check key", "בדיקת מפתח")) }
            }
            status?.let { Note(it, warn = it.startsWith("נכשל") || it.startsWith("Failed")) }
            if (model.isNotBlank()) KeyValue(tr("Model", "מודל"), ltr(model.removePrefix("models/")))
        }
        if (models.isNotEmpty()) items(os.health.core.advisor.ModelPicker.ranked(provider, models).take(30)) { m ->
            TextButton(onClick = { model = m }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text((if (m == model) "● " else "○ ") + m.removePrefix("models/"))
            }
        }
        item {
            Section(tr("About you (helps the advice fit)", "עליך (כדי שההמלצות יתאימו)"))
            OutlinedTextField(birth, { birth = it.filter(Char::isDigit).take(4) }, label = { Text(tr("Birth year", "שנת לידה")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = f)
            OutlinedTextField(sex, { sex = it.take(20) }, label = { Text(tr("Sex", "מין")) }, singleLine = true, modifier = f)
            OutlinedTextField(height, { height = it.filter(Char::isDigit).take(3) }, label = { Text(tr("Height (cm)", "גובה (ס\"מ)")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = f)
            OutlinedTextField(weight, { weight = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text(tr("Weight (kg)", "משקל (ק\"ג)")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = f)
            OutlinedTextField(training, { training = it.take(300) }, label = { Text(tr("Training", "אימונים")) }, modifier = f)
            OutlinedTextField(diet, { diet = it.take(300) }, label = { Text(tr("Diet", "תזונה")) }, modifier = f)
            OutlinedTextField(goals, { goals = it.take(300) }, label = { Text(tr("Goals", "מטרות")) }, modifier = f)
            OutlinedTextField(other, { other = it.take(400) }, label = { Text(tr("Anything else (sauna, cold, sleep habits…)", "עוד משהו (סאונה, קור, הרגלי שינה…)")) }, modifier = f)
            Button(onClick = {
                onSave(cfg(), AdvisorProfile(birth.toIntOrNull(), sex.ifBlank { null }, height.toIntOrNull(), weight.toDoubleOrNull(),
                    training.ifBlank { null }, diet.ifBlank { null }, goals.ifBlank { null }, other.ifBlank { null }))
            }, enabled = key.isNotBlank() && model.isNotBlank(), modifier = Modifier.padding(16.dp)) { Text(tr("Save", "שמירה")) }
            Gap(24)
        }
    }
}
