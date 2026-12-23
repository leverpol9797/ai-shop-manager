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
import androidx.room.Transaction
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
    /** Serialized metadata of the message attachments; bytes never live in Room. */
    val attachmentsJson: String? = null,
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

/**
 * One saved model-service endpoint (base URL + model) the user can switch between.
 * The API key is deliberately absent: it lives in
 * [ir.shopmanager.data.secure.SecretStore] under `provider_key_<id>` and never touches Room.
 * [lastStatus] is the last test result ("ok"/"error") shown on the providers screen.
 */
@Entity(tableName = "provider_profile")
data class ProviderProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val baseUrl: String,
    val model: String,
    val isActive: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val lastStatus: String? = null,
)

@Dao
interface ProviderProfileDao {
    @Query("SELECT * FROM provider_profile ORDER BY createdAt ASC, id ASC")
    fun observeAll(): Flow<List<ProviderProfileEntity>>

    @Query("SELECT * FROM provider_profile WHERE isActive = 1 LIMIT 1")
    suspend fun active(): ProviderProfileEntity?

    @Insert
    suspend fun insert(profile: ProviderProfileEntity): Long

    @Update
    suspend fun update(profile: ProviderProfileEntity)

    @Query("UPDATE provider_profile SET lastStatus = :status, updatedAt = :now WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String?, now: Long)

    @Query("UPDATE provider_profile SET isActive = 0")
    suspend fun clearActive()

    @Query("UPDATE provider_profile SET isActive = 1, updatedAt = :now WHERE id = :id")
    suspend fun markActive(id: Long, now: Long)

    /** Switches the active profile in one transaction so two rows can never be active at once. */
    @Transaction
    suspend fun activate(id: Long, now: Long) {
        clearActive()
        markActive(id, now)
    }

    @Query("DELETE FROM provider_profile WHERE id = :id")
    suspend fun delete(id: Long)
}

/**
 * One stock-affecting operation, recorded after a successful WooCommerce write (or a sync/manual
 * import). WooCommerce stays the stock source of truth: this is a local history, never a stock
 * value the app decrements on its own.
 *
 * [idempotencyKey] is UNIQUE, so replaying the same operation (same product, before/after values
 * and actor) inserts nothing and the duplicate is detectable from the insert's `-1` result.
 * [stockBefore]/[stockAfter] are the values the store reported around the write when known.
 * [type] is one of [InventoryEntryType] and [source] one of [InventorySource] (plain strings so
 * the table needs no type converters).
 */
@Entity(
    tableName = "inventory_ledger",
    indices = [
        Index(value = ["idempotencyKey"], unique = true),
        Index("productId"),
        Index("sku"),
        Index("createdAt"),
    ],
)
data class InventoryLedgerEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long,
    val variationId: Long? = null,
    val sku: String,
    /** Signed change applied to stock; negative removes stock. */
    val delta: Int,
    val type: String,
    val source: String,
    val refOrderId: Long? = null,
    val actor: String,
    val reason: String? = null,
    val createdAt: Long,
    val idempotencyKey: String,
    val stockBefore: Int? = null,
    val stockAfter: Int? = null,
)

/** Ledger access. [insert] returns the new row id or -1 when the idempotency key already exists. */
@Dao
interface InventoryLedgerDao : InventoryLedgerStore {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    override suspend fun insert(entry: InventoryLedgerEntry): Long

    @Query("SELECT * FROM inventory_ledger ORDER BY createdAt DESC, id DESC LIMIT :limit")
    override fun recent(limit: Int): Flow<List<InventoryLedgerEntry>>

    @Query("SELECT * FROM inventory_ledger WHERE sku = :sku ORDER BY createdAt DESC, id DESC")
    override suspend fun bySku(sku: String): List<InventoryLedgerEntry>

    /** All rows of one product, oldest first, so reconciliation can replay the deltas. */
    @Query("SELECT * FROM inventory_ledger WHERE productId = :productId ORDER BY createdAt ASC, id ASC")
    override suspend fun byProduct(productId: Long): List<InventoryLedgerEntry>

    @Query("SELECT COALESCE(SUM(delta), 0) FROM inventory_ledger WHERE productId = :productId")
    override suspend fun sumDelta(productId: Long): Int
}

@Database(
    entities = [
        AuditEntry::class,
        AppLogEntry::class,
        AgentSessionEntity::class,
        AgentMessageEntity::class,
        McpServerEntity::class,
        ProviderProfileEntity::class,
        InventoryLedgerEntry::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class ShopDatabase : RoomDatabase() {
    abstract fun auditDao(): AuditDao
    abstract fun logDao(): AppLogDao
    abstract fun agentDao(): AgentDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun providerProfileDao(): ProviderProfileDao
    abstract fun inventoryLedgerDao(): InventoryLedgerDao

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

        /**
         * Adds the saved provider profiles (multiple endpoints/models with one active one).
         * API keys are not part of this table; they stay in the Keystore under `provider_key_<id>`.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `provider_profile` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, `model` TEXT NOT NULL, `isActive` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `lastStatus` TEXT)",
                )
            }
        }

        /**
         * Adds attachment metadata to chat messages. Only the serialized metadata is stored;
         * attachment bytes live in the private files directory (see AttachmentStore).
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_message ADD COLUMN attachmentsJson TEXT")
            }
        }

        /**
         * Adds the inventory ledger. The idempotency key is UNIQUE at the schema level, so a
         * replayed operation cannot create a second row even if two writers race.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `inventory_ledger` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`productId` INTEGER NOT NULL, " +
                        "`variationId` INTEGER, " +
                        "`sku` TEXT NOT NULL, " +
                        "`delta` INTEGER NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`source` TEXT NOT NULL, " +
                        "`refOrderId` INTEGER, " +
                        "`actor` TEXT NOT NULL, " +
                        "`reason` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`idempotencyKey` TEXT NOT NULL, " +
                        "`stockBefore` INTEGER, " +
                        "`stockAfter` INTEGER)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_ledger_idempotencyKey` ON `inventory_ledger` (`idempotencyKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_ledger_productId` ON `inventory_ledger` (`productId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_ledger_sku` ON `inventory_ledger` (`sku`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_inventory_ledger_createdAt` ON `inventory_ledger` (`createdAt`)")
            }
        }
    }
}
