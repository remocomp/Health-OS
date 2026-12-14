package os.health.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object Palette {
    val surface = Color(0xFFF6F1EA)
    val card = Color(0xFFFFFCF8)
    val ink = Color(0xFF1F1B16)
    val muted = Color(0xFF6B6259)
    val line = Color(0xFFE4DCD1)
    val teal = Color(0xFF1E6F6A)
    val tealSoft = Color(0xFFDCEDEA)
    val warn = Color(0xFF8A4B0F)
    val warnSoft = Color(0xFFF6E7D6)

    val dSurface = Color(0xFF1A1714)
    val dCard = Color(0xFF24201C)
    val dInk = Color(0xFFEDE6DD)
    val dMuted = Color(0xFFB0A69B)
    val dTeal = Color(0xFF6FC1B9)
}

private val light = lightColorScheme(
    primary = Palette.teal, onPrimary = Color.White, primaryContainer = Palette.tealSoft, onPrimaryContainer = Palette.ink,
    background = Palette.surface, onBackground = Palette.ink, surface = Palette.card, onSurface = Palette.ink,
    surfaceVariant = Palette.surface, onSurfaceVariant = Palette.muted, outline = Palette.line,
    errorContainer = Palette.warnSoft, onErrorContainer = Palette.warn, secondaryContainer = Palette.tealSoft,
)
private val dark = darkColorScheme(
    primary = Palette.dTeal, onPrimary = Palette.dSurface, primaryContainer = Color(0xFF1F3B38), onPrimaryContainer = Palette.dInk,
    background = Palette.dSurface, onBackground = Palette.dInk, surface = Palette.dCard, onSurface = Palette.dInk,
    surfaceVariant = Palette.dSurface, onSurfaceVariant = Palette.dMuted, outline = Color(0xFF3A342E),
    errorContainer = Color(0xFF3B2A1A), onErrorContainer = Color(0xFFF2C79B), secondaryContainer = Color(0xFF1F3B38),
)

private val type = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp),
    titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
)

val LocalHebrew = staticCompositionLocalOf { false }

/** Pick the string for the account language. Both languages live side by side in the code. */
@Composable
fun tr(en: String, he: String): String = if (LocalHebrew.current) he else en

/** Isolates numbers, units, codes and formulas from bidi reordering inside Hebrew text. */
fun ltr(s: String): String = "⁦$s⁩"

fun fmtDate(d: LocalDate, hebrew: Boolean): String =
    d.format(DateTimeFormatter.ofPattern("d MMM yyyy", if (hebrew) Locale.forLanguageTag("he") else Locale.ENGLISH))

fun fmtDateTime(z: ZonedDateTime, hebrew: Boolean, withTime: Boolean): String =
    if (!withTime) fmtDate(z.toLocalDate(), hebrew)
    else z.format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", if (hebrew) Locale.forLanguageTag("he") else Locale.ENGLISH))

@Composable
fun HealthTheme(hebrew: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalHebrew provides hebrew,
        LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) {
        MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, typography = type, content = content)
    }
}
