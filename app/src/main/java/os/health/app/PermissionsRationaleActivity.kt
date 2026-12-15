package os.health.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Privacy explanation required by Health Connect. */
class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.systemBarsPadding().padding(24.dp)) {
                        Text("Health OS · פרטיות", style = MaterialTheme.typography.headlineSmall)
                        Text("\nHealth OS קוראת בלבד את סוגי הנתונים שאישרת (שינה, דופק במנוחה, HRV, צעדים, אימונים, רוויית חמצן, קצב נשימה). הנתונים נשמרים מוצפנים בטלפון שלך, לא נשלחים לשום שרת ולא משותפים. אפשר לבטל בכל רגע בהגדרות Health Connect.")
                        Text("\nHealth OS only reads the data types you allow (sleep, resting heart rate, HRV, steps, workouts, blood oxygen, breathing rate). The data is stored encrypted on your phone, never sent to any server and never shared. You can revoke access at any time in Health Connect settings.")
                    }
                }
            }
        }
    }
}
