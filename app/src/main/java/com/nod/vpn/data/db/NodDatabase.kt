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
import com.nod.vpn.data.model.OperatorPreferenceEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.SubscriptionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ServerConfigDao {
    @Query("SELECT * FROM server_configs ORDER BY CASE WHEN lastDelayMs IS NOT NULL AND lastDelayMs >= 0 THEN 0 ELSE 1 END, lastDelayMs ASC, createdAt DESC")
    fun observeAll(): Flow<List<ServerConfigEntity>>

    @Query("SELECT * FROM server_configs ORDER BY createdAt DESC")
    suspend fun getAll(): List<ServerConfigEntity>

    @Query("SELECT * FROM server_configs WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ServerConfigEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(configs: List<ServerConfigEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: ServerConfigEntity): Long

    @Query("UPDATE server_configs SET lastDelayMs = :delayMs, lastTestedAt = :testedAt WHERE id = :id")
    suspend fun updateDelay(id: Long, delayMs: Long, testedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM server_configs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM server_configs WHERE subscriptionId = :subscriptionId")
    suspend fun deleteBySubscriptionId(subscriptionId: Long)

    @Query("UPDATE server_configs SET subscriptionId = NULL WHERE subscriptionId = :subscriptionId")
    suspend fun detachFromSubscription(subscriptionId: Long)

    @Query("SELECT COUNT(*) FROM server_configs WHERE subscriptionId = :subscriptionId")
    suspend fun countBySubscriptionId(subscriptionId: Long): Int
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions ORDER BY createdAt DESC")
    suspend fun getAll(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(subscription: SubscriptionEntity): Long

    @Update
    suspend fun update(subscription: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun deleteById(id: Long)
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

@Database(
    entities = [
        ServerConfigEntity::class,
        SubscriptionEntity::class,
        OperatorPreferenceEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class NodDatabase : RoomDatabase() {
    abstract fun serverConfigDao(): ServerConfigDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun operatorPreferenceDao(): OperatorPreferenceDao

    companion object {
        @Volatile
        private var instance: NodDatabase? = null

        fun getInstance(context: Context): NodDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NodDatabase::class.java,
                    "nod_local.db"
                ).build().also { instance = it }
            }
    }
}
