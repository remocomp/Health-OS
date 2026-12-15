package os.health.app
import android.app.Application
class HealthApp : Application() {
    override fun onCreate() { super.onCreate(); CrashLog.install(this) }
}
