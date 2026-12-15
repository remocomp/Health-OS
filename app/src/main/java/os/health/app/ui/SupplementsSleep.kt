package os.health.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.dp
import os.health.app.data.EventEntity
import os.health.app.data.RegimenEntity
import os.health.app.data.Repo
import os.health.app.wearable.Coverage
import os.health.app.wearable.DayRow
import os.health.app.wearable.HealthConnectSync
import os.health.app.wearable.WearableSummary
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** "vitamin d" → "Vitamin D", "omega 3" → "Omega 3". */
fun displayName(n: String) = n.split(' ').joinToString(" ") { w -> if (w.length == 1) w.uppercase() else w.replaceFirstChar { it.uppercase() } }

fun doseText(r: RegimenEntity, he: Boolean): String {
    val dose = if (r.amount != null) ltr("${r.amount} ${r.unit ?: ""}".trim()) else if (he) "מינון לא נרשם" else "dose not recorded"
    return listOfNotNull(dose, r.schedule).joinToString(" · ")
}

@Composable
fun SupplementsScreen(
    active: List<RegimenEntity>, stopped: List<RegimenEntity>, pending: List<Pair<EventEntity, Map<String, String>>>, hebrew: Boolean,
    onEdit: (RegimenEntity?) -> Unit, onApply: (String) -> Unit, onDismiss: (String) -> Unit, onSpeak: () -> Unit, onBack: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Supplements & medications", "תוספים ותרופות"), onBack) }
        if (pending.isNotEmpty()) {
            item { Section(tr("Changes you mentioned", "שינויים שציינת")) }
            items(pending) { (e, p) ->
                Note(tr("Change: ${p["name"]} → ${p["amount"] ?: ""} ${p["unit"] ?: ""} ${p["schedule"] ?: ""}",
                    "שינוי: ${p["name"]} ← ${ltr("${p["amount"] ?: ""} ${p["unit"] ?: ""}")} ${p["schedule"] ?: ""}"), warn = true)
                Row(Modifier.padding(horizontal = 16.dp)) {
                    TextButton(onClick = { onApply(e.id) }) { Text(tr("Apply", "לעדכן")) }
                    TextButton(onClick = { onDismiss(e.id) }) { Text(tr("Ignore", "להתעלם")) }
                }
            }
        }
        item { Section(tr("Taking now", "לוקח עכשיו")) }
        if (active.isEmpty()) item {
            Note(tr("Nothing yet. Tap the microphone and say, for example: “I take magnesium glycinate 400 mg every night, vitamin D 2000 IU in the morning and omega 3 two capsules daily.”",
                "עדיין אין. לוחצים על המיקרופון ואומרים באנגלית, למשל: “I take magnesium glycinate 400 mg every night, vitamin D 2000 IU in the morning and omega 3 two capsules daily.”"))
        }
        items(active, key = { it.id }) { r ->
            val since = r.startDate?.let { tr("since ", "מאז ") + fmtDate(LocalDate.parse(it), hebrew) + if (r.startPrecision == "APPROXIMATE_DAY") tr(" (approx.)", " (משוער)") else "" }
                ?: tr("start not recorded", "תאריך התחלה לא נרשם")
            RowItem(displayName(r.name), doseText(r, hebrew) + "\n" + since,
                if (r.confirmation == "CONFIRMED") tr("Checked", "נבדק") else tr("As said", "כפי שנאמר"), warn = r.amount == null) { onEdit(r) }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onSpeak, modifier = Modifier.weight(1f)) { Text(tr("Say it", "לומר בקול")) }
                OutlinedButton(onClick = { onEdit(null) }, modifier = Modifier.weight(1f)) { Text(tr("Add by hand", "הוספה ידנית")) }
            }
            Text(tr("Say “I started…”, “I stopped… because…” or “I increased… to…” and the list updates. A change of dose waits for your OK.",
                "אפשר לומר ${ltr("“I started…”")}, ${ltr("“I stopped… because…”")} או ${ltr("“I increased… to…”")} והרשימה תתעדכן. שינוי מינון מחכה לאישור שלך."),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
        }
        if (stopped.isNotEmpty()) {
            item { Section(tr("Stopped", "הופסקו")) }
            items(stopped, key = { it.id }) { r ->
                RowItem(displayName(r.name), listOfNotNull(
                    r.stopDate?.let { tr("stopped ", "הופסק ") + fmtDate(LocalDate.parse(it), hebrew) }, r.stopReason).joinToString(" · ")) { onEdit(r) }
            }
        }
        item { Gap(32) }
    }
}

@Composable
fun RegimenEditor(existing: RegimenEntity?, hebrew: Boolean, onSave: (Repo.RegimenEdit) -> Unit, onStop: (String?) -> Unit, onDelete: () -> Unit, onBack: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var medication by remember { mutableStateOf(existing?.kind == "MEDICATION") }
    var amount by remember { mutableStateOf(existing?.amount ?: "") }
    var unit by remember { mutableStateOf(existing?.unit ?: "") }
    var schedule by remember { mutableStateOf(existing?.schedule ?: "") }
    var start by remember { mutableStateOf(existing?.startDate ?: "") }
    var purpose by remember { mutableStateOf(existing?.purpose ?: "") }
    var checked by remember { mutableStateOf(existing?.confirmation == "CONFIRMED") }
    var stopReason by remember { mutableStateOf("") }
    val startOk = start.isBlank() || try { LocalDate.parse(start); true } catch (e: DateTimeParseException) { false }
    val amountOk = amount.isBlank() || amount.replace(',', '.').toDoubleOrNull() != null
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(if (existing == null) tr("Add", "הוספה") else displayName(existing.name), onBack) }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name as on the label", "שם כפי שמופיע על התווית")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!medication, { medication = false }, { Text(tr("Supplement", "תוסף")) })
                    FilterChip(medication, { medication = true }, { Text(tr("Medicine", "תרופה")) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(amount, { amount = it }, label = { Text(tr("Amount", "כמות")) }, isError = !amountOk, modifier = Modifier.weight(1f))
                    OutlinedTextField(unit, { unit = it }, label = { Text(tr("Unit (mg, IU…)", "יחידה (mg, IU…)")) }, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(schedule, { schedule = it }, label = { Text(tr("When (e.g. every night)", "מתי (למשל every night)")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(start, { start = it }, label = { Text(tr("Started on (YYYY-MM-DD, optional)", "התחלה (YYYY-MM-DD, לא חובה)")) }, isError = !startOk, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(purpose, { purpose = it }, label = { Text(tr("Why you take it (optional)", "למה (לא חובה)")) }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, { checked = it })
                    Text(tr("I checked the amount and unit on the label", "בדקתי כמות ויחידה מול התווית"))
                }
                Note(tr("Elemental and compound amounts differ (e.g. magnesium glycinate 400 mg is not 400 mg of magnesium). Write what the label says.",
                    "כמות יסודית וכמות התרכובת שונות (למשל 400 mg מגנזיום גליצינט אינם 400 mg מגנזיום). כותבים מה שכתוב על התווית."))
                Button(onClick = { onSave(Repo.RegimenEdit(name.trim(), if (medication) "MEDICATION" else "SUPPLEMENT", amount.trim().replace(',', '.').ifBlank { null },
                    unit.trim().ifBlank { null }, schedule.trim().ifBlank { null }, start.trim().ifBlank { null }, purpose.trim().ifBlank { null }, checked)) },
                    enabled = name.isNotBlank() && startOk && amountOk, modifier = Modifier.fillMaxWidth()) { Text(tr("Save", "שמירה")) }
            }
        }
        if (existing != null && existing.status == "ACTIVE") item {
            Section(tr("Stopped taking it?", "הפסקת לקחת?"))
            OutlinedTextField(stopReason, { stopReason = it }, label = { Text(tr("Reason (optional)", "סיבה (לא חובה)")) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            OutlinedButton(onClick = { onStop(stopReason.trim().ifBlank { null }) }, modifier = Modifier.padding(16.dp)) { Text(tr("Stopped today", "הופסק היום")) }
        }
        if (existing != null) item {
            TextButton(onClick = onDelete, modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("Delete this entry (it was a mistake)", "מחיקת הרשומה (נרשמה בטעות)")) }
            Gap(32)
        }
    }
}

data class WearableData(
    val available: Int, val connected: Boolean, val grantedMetrics: Set<String>, val rows: List<DayRow>, val coverage: List<Coverage>,
    val origins: List<String>, val lastSync: Long?,
)

private fun hm(min: Int) = "%d:%02d".format(min / 60, min % 60)

@Composable
fun SleepFitnessScreen(d: WearableData, hebrew: Boolean, syncing: Boolean, onConnect: () -> Unit, onSync: () -> Unit, onBack: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Sleep & fitness", "שינה וכושר"), onBack) }
        if (d.available != androidx.health.connect.client.HealthConnectClient.SDK_AVAILABLE) item {
            Note(tr("Health Connect is not available or needs an update on this phone. Open the Play Store and update “Health Connect”.",
                "Health Connect לא זמין או דורש עדכון בטלפון. כדאי לעדכן את “Health Connect” בחנות Play."), warn = true)
        } else if (!d.connected) item {
            Note(tr("Reads sleep, resting heart rate, HRV, steps, workouts, blood oxygen and breathing rate that the Google Health / Fitbit app shares with Health Connect. Read only, stored encrypted on this phone, never sent anywhere. You choose each type on the next screen.",
                "קורא שינה, דופק במנוחה, HRV, צעדים, אימונים, רוויית חמצן וקצב נשימה שאפליקציית Google Health / Fitbit משתפת עם Health Connect. קריאה בלבד, נשמר מוצפן בטלפון, לא נשלח לשום מקום. במסך הבא בוחרים כל סוג בנפרד."))
            Button(onClick = onConnect, modifier = Modifier.padding(16.dp)) { Text(tr("Connect", "חיבור")) }
            Note(tr("Turn on “Access past data” too, if offered, so older history comes in.", "אם מופיע “גישה לנתוני עבר”, כדאי להפעיל גם אותו כדי שייכנס גם מידע ישן."))
        } else item {
            val last = d.lastSync?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()) }
            KeyValue(tr("Last sync", "סנכרון אחרון"), last?.let { fmtDateTime(it, hebrew, true) } ?: tr("never", "אף פעם"))
            if (d.origins.isNotEmpty()) KeyValue(tr("From", "מקור"), d.origins.joinToString { WearableSummary.originLabel(it) })
            Row(Modifier.padding(horizontal = 16.dp)) {
                OutlinedButton(onClick = onSync, enabled = !syncing) { Text(if (syncing) tr("Syncing…", "מסנכרן…") else tr("Sync now", "סנכרון עכשיו")) }
                TextButton(onClick = onConnect) { Text(tr("Permissions", "הרשאות")) }
            }
        }
        if (d.connected) {
            item { Section(tr("Last ${d.rows.size} days: days with data", "${d.rows.size} הימים האחרונים: ימים עם נתונים")) }
            items(d.coverage) { c ->
                val m = HealthConnectSync.Metric.entries.firstOrNull { it.name == c.metric }
                val granted = m != null && androidx.health.connect.client.permission.HealthPermission.getReadPermission(m.type) in d.grantedMetrics
                RowItem(if (hebrew) m?.he ?: c.metric else m?.en ?: c.metric,
                    if (!granted) tr("Not allowed", "לא אושר") else if (c.daysWithData == 0) tr("Nothing shared by your apps", "האפליקציות לא שיתפו נתונים") else null,
                    ltr("${c.daysWithData}/${c.days}"), warn = !granted || c.daysWithData == 0)
            }
            item { Section(tr("Day by day (— means no data, not zero)", "יום אחר יום (— פירושו אין נתונים, לא אפס)")) }
            items(d.rows.filter { it.sleepMin != null || it.steps != null || it.restingHr != null || it.hrvMs != null }) { r ->
                val parts = listOfNotNull(
                    tr("Sleep ", "שינה ") + (r.sleepMin?.let { ltr(hm(it)) } ?: "—") + (r.awakeMin?.takeIf { it > 0 }?.let { tr(" (awake ${it}m)", " (ער ${ltr("${it}m")})") } ?: ""),
                    tr("Rest HR ", "דופק מנוחה ") + (r.restingHr?.let { ltr("$it") } ?: "—"),
                    tr("HRV ", "HRV ") + (r.hrvMs?.let { ltr("$it ms") } ?: "—"),
                    tr("Steps ", "צעדים ") + (r.steps?.let { ltr("%,d".format(it)) } ?: "—"),
                    r.workoutsMin?.let { tr("Workouts ", "אימונים ") + ltr("${it}m") },
                    r.spo2?.let { "SpO2 " + ltr("%.0f%%".format(it)) },
                )
                RowItem(fmtDate(r.date, hebrew), parts.joinToString(" · "))
            }
            item { Gap(32) }
        }
    }
}
