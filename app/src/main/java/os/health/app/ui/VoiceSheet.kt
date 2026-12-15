package os.health.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import os.health.core.voice.ConfirmReason
import os.health.core.voice.ParsedEvent

sealed interface VoiceUi {
    data class Listening(val partial: String) : VoiceUi
    data class Recording(val seconds: Int) : VoiceUi
    data object Processing : VoiceUi
    data class Failed(val message: String) : VoiceUi
    data class Typing(val initial: String) : VoiceUi
}

/** The capture panel. One tap started it, one tap on Stop ends it. Cancel discards everything. */
@Composable
fun VoicePanel(state: VoiceUi, onStop: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit, onType: (String) -> Unit, onSaveTyped: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (state) {
                is VoiceUi.Listening -> {
                    Text(tr("Listening… (English)", "מקשיב… (באנגלית)"), style = MaterialTheme.typography.titleMedium)
                    Text(state.partial.ifBlank { tr("Speak, then tap Stop.", "מדברים, ואז לוחצים על עצירה.") }, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.heightIn(min = 48.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onCancel) { Text(tr("Cancel", "ביטול")) }
                        val stop = tr("Stop and save", "עצירה ושמירה")
                        Surface(onClick = onStop, shape = CircleShape, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(72.dp).semantics { contentDescription = stop }) {
                            Icon(AppIcons.Stop, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(20.dp))
                        }
                        TextButton(onClick = { onType(state.partial) }) { Text(tr("Type instead", "להקליד")) }
                    }
                }
                is VoiceUi.Recording -> {
                    Text(tr("Recording… (English)", "מקליט… (באנגלית)"), style = MaterialTheme.typography.titleMedium)
                    Text(ltr("%d:%02d".format(state.seconds / 60, state.seconds % 60)) + tr("  · audio stays in memory only", "  · השמע נשאר בזיכרון בלבד"),
                        style = MaterialTheme.typography.bodyLarge)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onCancel) { Text(tr("Cancel", "ביטול")) }
                        val stop = tr("Stop and save", "עצירה ושמירה")
                        Surface(onClick = onStop, shape = CircleShape, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(72.dp).semantics { contentDescription = stop }) {
                            Icon(AppIcons.Stop, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(20.dp))
                        }
                        TextButton(onClick = { onType("") }) { Text(tr("Type instead", "להקליד")) }
                    }
                }
                VoiceUi.Processing -> {
                    Text(tr("Transcribing on the phone…", "מתמלל בטלפון…"), style = MaterialTheme.typography.titleMedium)
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is VoiceUi.Failed -> {
                    Text(state.message, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onRetry) { Text(tr("Retry", "ניסיון חוזר")) }
                        OutlinedButton(onClick = { onType("") }) { Text(tr("Type", "הקלדה")) }
                        TextButton(onClick = onCancel) { Text(tr("Close", "סגירה")) }
                    }
                }
                is VoiceUi.Typing -> {
                    var text by remember { mutableStateOf(state.initial) }
                    Text(tr("Write (English for now)", "כתיבה (באנגלית בינתיים)"), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                        placeholder = { Text("e.g. Yesterday at 2pm I had coffee and last night I woke up at 3") })
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { onSaveTyped(text) }, enabled = text.isNotBlank()) { Text(tr("Save", "שמירה")) }
                        TextButton(onClick = onCancel) { Text(tr("Cancel", "ביטול")) }
                    }
                }
            }
        }
    }
}

/** "Saved · caffeine, sleep   Undo" */
@Composable
fun SavedBar(labels: List<String>, hebrew: Boolean, onUndo: () -> Unit, onDismiss: () -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Saved · ", "נשמר · ") + labels.joinToString(", ") { kindLabel(it, hebrew) }, color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onUndo) { Text(tr("Undo", "ביטול"), color = MaterialTheme.colorScheme.primaryContainer) }
            TextButton(onClick = onDismiss) { Text("✕", color = MaterialTheme.colorScheme.surface) }
        }
    }
}

/** At most one short clarification; anything left goes to the review inbox. */
@Composable
fun Clarification(event: ParsedEvent, otherPerson: Boolean, onAnswer: (Map<String, String>, Long) -> Unit, onLater: () -> Unit) {
    var qty by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf(event.payload["unit"] ?: "") }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                otherPerson -> {
                    Text(tr("That sounded like someone else's health. Nothing about them was saved in your record.",
                        "נשמע שמדובר בבריאות של אדם אחר. שום דבר עליו לא נשמר ברשומה שלך."))
                    TextButton(onClick = onLater) { Text(tr("OK", "הבנתי")) }
                }
                event.confirm == ConfirmReason.DOSE_UNRESOLVED || event.confirm == ConfirmReason.UNIT_MISSING -> {
                    Text(tr("How much did you take?", "כמה לקחת?"), style = MaterialTheme.typography.titleMedium)
                    Text("“${event.text}”", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(qty, { qty = it }, label = { Text(tr("Amount", "כמות")) }, modifier = Modifier.weight(1f))
                        OutlinedTextField(unit, { unit = it }, label = { Text(tr("Unit", "יחידה")) }, modifier = Modifier.weight(1f))
                    }
                    Row {
                        Button(onClick = { onAnswer(mapOf("quantity" to qty.trim(), "unit" to unit.trim()), 0) },
                            enabled = os.health.core.labs.NumberReader.read(qty) is os.health.core.labs.ParsedNumber.Ok && unit.isNotBlank()) { Text(tr("Save", "שמירה")) }
                        TextButton(onClick = onLater) { Text(tr("Later", "אחר כך")) }
                    }
                }
                event.confirm == ConfirmReason.AMBIGUOUS_DATE -> {
                    Text(tr("Was that yesterday?", "זה היה אתמול?"), style = MaterialTheme.typography.titleMedium)
                    Text("“${event.text}”", style = MaterialTheme.typography.bodyMedium)
                    Row {
                        Button(onClick = { onAnswer(emptyMap(), -1) }) { Text(tr("Yes, yesterday", "כן, אתמול")) }
                        TextButton(onClick = onLater) { Text(tr("Later", "אחר כך")) }
                    }
                }
                else -> {
                    Text(tr("A medication change was noted and kept for your review. No dose was changed.",
                        "נרשם שינוי בתרופה ונשמר לבדיקה שלך. שום מינון לא שונה."))
                    TextButton(onClick = onLater) { Text(tr("OK", "הבנתי")) }
                }
            }
        }
    }
}
