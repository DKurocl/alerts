package ua.olex.alerts.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(primaryKeys = ["date", "queue", "manual"])
internal data class ScheduleRow(
    val date: String,
    val queue: String,
    val manual: Boolean,
    val intervals: String,
    val fetchedAt: Long,
)

@Entity(primaryKeys = ["key"])
internal data class AirRow(
    val key: String,
    val payload: String,
    val fetchedAt: Long,
    val lastModified: String?,
)

@Dao
internal interface AlertsDao {
    @Query("SELECT * FROM ScheduleRow WHERE date BETWEEN :from AND :through")
    fun observeSchedule(from: String, through: String): Flow<List<ScheduleRow>>

    @Query("SELECT * FROM ScheduleRow WHERE date BETWEEN :from AND :through")
    suspend fun schedule(from: String, through: String): List<ScheduleRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSchedule(records: List<ScheduleRow>)

    // Reuse two slots per queue. A repeated download must preserve the last real edit.
    @androidx.room.Transaction
    suspend fun savePublication(today: String, tomorrow: String, records: List<ScheduleRow>) {
        val previous = schedule(today, tomorrow).filterNot { it.manual }.associateBy { it.date to it.queue }
        for (row in records) {
            if (row.date != today && row.date != tomorrow) continue
            revisionRow(previous[row.date to row.queue], row)?.let { saveAir(it) }
        }
        saveSchedule(records)
    }

    @Query("SELECT * FROM AirRow WHERE `key` LIKE 'note:revision:%'")
    fun observeRevisions(): Flow<List<AirRow>>

    @Query("DELETE FROM ScheduleRow WHERE date = :date AND queue = :queue AND manual = 1")
    suspend fun deleteManual(date: String, queue: String)

    /** A subqueue the operator's page listed but no one could read: its earlier hours for that day no longer hold. */
    @Query("DELETE FROM ScheduleRow WHERE date = :date AND queue = :queue AND manual = 0")
    suspend fun deletePublished(date: String, queue: String)

    @Query("DELETE FROM ScheduleRow WHERE date < :before")
    suspend fun trimSchedules(before: String)

    @Query("SELECT * FROM AirRow WHERE `key` = :key")
    fun observeAir(key: String): Flow<AirRow?>

    @Query("SELECT * FROM AirRow WHERE `key` = :key")
    suspend fun air(key: String): AirRow?

    @Query("SELECT * FROM AirRow WHERE `key` = :key OR `key` LIKE :key || ':%'")
    fun observeNotes(key: String): Flow<List<AirRow>>

    @Query("DELETE FROM AirRow WHERE (`key` = :key OR `key` LIKE :key || ':%') AND fetchedAt < :before")
    suspend fun dropNotes(key: String, before: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveAir(row: AirRow)

    // The notes (what this phone has observed) outlive a change of token; only the alert readings and history go.
    @Query("DELETE FROM AirRow WHERE `key` NOT LIKE 'note:%'")
    suspend fun clearAir()
}

@Database(entities = [ScheduleRow::class, AirRow::class], version = 1, exportSchema = false)
internal abstract class AlertsDatabase : RoomDatabase() {
    abstract fun alerts(): AlertsDao
}
