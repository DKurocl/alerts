package ua.olex.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager

/**
 * adb shell am broadcast -n ua.olex.alerts/.MeasureReceiver --es run check|push: runs Push mode's 15-minute check, or the work a
 * civil push starts, as the job it is in the release. For scripts/background_cost.py only; not part of the release.
 */
class MeasureReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val push = intent.getStringExtra("run") == "push"
        val now = System.currentTimeMillis()
        val type: Class<out CoroutineWorker> = if (push) CivilPushWorker::class.java else SaverAlertWorker::class.java
        val work = OneTimeWorkRequest.Builder(type)
            .setInputData(Data.Builder().putLong("detected", now).putLong("received", now).build())
        if (push) work.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        WorkManager.getInstance(context).enqueue(work.build())
    }
}
