package ir.shopmanager.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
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

@Database(entities = [AuditEntry::class], version = 1, exportSchema = true)
abstract class ShopDatabase : RoomDatabase() {
    abstract fun auditDao(): AuditDao
}
