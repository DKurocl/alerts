package ua.olex.alerts

import android.content.Context
import androidx.core.content.edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import ua.olex.alerts.data.AlertsRepository
import ua.olex.family.FamilyGroup
import ua.olex.family.SwitchRow
import java.time.Duration
import java.time.Instant

private const val TEST_TOPIC = "civil-owner-diagnostics"
private fun Context.diagnostics() = getSharedPreferences("regional-diagnostics", Context.MODE_PRIVATE)

class RegionalMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        if (diagnostics().getBoolean("enabled", false)) FirebaseMessaging.getInstance().subscribeToTopic(TEST_TOPIC)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.from != "/topics/" + TEST_TOPIC || message.data["kind"] != "test") return
        val prefs = diagnostics()
        if (!prefs.getBoolean("enabled", false)) return
        val id = message.data["id"]?.takeIf { it.length in 1..64 } ?: return
        if (id == prefs.getString("id", null)) return
        val detected = runCatching { Instant.parse(message.data["detected"]) }.getOrNull() ?: return
        val received = Instant.now()
        if (Duration.between(detected, received) !in Duration.ofSeconds(-30)..Duration.ofMinutes(2)) return
        val settings = runBlocking { AlertsRepository.Provider.get(applicationContext).preferences.settings.first() }
        AlertNotifications(this).test(settings.alarmStream)
        prefs.edit { putString("id", id).putString("received", received.toString()) }
    }
}

@Composable
internal fun PushDiagnostics() {
    val context = LocalContext.current.applicationContext
    if (FirebaseApp.getApps(context).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) return
    val prefs = remember { context.diagnostics() }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    var received by remember { mutableStateOf(prefs.getString("received", null)) }
    var pending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            enabled = prefs.getBoolean("enabled", false)
            received = prefs.getString("received", null)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    FamilyGroup("Diagnostics", listOf { place ->
        val summary = when {
            pending -> "Updating subscription"
            failed -> "Subscription update failed. Try again."
            received != null -> "Last test received " + received
            else -> "Receive a test notification from your relay"
        }
        SwitchRow(place, "Server test notifications", summary, enabled, !pending) { requested ->
            pending = true
            failed = false
            val messaging = FirebaseMessaging.getInstance()
            val update = if (requested) messaging.subscribeToTopic(TEST_TOPIC) else messaging.unsubscribeFromTopic(TEST_TOPIC)
            update.addOnCompleteListener { task ->
                pending = false
                failed = !task.isSuccessful
                if (task.isSuccessful) prefs.edit { putBoolean("enabled", requested) }
            }
        }
    })
}
