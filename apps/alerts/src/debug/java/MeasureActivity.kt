package ua.olex.alerts

import android.app.Activity
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode

/** adb shell am start -n ua.olex.alerts/.MeasureActivity --es mode LIVE|SAVER|OFF --es token X: for the battery measurement only; not part of the release. */
class MeasureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = PollMode.valueOf(intent.getStringExtra("mode") ?: "OFF")
        val token = intent.getStringExtra("token")
        val repository = AlertsRepository.Provider.get(this)
        CoroutineScope(Dispatchers.Default).launch {
            if (token != null) repository.updateToken(token)
            repository.preferences.setMode(mode)
            AlertPolling.applyMode(applicationContext, mode)
            android.util.Log.i("AlertsMeasure", "Applied mode: $mode")
            runOnUiThread { finish() }
        }
    }
}
