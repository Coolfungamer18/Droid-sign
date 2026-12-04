package com.droidsign.app.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.TimeUnit

@Entity(tableName = "ipa_items")
data class IpaRecord(
    @PrimaryKey val id: String,
    val appName: String,
    val bundleId: String,
    val version: String,
    val minIosVersion: String,
    val architectures: String,
    val frameworksSummary: String,
    val fileSizeBytes: Long,
    val localPath: String,
    val compatibilityStatus: String,
    val importedAtMs: Long
)

@Entity(tableName = "installed_apps")
data class InstalledAppRecord(
    @PrimaryKey val bundleId: String,
    val appName: String,
    val version: String,
    val deviceUdid: String,
    val transportUsed: String,
    val signedAtMs: Long,
    val expiresAtMs: Long
) {
    fun remainingDays(nowMs: Long = System.currentTimeMillis()): Long {
        val diff = expiresAtMs - nowMs
        return if (diff <= 0L) 0L else TimeUnit.MILLISECONDS.toDays(diff).coerceAtLeast(0L)
    }
}

@Entity(tableName = "paired_devices")
data class PairedDeviceRecord(
    @PrimaryKey val udid: String,
    val name: String,
    val iosVersion: String,
    val transportType: String,
    val lastKnownIp: String?,
    val isPaired: Boolean,
    val lastSeenMs: Long
)

@Dao
interface DroidSignDao {
    @Query("SELECT * FROM ipa_items ORDER BY importedAtMs DESC")
    fun observeIpas(): Flow<List<IpaRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIpa(item: IpaRecord)

    @Query("DELETE FROM ipa_items WHERE id = :id")
    suspend fun deleteIpa(id: String)

    @Query("SELECT * FROM installed_apps ORDER BY expiresAtMs ASC")
    fun observeInstalledApps(): Flow<List<InstalledAppRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInstalledApp(app: InstalledAppRecord)

    @Query("SELECT * FROM paired_devices ORDER BY lastSeenMs DESC")
    fun observePairedDevices(): Flow<List<PairedDeviceRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDevice(device: PairedDeviceRecord)
}

@Database(
    entities = [IpaRecord::class, InstalledAppRecord::class, PairedDeviceRecord::class],
    version = 1,
    exportSchema = false
)
abstract class DroidSignDatabase : RoomDatabase() {
    abstract fun dao(): DroidSignDao

    companion object {
        @Volatile
        private var INSTANCE: DroidSignDatabase? = null

        fun getInstance(context: Context): DroidSignDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DroidSignDatabase::class.java,
                    "droidsign.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
