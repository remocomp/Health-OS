package os.health.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

enum class CardKind { SOURCE_WARNING, DUE, IMPORT, INSIGHT }

/** Dedup key is entity id plus revision, so a corrected item is a new card and an old one never repeats. */
data class HomeCard(val key: String, val kind: CardKind, val title: String, val action: String, val snoozable: Boolean, val target: Any?)

object HomeRules {
    const val MAX_CARDS = 3
    fun order(cards: List<HomeCard>): List<HomeCard> =
        cards.distinctBy { it.key }.sortedBy { it.kind.ordinal }.take(MAX_CARDS)
}

@Composable
fun HomeScreen(
    account: String,
    cards: List<HomeCard>,
    totalPending: Int,
    onMic: () -> Unit,
    onUpload: () -> Unit,
    onWrite: () -> Unit,
    onShortcut: (Route) -> Unit,
    onCard: (HomeCard) -> Unit,
    onSnooze: (HomeCard) -> Unit,
    onSeeAll: () -> Unit,
    onLock: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(account, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp).weight(1f))
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, tr("Settings", "הגדרות")) }
            IconButton(onClick = onLock) { Icon(Icons.Filled.Lock, tr("Lock", "נעילה")) }
        }
        Gap(if (cards.isEmpty()) 56 else 16)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val label = tr("Voice log", "תיעוד קולי")
            Surface(onClick = onMic, shape = CircleShape, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(148.dp).semantics { contentDescription = label }) {
                Box(contentAlignment = Alignment.Center) { Icon(AppIcons.Mic, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onPrimary) }
            }
        }
        Gap(10)
        Text(tr("Voice log", "תיעוד קולי"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text(tr("English for now", "באנגלית בינתיים"), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Gap(18)
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onUpload, modifier = Modifier.weight(1f).padding(vertical = 2.dp)) {
                Icon(AppIcons.Upload, null); Text("  " + tr("Upload tests", "העלאת בדיקות"))
            }
            OutlinedButton(onClick = onWrite, modifier = Modifier.weight(1f).padding(vertical = 2.dp)) {
                Icon(Icons.Filled.Edit, null); Text("  " + tr("Write", "כתיבה"))
            }
        }
        Gap(14)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(tr("Blood tests", "בדיקות דם") to Route.Labs, tr("Supplements", "תוספים") to Route.Supplements,
                tr("Prevention", "מעקב מונע") to Route.Prevention).forEach { (t, r) ->
                TextButton(onClick = { onShortcut(r) }, modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 8.dp)) {
                    Text(t, textAlign = TextAlign.Center, maxLines = 1, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 2.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
            androidx.compose.material3.FilledTonalButton(onClick = { onShortcut(Route.Advisor) }, modifier = Modifier.weight(1f)) { Text(tr("Advisor", "יועץ")) }
            androidx.compose.material3.FilledTonalButton(onClick = { onShortcut(Route.Training) }, modifier = Modifier.weight(1f)) { Text(tr("Training", "אימונים")) }
        }
        if (cards.isNotEmpty()) {
            Gap(8)
            cards.forEach { c -> HomeCardView(c, onCard, onSnooze) }
            if (totalPending > cards.size) TextButton(onClick = onSeeAll, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(tr("See all ($totalPending)", "הכול (${ltr(totalPending.toString())})"))
            }
        }
        Gap(24)
    }
}

@Composable
private fun HomeCardView(c: HomeCard, onCard: (HomeCard) -> Unit, onSnooze: (HomeCard) -> Unit) {
    val warn = c.kind == CardKind.SOURCE_WARNING
    Surface(shape = RoundedCornerShape(16.dp), color = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(when (c.kind) {
                CardKind.SOURCE_WARNING -> tr("Needs checking", "דורש אימות")
                CardKind.DUE -> tr("Due", "הגיע המועד")
                CardKind.IMPORT -> tr("Import waiting", "ייבוא ממתין")
                CardKind.INSIGHT -> tr("New", "חדש")
            }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(c.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 2.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (c.snoozable) TextButton(onClick = { onSnooze(c) }) { Text(tr("Later", "אחר כך")) }
                TextButton(onClick = { onCard(c) }) { Text(c.action) }
            }
        }
    }
}
