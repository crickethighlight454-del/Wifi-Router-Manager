package com.example.data.local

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

@Entity(tableName = "device_aliases")
data class DeviceAliasEntity(
    @PrimaryKey val mac: String,
    val customName: String = "",
    val isTrusted: Boolean = false,
    val isSelfDevice: Boolean = false,
    val lastSeenIp: String = "",
    val lastSeenHost: String = "",
    val lastSeenAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "router_logs")
data class RouterLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    val action: String,
    val detail: String,
    val verified: Boolean = true
)

@Dao
interface DeviceAliasDao {
    @Query("SELECT * FROM device_aliases ORDER BY isSelfDevice DESC, isTrusted DESC, lastSeenAt DESC")
    fun observeAll(): Flow<List<DeviceAliasEntity>>

    @Query("SELECT * FROM device_aliases WHERE mac = :mac LIMIT 1")
    suspend fun getByMac(mac: String): DeviceAliasEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DeviceAliasEntity)

    @Query("UPDATE device_aliases SET isSelfDevice = 0 WHERE mac != :selfMac")
    suspend fun clearOtherSelfFlags(selfMac: String)

    @Query("DELETE FROM device_aliases WHERE mac = :mac")
    suspend fun deleteByMac(mac: String)
}

@Dao
interface RouterLogDao {
    @Query("SELECT * FROM router_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeRecent(): Flow<List<RouterLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: RouterLogEntity)

    @Query("DELETE FROM router_logs")
    suspend fun clearAll()
}

@Database(
    entities = [DeviceAliasEntity::class, RouterLogEntity::class],
    version = 1,
    exportSchema = false
)
abstract class RouterDatabase : RoomDatabase() {
    abstract fun deviceAliasDao(): DeviceAliasDao
    abstract fun routerLogDao(): RouterLogDao

    companion object {
        @Volatile
        private var INSTANCE: RouterDatabase? = null

        fun getInstance(context: Context): RouterDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RouterDatabase::class.java,
                    "gs3101_router_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

class RouterLocalRepository(private val db: RouterDatabase) {
    val allAliases: Flow<List<DeviceAliasEntity>> = db.deviceAliasDao().observeAll()
    val recentLogs: Flow<List<RouterLogEntity>> = db.routerLogDao().observeRecent()

    suspend fun getAlias(mac: String): DeviceAliasEntity? = db.deviceAliasDao().getByMac(mac.uppercase())

    suspend fun saveCustomName(mac: String, customName: String, ip: String = "", host: String = "") {
        val norm = mac.uppercase()
        val existing = db.deviceAliasDao().getByMac(norm)
        db.deviceAliasDao().upsert(
            (existing ?: DeviceAliasEntity(mac = norm)).copy(
                customName = customName.trim(),
                lastSeenIp = ip.ifBlank { existing?.lastSeenIp.orEmpty() },
                lastSeenHost = host.ifBlank { existing?.lastSeenHost.orEmpty() },
                lastSeenAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun setTrusted(mac: String, trusted: Boolean, nameHint: String = "", ip: String = "", host: String = "") {
        val norm = mac.uppercase()
        val existing = db.deviceAliasDao().getByMac(norm)
        db.deviceAliasDao().upsert(
            (existing ?: DeviceAliasEntity(mac = norm, customName = nameHint)).copy(
                isTrusted = trusted,
                customName = existing?.customName?.ifBlank { nameHint } ?: nameHint,
                lastSeenIp = ip.ifBlank { existing?.lastSeenIp.orEmpty() },
                lastSeenHost = host.ifBlank { existing?.lastSeenHost.orEmpty() },
                lastSeenAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun setSelfDevice(mac: String, ip: String = "", host: String = "") {
        val norm = mac.uppercase()
        db.deviceAliasDao().clearOtherSelfFlags(norm)
        val existing = db.deviceAliasDao().getByMac(norm)
        db.deviceAliasDao().upsert(
            (existing ?: DeviceAliasEntity(mac = norm)).copy(
                isSelfDevice = true,
                isTrusted = true,
                lastSeenIp = ip.ifBlank { existing?.lastSeenIp.orEmpty() },
                lastSeenHost = host.ifBlank { existing?.lastSeenHost.orEmpty() },
                lastSeenAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun recordSeen(mac: String, ip: String, host: String) {
        val norm = mac.uppercase()
        val existing = db.deviceAliasDao().getByMac(norm)
        db.deviceAliasDao().upsert(
            (existing ?: DeviceAliasEntity(mac = norm)).copy(
                lastSeenIp = ip,
                lastSeenHost = host.ifBlank { existing?.lastSeenHost.orEmpty() },
                lastSeenAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun logAction(action: String, detail: String, verified: Boolean = true) {
        db.routerLogDao().insert(
            RouterLogEntity(
                action = action,
                detail = detail,
                verified = verified
            )
        )
    }

    suspend fun clearLogs() {
        db.routerLogDao().clearAll()
    }
}
