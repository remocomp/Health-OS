package os.health.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import os.health.app.vault.ProviderConfig
import os.health.app.voice.SpeechModel
import os.health.app.voice.SpeechModels

data class SpeechInfo(val model: SpeechModel?, val latenciesMs: List<Long>)

data class Capability(val en: String, val he: String, val active: Boolean, val noteEn: String, val noteHe: String)

fun capabilities(speechAvailable: Boolean, whisper: Boolean = false) = listOf(
    Capability("Lab import (HealthOS_Import ZIP/JSON)", "ייבוא בדיקות (ZIP/JSON)", true, "Active", "פעיל"),
    Capability("Reading PDFs and scans directly", "קריאה ישירה של PDF וסריקות", false, "Not yet: use the JSON route", "עדיין לא: דרך קובץ JSON"),
    Capability("Voice log, English", "תיעוד קולי באנגלית", speechAvailable,
        if (speechAvailable) "Active: Android on-device recognizer" else "Unavailable on this phone: use Write",
        if (speechAvailable) "פעיל: זיהוי דיבור על המכשיר" else "לא זמין בטלפון הזה: אפשר לכתוב"),
    Capability("Voice log, Hebrew", "תיעוד קולי בעברית", false, "Not yet", "עדיין לא"),
    Capability("Whisper speech engine", "מנוע Whisper", whisper, if (whisper) "Active, on the phone" else "Download a model below", if (whisper) "פעיל, בטלפון" else "צריך להוריד מודל למטה"),
    Capability("Encrypted backup file", "קובץ גיבוי מוצפן", true, "Active: save it to Drive from the file picker", "פעיל: אפשר לשמור ל־Drive דרך בוחר הקבצים"),
    Capability("Automatic Google Drive backup", "גיבוי אוטומטי ל־Google Drive", false, "Not yet: needs a Google Cloud project", "עדיין לא: דורש פרויקט Google Cloud"),
    Capability("Fitbit via Health Connect", "פיטביט דרך Health Connect", true, "Read only, in Health → Sleep & fitness", "קריאה בלבד, בבריאות ← שינה וכושר"),
    Capability("Supplements and medications", "תוספים ותרופות", true, "By voice or by hand", "בקול או ידנית"),
    Capability("AI interpretation", "פרשנות בינה מלאכותית", false, "No provider connected", "לא מחובר ספק"),
    Capability("Due reminders", "תזכורות למועדים", true, "Active", "פעיל"),
)

@Composable
fun SettingsScreen(
    hebrew: Boolean, speechAvailable: Boolean, providers: List<ProviderConfig>,
    onLanguage: (Boolean) -> Unit, onBackup: () -> Unit,
    speech: SpeechInfo, modelProgress: Float?, onDownloadModel: (SpeechModel) -> Unit, onDeleteModel: () -> Unit,
    onCheckCode: (String) -> Boolean,
    onAddProvider: (ProviderConfig) -> Unit, onRemoveProvider: (String) -> Unit, onBack: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    var codeResult by remember { mutableStateOf<Boolean?>(null) }
    var pName by remember { mutableStateOf("") }; var pUrl by remember { mutableStateOf("") }
    var pModel by remember { mutableStateOf("") }; var pKey by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Settings", "הגדרות"), onBack) }
        item {
            Section(tr("Language", "שפה"))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hebrew) Button(onClick = {}) { Text("עברית") } else OutlinedButton(onClick = { onLanguage(true) }) { Text("עברית") }
                if (!hebrew) Button(onClick = {}) { Text("English") } else OutlinedButton(onClick = { onLanguage(false) }) { Text("English") }
            }
            Section(tr("Speech engine", "מנוע דיבור"))
            if (speech.model != null) {
                val med = speech.latenciesMs.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
                RowItem("Whisper · ${speech.model.id}", med?.let { tr("Median transcription time ${it} ms (last ${speech.latenciesMs.size})",
                    "זמן תמלול חציוני ${ltr("$it ms")} (${ltr(speech.latenciesMs.size.toString())} אחרונות)") } ?: tr("No recordings yet", "עדיין אין הקלטות"), tr("Active", "פעיל"))
                TextButton(onClick = onDeleteModel, modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("Remove model", "הסרת המודל")) }
            } else {
                Note(tr("Whisper runs fully on the phone. It needs a one time download from Hugging Face (a fixed, verified file). Nothing else uses the network.",
                    "Whisper רץ כולו בטלפון. צריך הורדה חד פעמית מ־Hugging Face (קובץ קבוע ומאומת). שום דבר אחר לא משתמש ברשת."))
                if (modelProgress != null) androidx.compose.material3.LinearProgressIndicator({ modelProgress }, Modifier.fillMaxWidth().padding(16.dp))
                else SpeechModels.catalog.forEach { mdl ->
                    OutlinedButton(onClick = { onDownloadModel(mdl) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                        Text(tr("Download: ", "הורדה: ") + if (hebrew) mdl.labelHe else mdl.label)
                    }
                }
            }
            Section(tr("Audio", "שמע"))
            Note(tr("Mode A: speech is recognized on the phone and no audio is stored by Health OS.",
                "מצב A: הדיבור מזוהה בטלפון, ו־Health OS לא שומרת שמע."))
            Section(tr("Backup", "גיבוי"))
            Note(tr("Creates one encrypted file. Choose Google Drive in the file picker to keep it off the phone. Restoring needs your recovery code.",
                "יוצר קובץ מוצפן אחד. כדאי לבחור ב־Google Drive בבוחר הקבצים כדי שיישמר מחוץ לטלפון. לשחזור צריך את קוד השחזור."))
            Button(onClick = onBackup, modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("Create encrypted backup", "יצירת גיבוי מוצפן")) }
            Section(tr("Recovery code check", "בדיקת קוד השחזור"))
            OutlinedTextField(code, { code = it; codeResult = null }, label = { Text(tr("Type your recovery code", "הקלדת קוד השחזור")) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { codeResult = onCheckCode(code) }) { Text(tr("Check", "בדיקה")) }
                codeResult?.let { Text(if (it) tr("Correct", "נכון") else tr("Does not match", "לא תואם")) }
            }
        }
        item { Section(tr("What works on this phone", "מה פעיל בטלפון הזה")) }
        items(capabilities(speechAvailable, speech.model != null)) { c ->
            RowItem(if (hebrew) c.he else c.en, if (hebrew) c.noteHe else c.noteEn, if (c.active) tr("Active", "פעיל") else tr("Off", "כבוי"), warn = !c.active)
        }
        item {
            Section(tr("AI providers", "ספקי בינה מלאכותית"))
            Note(tr("Off by default. A key you add is encrypted on this phone and never backed up. This version does not send anything to a provider yet; each data category will need your separate approval and a preview.",
                "כבוי כברירת מחדל. מפתח שמוסיפים מוצפן בטלפון ולא נכלל בגיבוי. הגרסה הזו עדיין לא שולחת דבר לספק; כל סוג מידע ידרוש אישור נפרד ותצוגה מקדימה."))
            providers.forEach { p -> RowItem(p.name, p.model, tr("Not active", "לא פעיל"), warn = true) { onRemoveProvider(p.name) } }
            Column(Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(pName, { pName = it }, label = { Text(tr("Name", "שם")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pUrl, { pUrl = it }, label = { Text(tr("API base URL", "כתובת API")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pModel, { pModel = it }, label = { Text(tr("Model", "מודל")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pKey, { pKey = it }, label = { Text(tr("API key", "מפתח API")) }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { onAddProvider(ProviderConfig(pName.trim(), pUrl.trim(), pModel.trim(), pKey.trim())); pName = ""; pUrl = ""; pModel = ""; pKey = "" },
                    enabled = pName.isNotBlank() && pUrl.startsWith("https://") && pKey.isNotBlank(), modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(tr("Save provider (stays off)", "שמירת ספק (נשאר כבוי)"))
                }
            }
            Gap(32)
        }
    }
}

@Composable
fun WelcomeScreen(onCreate: (String) -> Unit, onRestore: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Gap(40)
        Text("Health OS", style = MaterialTheme.typography.headlineSmall)
        Text("רשומה רפואית אישית, מוצפנת, שנשארת בטלפון שלך.", style = MaterialTheme.typography.bodyLarge)
        Text("A private, encrypted health record that stays on your phone.",
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), modifier = Modifier.fillMaxWidth())
        Gap(8)
        Button(onClick = { onCreate("he") }, modifier = Modifier.fillMaxWidth()) { Text("התחלה בעברית") }
        OutlinedButton(onClick = { onCreate("en") }, modifier = Modifier.fillMaxWidth()) { Text("Start in English") }
        TextButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text("שחזור מגיבוי · Restore from backup") }
    }
}

@Composable
fun RecoveryCodeScreen(code: String, onVerify: (String) -> Boolean) {
    var step by remember { mutableStateOf(0) }
    var typed by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Gap(24)
        Text(tr("Your recovery code", "קוד השחזור שלך"), style = MaterialTheme.typography.headlineSmall)
        if (step == 0) {
            Text(tr("Write it down on paper and keep it somewhere safe. It is the only way to restore your backup on a new phone. It is shown once and is never stored with the backup.",
                "כדאי לרשום אותו על נייר ולשמור במקום בטוח. רק איתו אפשר לשחזר את הגיבוי בטלפון חדש. הוא מוצג פעם אחת ולא נשמר עם הגיבוי."),
                style = MaterialTheme.typography.bodyLarge)
            Text(ltr(code.replace("-", " ")), fontFamily = FontFamily.Monospace, fontSize = 22.sp, lineHeight = 34.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            Note(tr("If you lose both this phone and this code, the backup cannot be opened by anyone, including you.",
                "אם יאבדו גם הטלפון וגם הקוד, אף אחד לא יוכל לפתוח את הגיבוי, כולל את/ה."), warn = true)
            Button(onClick = { step = 1 }, modifier = Modifier.fillMaxWidth()) { Text(tr("I wrote it down", "רשמתי אותו")) }
        } else {
            Text(tr("Type the code from your paper to confirm it is correct.", "הקלד/י את הקוד מהנייר כדי לוודא שהוא נכון."), style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(typed, { typed = it; wrong = false }, label = { Text(tr("Recovery code", "קוד שחזור")) }, isError = wrong, modifier = Modifier.fillMaxWidth())
            if (wrong) Text(tr("That does not match. Check the paper copy.", "זה לא תואם. כדאי לבדוק את העותק שעל הנייר."), color = MaterialTheme.colorScheme.error)
            Button(onClick = { wrong = !onVerify(typed) }, modifier = Modifier.fillMaxWidth()) { Text(tr("Confirm", "אישור")) }
            TextButton(onClick = { step = 0 }) { Text(tr("Show the code again", "הצגת הקוד שוב")) }
        }
    }
}

@Composable
fun RestoreScreen(onPick: (String) -> Unit, onBack: () -> Unit) {
    var code by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenHeader("שחזור · Restore", onBack)
        Text("הקלד/י את קוד השחזור ובחר/י את קובץ הגיבוי. הכול נבדק לפני שמשהו נכתב.", style = MaterialTheme.typography.bodyLarge)
        Text("Type your recovery code, then pick the backup file. Everything is verified before anything is written.",
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(code, { code = it }, label = { Text("Recovery code · קוד שחזור") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { onPick(code) }, enabled = os.health.core.crypto.VaultCrypto.normalizeRecoveryCode(code) != null, modifier = Modifier.fillMaxWidth()) {
            Text("בחירת קובץ · Choose file")
        }
    }
}

@Composable
fun LockedScreen(onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Health OS", style = MaterialTheme.typography.headlineSmall)
        Gap(16)
        Button(onClick = onUnlock) { Text(tr("Unlock", "פתיחה")) }
    }
}
