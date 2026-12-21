package ir.shopmanager.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * One row per operation the app or the Agent performed against the store, plus MCP/tool calls.
 * It is an audit trail, not an inventory ledger: WooCommerce stays the stock source of truth.
 * No secrets and no customer PII are stored here.
 */
@Entity(tableName = "audit_log")
data class AuditEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val actor: String,
    val action: String,
    val toolName: String?,
    val riskLevel: String,
    val approval: String,
    val argsSummary: String,
    val resultStatus: String,
)

@Dao
interface AuditDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: AuditEntry)

    @Query("SELECT * FROM audit_log ORDER BY timestamp DESC LIMIT :limit")
    fun recent(limit: Int = 100): Flow<List<AuditEntry>>

    @Query("DELETE FROM audit_log WHERE timestamp < :before")
    suspend fun prune(before: Long)
}

/** Technical application log for the in-app Log page. Always redacted before storage. */
@Entity(tableName = "app_log", indices = [Index("timestamp")])
data class AppLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val level: String, // D, I, W, E
    val tag: String,
    val message: String,
)

@Dao
interface AppLogDao {
    @Insert
    suspend fun insert(entry: AppLogEntry)

    @Query("SELECT * FROM app_log ORDER BY timestamp DESC LIMIT :limit")
    fun recent(limit: Int = 1000): Flow<List<AppLogEntry>>

    @Query("DELETE FROM app_log")
    suspend fun clear()

    @Query("DELETE FROM app_log WHERE timestamp < :before")
    suspend fun prune(before: Long)
}

@Entity(tableName = "agent_session")
data class AgentSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "agent_message", indices = [Index("sessionId")])
data class AgentMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val role: String, // user | assistant | tool | error
    val content: String,
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val createdAt: Long,
)

@Dao
interface AgentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: AgentSessionEntity)

    @Query("SELECT * FROM agent_session ORDER BY updatedAt DESC")
    fun sessions(): Flow<List<AgentSessionEntity>>

    @Query("DELETE FROM agent_session WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Query("DELETE FROM agent_message WHERE sessionId = :id")
    suspend fun deleteMessages(id: String)

    @Insert
    suspend fun insertMessage(message: AgentMessageEntity): Long

    @Query("SELECT * FROM agent_message WHERE sessionId = :sessionId ORDER BY id ASC")
    suspend fun messages(sessionId: String): List<AgentMessageEntity>
}

/**
 * One registered MCP server. The header secret is deliberately absent: it lives in
 * [ir.shopmanager.data.secure.SecretStore] under `mcp_header_<id>` and never touches Room.
 * [lastStatus] is the last connection state ("ok"/"error") and [lastToolCount] the last tool count.
 */
@Entity(tableName = "mcp_server")
data class McpServerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val headerName: String? = null,
    val enabled: Boolean = true,
    val createdAt: Long,
    val lastStatus: String? = null,
    val lastToolCount: Int? = null,
)

@Dao
interface McpServerDao {
    @Query("SELECT * FROM mcp_server ORDER BY createdAt ASC, id ASC")
    fun observeAll(): Flow<List<McpServerEntity>>

    @Insert
    suspend fun insert(server: McpServerEntity): Long

    @Update
    suspend fun update(server: McpServerEntity)

    @Query("UPDATE mcp_server SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE mcp_server SET lastStatus = :status, lastToolCount = :toolCount WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String?, toolCount: Int?)

    @Query("DELETE FROM mcp_server WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(
    entities = [
        AuditEntry::class,
        AppLogEntry::class,
        AgentSessionEntity::class,
        AgentMessageEntity::class,
        McpServerEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class ShopDatabase : RoomDatabase() {
    abstract fun auditDao(): AuditDao
    abstract fun logDao(): AppLogDao
    abstract fun agentDao(): AgentDao
    abstract fun mcpServerDao(): McpServerDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `level` TEXT NOT NULL, `tag` TEXT NOT NULL, `message` TEXT NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_app_log_timestamp` ON `app_log` (`timestamp`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_session` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `agent_message` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `toolCallsJson` TEXT, `toolCallId` TEXT, `createdAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_message_sessionId` ON `agent_message` (`sessionId`)")
            }
        }

        /** Adds the MCP server table (MCP management screen). Header secrets stay in the Keystore. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `mcp_server` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `headerName` TEXT, `enabled` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `lastStatus` TEXT, `lastToolCount` INTEGER)",
                )
            }
        }
    }
}
