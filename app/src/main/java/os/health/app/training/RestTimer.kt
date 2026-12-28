package os.health.app.training

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A fixed two-minute rest countdown that keeps running with the screen locked. A short foreground service shows a
 * plain notification while it runs (no health data in it) and vibrates and sounds once at the end.
 */
object RestTimer {
    const val SECONDS = 120
    private val _endsAt = MutableStateFlow<Long?>(null)   // elapsedRealtime millis
    val endsAt: StateFlow<Long?> = _endsAt

    fun start(context: Context) {
        _endsAt.value = SystemClock.elapsedRealtime() + SECONDS * 1000L
        val i = Intent(context, RestTimerService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        } catch (e: Exception) { /* the in-app countdown still runs */ }
    }

    fun cancel(context: Context) {
        _endsAt.value = null
        try { context.stopService(Intent(context, RestTimerService::class.java)) } catch (e: Exception) { }
    }

    internal fun clear() { _endsAt.value = null }
}

class RestTimerService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val channel = "rest_timer"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(channel) == null) {
            nm.createNotificationChannel(NotificationChannel(channel, "Rest timer", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
        }
        val n = notification()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) else startForeground(7, n)
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        handler.removeCallbacksAndMessages(null)
        tick()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val end = RestTimer.endsAt.value ?: SystemClock.elapsedRealtime()
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val he = java.util.Locale.getDefault().language in setOf("he", "iw")
        return NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (he) "מנוחה" else "Rest")
            .setUsesChronometer(true).setChronometerCountDown(true)
            .setWhen(System.currentTimeMillis() + (end - SystemClock.elapsedRealtime()))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentIntent(open)
            .build()
    }

    private fun tick() {
        val end = RestTimer.endsAt.value
        if (end == null) { stopSelf(); return }
        val left = end - SystemClock.elapsedRealtime()
        if (left <= 0) { finish(); return }
        handler.postDelayed({ tick() }, minOf(left, 1000L))
    }

    private fun finish() {
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 600), -1))
        } catch (e: Exception) { }
        try { RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play() } catch (e: Exception) { }
        RestTimer.clear()
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) { finish() }

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); super.onDestroy() }
}
