package ua.olex.alerts.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import ua.olex.alerts.model.QueueId
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class PollMode { LIVE, SAVER, OFF, PUSH }

const val DEFAULT_RAION = "Хмельницький район"

data class AlertSettings(
    val mode: PollMode,
    val queue: QueueId?,
    val hasToken: Boolean,
    val chargeThreshold: Int,
    val alarmStream: Boolean,
    val neighbours: Boolean = false,
    /** Swaps numerator and denominator weeks when the faculty announces it. */
    val weekShift: Boolean = false,
    /** Moves which weekday a Friday repeats, when the cycle is reset. */
    val fridayOffset: Int = 0,
    val classReminders: Boolean = true,
    /** The imported timetable as the app's JSON; null while the built-in one is used. */
    val timetableJson: String? = null,
    /** The raion of Khmelnytskyi oblast the owner is in; an alert in it is the full alert, one in another raion is a quiet notice. */
    val raion: String = DEFAULT_RAION,
    /** Live checks every 45 seconds while nothing is happening near, 30 otherwise; off means 30 seconds always. */
    val smartPolling: Boolean = true,
    /** An alert in any raion of the oblast sounds as the full alert, not as a quiet notice. */
    val nearbyFull: Boolean = false,
    /** A notice when a planned outage should end. */
    val powerBack: Boolean = true,
    val nanoEnabled: Boolean = false,
    val showBrief: Boolean = true,
)

private val Context.alertPreferences by preferencesDataStore("alerts_settings")

class AlertPreferences internal constructor(context: Context) {
    private val store = context.alertPreferences
    private val credentials = DeviceCipher("alerts_api_token")
    val settings: Flow<AlertSettings> = store.data.map(::read)

    suspend fun snapshot(): AlertSettings = settings.first()
    suspend fun setMode(mode: PollMode) { store.edit { it[MODE] = mode.name } }
    suspend fun setQueue(queue: QueueId) { store.edit { it[QUEUE] = queue.toString() } }
    suspend fun setChargeThreshold(percent: Int) {
        require(percent in 0..100)
        store.edit { it[CHARGE] = percent }
    }
    suspend fun setAlarmStream(enabled: Boolean) { store.edit { it[ALARM_STREAM] = enabled } }
    suspend fun setNeighbours(enabled: Boolean) { store.edit { it[NEIGHBOURS] = enabled } }
    suspend fun setWeekShift(shift: Boolean) { store.edit { it[WEEK_SHIFT] = shift } }
    suspend fun setFridayOffset(offset: Int) { store.edit { it[FRIDAY_OFFSET] = Math.floorMod(offset, 4) } }
    suspend fun setClassReminders(enabled: Boolean) { store.edit { it[CLASS_REMINDERS] = enabled } }
    suspend fun setNearbyFull(enabled: Boolean) { store.edit { it[NEARBY_FULL] = enabled } }
    suspend fun setPowerBack(enabled: Boolean) { store.edit { it[POWER_BACK] = enabled } }
    suspend fun setShowBrief(show: Boolean) { store.edit { it[SHOW_BRIEF] = show } }
    suspend fun setNanoEnabled(enabled: Boolean) { store.edit { it[NANO] = enabled } }
    suspend fun setSmartPolling(enabled: Boolean) { store.edit { it[SMART] = enabled } }
    suspend fun setRaion(name: String) { store.edit { it[RAION] = name } }
    suspend fun setTimetable(json: String?) { store.edit { if (json == null) it.remove(TIMETABLE) else it[TIMETABLE] = json } }

    internal suspend fun token(): String? = withContext(Dispatchers.IO) {
        store.data.first()[TOKEN]?.let(credentials::decrypt)
    }

    internal suspend fun setToken(token: String?) = withContext(Dispatchers.IO) {
        if (token == null) {
            store.edit { it.remove(TOKEN) }
        } else {
            require(token.length in 1..1024 && token.all { it in '!'..'~' }) { "Invalid API token." }
            val encrypted = credentials.encrypt(token)
            store.edit { it[TOKEN] = encrypted }
        }
        Unit
    }

    private fun read(values: Preferences): AlertSettings {
        val hasToken = values[TOKEN] != null
        val mode = PollMode.entries.firstOrNull { it.name == values[MODE] }
            ?: PollMode.LIVE
        return AlertSettings(
            mode, values[QUEUE]?.let(QueueId::parse), hasToken, values[CHARGE] ?: 50,
            values[ALARM_STREAM] ?: false, values[NEIGHBOURS] ?: false,
            values[WEEK_SHIFT] ?: false, values[FRIDAY_OFFSET] ?: 0, values[CLASS_REMINDERS] ?: true, values[TIMETABLE], values[RAION] ?: DEFAULT_RAION, values[SMART] ?: true, values[NEARBY_FULL] ?: false, values[POWER_BACK] ?: true, values[NANO] ?: false, values[SHOW_BRIEF] ?: true,
        )
    }

    private companion object {
        val MODE = stringPreferencesKey("mode")
        val QUEUE = stringPreferencesKey("queue")
        val TOKEN = stringPreferencesKey("alerts_in_ua_ciphertext")
        val CHARGE = intPreferencesKey("charge_threshold")
        val ALARM_STREAM = booleanPreferencesKey("alarm_stream")
        val NEIGHBOURS = booleanPreferencesKey("neighbours")
        val WEEK_SHIFT = booleanPreferencesKey("week_shift")
        val FRIDAY_OFFSET = intPreferencesKey("friday_offset")
        val CLASS_REMINDERS = booleanPreferencesKey("class_reminders")
        val TIMETABLE = stringPreferencesKey("timetable_json")
        val RAION = stringPreferencesKey("raion")
        val SMART = booleanPreferencesKey("smart_polling")
        val NEARBY_FULL = booleanPreferencesKey("nearby_full")
        val SHOW_BRIEF = booleanPreferencesKey("show_brief")
        val NANO = booleanPreferencesKey("brief_nano")
        val POWER_BACK = booleanPreferencesKey("power_back")
    }
}

class DeviceCipher(private val alias: String) {
    @Synchronized
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        check(create) { "The API token encryption key is unavailable." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        }.generateKey()
    }

    fun encrypt(token: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val encrypted = Base64.encodeToString(cipher.doFinal(token.encodeToByteArray()), Base64.NO_WRAP)
        return "$iv.$encrypted"
    }

    fun decrypt(stored: String): String {
        val (iv, payload) = stored.split('.', limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(payload, Base64.NO_WRAP)).decodeToString()
    }


}

/** The imported timetable, or the built-in one while none is imported or the stored one cannot be read. */
fun parseTimetable(json: String?): ua.olex.alerts.model.Timetable =
    json?.let { runCatching { ua.olex.alerts.model.Timetable(ua.olex.alerts.sources.TimetableImport.parse(it)) }.getOrNull() }
        ?: ua.olex.alerts.model.Timetable.builtIn

/** Why [text] is not a usable timetable, in words for the owner; null when it is one. */
fun timetableError(text: String): String? = try {
    ua.olex.alerts.sources.TimetableImport.parse(text); null
} catch (error: IllegalArgumentException) {
    error.message ?: "That timetable could not be read."
}

/** Parses [text] (the app's JSON or a timetable page) and stores it; returns a message for the owner when it cannot be used. */
suspend fun AlertPreferences.importTimetable(text: String): String? {
    val data = try {
        ua.olex.alerts.sources.TimetableImport.parse(text)
    } catch (error: IllegalArgumentException) {
        return error.message ?: "That timetable could not be read."
    }
    setTimetable(ua.olex.alerts.sources.TimetableImport.toJson(data))
    return null
}

/** The bundled alert outlook model (assets/predictor.json). */
fun parseOutlook(text: String): ua.olex.alerts.model.OutlookModel = ua.olex.alerts.sources.OutlookImport.parse(text)
