package ua.olex.alerts

import android.app.Application
import androidx.work.Configuration

/** Keep the standard scheduler and worker factory. The first caller can be a push or a job. */
class AlertsApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
}
