package ua.olex.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf

/**
 * adb shell am broadcast -n ua.olex.alerts/.PushReceiver --es push test|follow|civil: what happens in the app once FCM has handed it such a
 * push. For scripts/push_speed_check.py only; not part of the release.
 */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val arrival = PushArrival()
        val kind = intent.getStringExtra("push")
        if (kind == "civil") {
            val work = OneTimeWorkRequestBuilder<CivilPushWorker>()
                .setInputData(workDataOf("detected" to arrival.wall, "received" to arrival.wall, *PushLog.input(arrival)))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueue(work)
        } else SpeedTest.enqueue(context, arrival, follow = kind == "follow")
        PushLog.arrived(context, arrival, listOf("kind" to if (kind == "civil") "civil" else "test", "sent" to arrival.wall))
    }
}
