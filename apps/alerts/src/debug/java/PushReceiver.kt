package ua.olex.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * adb shell am broadcast -n ua.olex.alerts/.PushReceiver --es push test|follow|civil: what happens in the app once FCM has handed it such a
 * push. For scripts/push_speed_check.py only; not part of the release.
 */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val arrival = PushArrival()
        val kind = intent.getStringExtra("push")
        if (kind == "civil") refreshCivil(context, arrival.wall, arrival) else SpeedTest.enqueue(context, arrival, follow = kind == "follow")
        PushLog.arrived(context, arrival, listOf("kind" to if (kind == "civil") "civil" else "test", "sent" to arrival.wall))
    }
}
