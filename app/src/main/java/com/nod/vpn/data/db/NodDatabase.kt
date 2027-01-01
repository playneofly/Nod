package com.nod.vpn.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nod.vpn.data.model.ConnectionHistoryEntity
import com.nod.vpn.data.model.EdgeScanResultEntity
import com.nod.vpn.data.model.NetworkPathMemoryEntity
import com.nod.vpn.data.model.OperatorPreferenceEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.SubscriptionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ServerConfigDao {
    @Query(
        "SELECT * FROM server_configs " +
            "ORDER BY isPinned DESC, " +
            "CASE WHEN unsupportedReason IS NULL OR unsupportedReason = '' THEN 0 ELSE 1 END, " +
            "CASE WHEN lastDelayMs IS NOT NULL AND lastDelayMs > 0 THEN 0 ELSE 1 END, " +
            "lastDelayMs ASC, successCount DESC, createdAt DESC"
    )
    fun observeAll(): Flow<List<ServerConfigEntity>>

    @Query("SELECT * FROM server_configs ORDER BY isPinned DESC, successCount DESC, createdAt DESC")
    suspend fun getAll(): List<ServerConfigEntity>

    @Query("SELECT * FROM server_configs WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ServerConfigEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(configs: List<ServerConfigEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: ServerConfigEntity): Long

    @Query("UPDATE server_configs SET lastDelayMs = :delayMs, lastTestedAt = :testedAt WHERE id = :id")
    suspend fun updateDelay(id: Long, delayMs: Long, testedAt: Long = System.currentTimeMillis())

    @Query("UPDATE server_configs SET successCount = successCount + 1, lastDelayMs = :delayMs, lastTestedAt = :testedAt, readinessState = 'READY', lastPreparedAt = :testedAt, lastFailureReason = NULL WHERE id = :id")
    suspend fun recordSuccess(id: Long, delayMs: Long, testedAt: Long = System.currentTimeMillis())

    @Query("UPDATE server_configs SET failCount = failCount + 1, lastDelayMs = -1, lastTestedAt = :testedAt, readinessState = 'FAILED' WHERE id = :id")
    suspend fun recordFailure(id: Long, testedAt: Long = System.currentTimeMillis())

    @Query("UPDATE server_configs SET readinessState = :state WHERE id = :id")
    suspend fun updateReadinessState(id: Long, state: String)

    @Query(
        "UPDATE server_configs SET " +
            "readinessState = :state, " +
            "lastPreparedAt = :preparedAt, " +
            "lastTestedAt = :preparedAt, " +
            "lastDelayMs = :delayMs, " +
            "dnsLatencyMs = :dnsLatencyMs, " +
            "tcpLatencyMs = :tcpLatencyMs, " +
            "tlsLatencyMs = :tlsLatencyMs, " +
            "ttfbMs = :ttfbMs, " +
            "downloadBps = :downloadBps, " +
            "uploadBps = :uploadBps, " +
            "packetLossPct = :packetLossPct, " +
            "lastFailureReason = :failureReason, " +
            "successCount = CASE WHEN :passed THEN successCount + 1 ELSE successCount END, " +
            "failCount = CASE WHEN :passed THEN failCount ELSE failCount + 1 END " +
            "WHERE id = :id"
    )
    suspend fun savePreparationResult(
        id: Long,
        state: String,
        preparedAt: Long,
        delayMs: Long,
        dnsLatencyMs: Long?,
        tcpLatencyMs: Long?,
        tlsLatencyMs: Long?,
        ttfbMs: Long?,
        downloadBps: Long,
        uploadBps: Long,
        packetLossPct: Float,
        failureReason: String?,
        passed: Boolean
    )

    @Query(
        "UPDATE server_configs SET readinessState = 'NEEDS_RECHECK' " +
            "WHERE readinessState = 'PREPARING' OR (readinessState = 'READY' AND (lastPreparedAt IS NULL OR lastPreparedAt < :staleBeforeMs))"
    )
    suspend fun expireStaleReadiness(staleBeforeMs: Long)

    @Query("UPDATE server_configs SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("UPDATE server_configs SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("DELETE FROM server_configs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM server_configs WHERE subscriptionId = :subscriptionId AND isPinned = 0")
    suspend fun deleteBySubscriptionId(subscriptionId: Long)

    @Query("UPDATE server_configs SET subscriptionId = NULL WHERE subscriptionId = :subscriptionId")
    suspend fun detachFromSubscription(subscriptionId: Long)

    @Query("SELECT COUNT(*) FROM server_configs WHERE subscriptionId = :subscriptionId")
    suspend fun countBySubscriptionId(subscriptionId: Long): Int

    @Query("DELETE FROM server_configs")
    suspend fun clearAll()
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY enabled DESC, isUserAdded DESC, createdAt ASC")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions ORDER BY enabled DESC, createdAt ASC")
    suspend fun getAll(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE enabled = 1 ORDER BY createdAt ASC")
    suspend fun getEnabled(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SubscriptionEntity?

    @Query("SELECT * FROM subscriptions WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(subscription: SubscriptionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(subscriptions: List<SubscriptionEntity>): List<Long>

    @Update
    suspend fun update(subscription: SubscriptionEntity)

    @Query("UPDATE subscriptions SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM subscriptions")
    suspend fun clearAll()
}

@Dao
interface OperatorPreferenceDao {
    @Query("SELECT * FROM operator_preferences ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<OperatorPreferenceEntity>>

    @Query("SELECT * FROM operator_preferences WHERE operatorKey = :operatorKey LIMIT 1")
    suspend fun getByOperatorKey(operatorKey: String): OperatorPreferenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preference: OperatorPreferenceEntity)

    @Query("DELETE FROM operator_preferences WHERE operatorKey = :operatorKey")
    suspend fun deleteByOperatorKey(operatorKey: String)

    @Query("DELETE FROM operator_preferences WHERE serverId = :serverId")
    suspend fun deleteByServerId(serverId: Long)

    @Query("DELETE FROM operator_preferences")
    suspend fun clearAll()
}

@Dao
interface NetworkPathMemoryDao {
    @Query("SELECT * FROM network_path_memory WHERE operatorKey = :operatorKey ORDER BY lastSuccessAt DESC, successCount DESC, delayMs ASC LIMIT 20")
    suspend fun getTopForOperator(operatorKey: String): List<NetworkPathMemoryEntity>

    @Query("SELECT * FROM network_path_memory ORDER BY lastSuccessAt DESC LIMIT 50")
    fun observeAll(): Flow<List<NetworkPathMemoryEntity>>

    @Query("SELECT * FROM network_path_memory WHERE operatorKey = :operatorKey AND tupleKey = :tupleKey LIMIT 1")
    suspend fun getEntry(operatorKey: String, tupleKey: String): NetworkPathMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: NetworkPathMemoryEntity)

    @Query("DELETE FROM network_path_memory WHERE operatorKey = :operatorKey")
    suspend fun deleteForOperator(operatorKey: String)

    @Query("DELETE FROM network_path_memory")
    suspend fun clearAll()
}

@Dao
interface EdgeScanDao {
    @Query("SELECT * FROM edge_scan_results WHERE operatorKey = :operatorKey ORDER BY h2Reachable DESC, handshakeMs ASC LIMIT 40")
    suspend fun getBestForOperator(operatorKey: String): List<EdgeScanResultEntity>

    @Query("SELECT * FROM edge_scan_results ORDER BY h2Reachable DESC, handshakeMs ASC LIMIT 60")
    fun observeAll(): Flow<List<EdgeScanResultEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(results: List<EdgeScanResultEntity>)

    @Query("DELETE FROM edge_scan_results WHERE operatorKey = :operatorKey")
    suspend fun deleteForOperator(operatorKey: String)

    @Query("DELETE FROM edge_scan_results")
    suspend fun clearAll()
}

@Dao
interface ConnectionHistoryDao {
    @Query("SELECT * FROM connection_history ORDER BY connectedAt DESC LIMIT 100")
    fun observeRecent(): Flow<List<ConnectionHistoryEntity>>

    @Insert
    suspend fun insert(entry: ConnectionHistoryEntity): Long

    @Query("DELETE FROM connection_history")
    suspend fun clearAll()
}

@Database(
    entities = [
        ServerConfigEntity::class,
        SubscriptionEntity::class,
        OperatorPreferenceEntity::class,
        NetworkPathMemoryEntity::class,
        EdgeScanResultEntity::class,
        ConnectionHistoryEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class NodDatabase : RoomDatabase() {
    abstract fun serverConfigDao(): ServerConfigDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun operatorPreferenceDao(): OperatorPreferenceDao
    abstract fun networkPathMemoryDao(): NetworkPathMemoryDao
    abstract fun edgeScanDao(): EdgeScanDao
    abstract fun connectionHistoryDao(): ConnectionHistoryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE server_configs ADD COLUMN successCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN failCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN unsupportedReason TEXT")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN sourceId TEXT")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN transport TEXT NOT NULL DEFAULT 'tcp'")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN security TEXT NOT NULL DEFAULT 'none'")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN sni TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN path TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN chainTag TEXT")

                db.execSQL("ALTER TABLE subscriptions ADD COLUMN mirrorGroup TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN isUserAdded INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN etag TEXT")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN lastModified TEXT")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN cacheKey TEXT")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN lastSuccessAt INTEGER")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN failureCount INTEGER NOT NULL DEFAULT 0")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS network_path_memory (
                        operatorKey TEXT NOT NULL,
                        tupleKey TEXT NOT NULL,
                        engineId TEXT NOT NULL,
                        serverId INTEGER,
                        displayName TEXT NOT NULL,
                        delayMs INTEGER,
                        successCount INTEGER NOT NULL DEFAULT 0,
                        failCount INTEGER NOT NULL DEFAULT 0,
                        lastSuccessAt INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(operatorKey, tupleKey)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS edge_scan_results (
                        ip TEXT NOT NULL,
                        port INTEGER NOT NULL,
                        operatorKey TEXT NOT NULL,
                        handshakeMs INTEGER NOT NULL,
                        h2Reachable INTEGER NOT NULL,
                        sni TEXT NOT NULL,
                        scannedAt INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(ip, port, operatorKey)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE server_configs ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE subscriptions ADD COLUMN successFetchCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS connection_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        engineId TEXT NOT NULL,
                        serverName TEXT NOT NULL,
                        pathTag TEXT NOT NULL DEFAULT '',
                        operatorDisplayName TEXT NOT NULL,
                        delayMs INTEGER,
                        success INTEGER NOT NULL,
                        failureReason TEXT,
                        durationSec INTEGER NOT NULL DEFAULT 0,
                        connectedAt INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE server_configs ADD COLUMN readinessState TEXT NOT NULL DEFAULT 'NEEDS_RECHECK'")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN lastPreparedAt INTEGER")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN dnsLatencyMs INTEGER")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN tcpLatencyMs INTEGER")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN tlsLatencyMs INTEGER")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN ttfbMs INTEGER")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN downloadBps INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN uploadBps INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN packetLossPct REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_configs ADD COLUMN lastFailureReason TEXT")
            }
        }

        @Volatile
        private var instance: NodDatabase? = null

        fun getInstance(context: Context): NodDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NodDatabase::class.java,
                    "nod_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
    }
}
