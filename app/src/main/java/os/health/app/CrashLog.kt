package os.health.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Keeps the technical reason for the last crash on this phone only, so it can be shown on the next
 * launch and copied by the user if they choose. It holds code locations, never health data.
 */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "last_crash.txt")

    fun install(ctx: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val trace = e.stackTraceToString().lines().filterNot { it.contains("Caused by: ") && it.length > 400 }.take(80).joinToString("\n")
                file(ctx).writeText("Health OS ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.SDK_INT} · ${Build.MODEL}\nthread ${t.name}\n$trace")
            } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
    }

    /** Last crash text, including native crashes reported by Android, or null. Clears it once read. */
    fun takeLast(ctx: Context): String? {
        val f = file(ctx)
        var text = if (f.exists()) f.readText() else null
        f.delete()
        if (text == null && Build.VERSION.SDK_INT >= 30) {
            try {
                val am = ctx.getSystemService(ActivityManager::class.java)
                val last = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 1).firstOrNull()
                val prefs = ctx.getSharedPreferences("crash_state", Context.MODE_PRIVATE)
                if (last != null && last.timestamp > prefs.getLong("seen", 0) &&
                    (last.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || last.reason == ApplicationExitInfo.REASON_CRASH || last.reason == ApplicationExitInfo.REASON_ANR)) {
                    prefs.edit().putLong("seen", last.timestamp).apply()
                    val kind = when (last.reason) { ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"; ApplicationExitInfo.REASON_ANR -> "not responding"; else -> "crash" }
                    val trace = try { last.traceInputStream?.bufferedReader()?.readText()?.lines()?.take(60)?.joinToString("\n") } catch (_: Throwable) { null }
                    text = "Health OS ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.SDK_INT} · ${Build.MODEL}\n$kind: ${last.description}\n${trace ?: ""}"
                }
            } catch (_: Throwable) {}
        }
        return text
    }
}
