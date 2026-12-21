package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HostGroupDao {
    @Query("SELECT * FROM host_groups ORDER BY name ASC")
    fun observeAll(): Flow<List<HostGroupEntity>>

    @Query("SELECT * FROM host_groups ORDER BY name ASC")
    suspend fun getAll(): List<HostGroupEntity>

    @Query("SELECT * FROM host_groups WHERE id = :id")
    suspend fun getById(id: String): HostGroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(group: HostGroupEntity)

    @Query("DELETE FROM host_groups WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface HostDao {
    @Query("SELECT * FROM hosts ORDER BY lastConnectedAt DESC, label ASC")
    fun observeAll(): Flow<List<HostEntity>>

    @Query("SELECT * FROM hosts ORDER BY label ASC")
    suspend fun getAll(): List<HostEntity>

    @Query("SELECT * FROM hosts WHERE id = :id")
    suspend fun getById(id: String): HostEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(host: HostEntity)

    @Query("UPDATE hosts SET lastConnectedAt = :timestamp WHERE id = :id")
    suspend fun markConnected(id: String, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM hosts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SshKeyDao {
    @Query("SELECT * FROM ssh_keys ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SshKeyEntity>>

    @Query("SELECT * FROM ssh_keys ORDER BY createdAt DESC")
    suspend fun getAll(): List<SshKeyEntity>

    @Query("SELECT * FROM ssh_keys WHERE id = :id")
    suspend fun getById(id: String): SshKeyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(key: SshKeyEntity)

    @Query("DELETE FROM ssh_keys WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface IdentityDao {
    @Query("SELECT * FROM identities ORDER BY label ASC")
    fun observeAll(): Flow<List<IdentityEntity>>

    @Query("SELECT * FROM identities ORDER BY label ASC")
    suspend fun getAll(): List<IdentityEntity>

    @Query("SELECT * FROM identities WHERE id = :id")
    suspend fun getById(id: String): IdentityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(identity: IdentityEntity)

    @Query("DELETE FROM identities WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface PortForwardRuleDao {
    @Query("SELECT * FROM port_forwarding_rules ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PortForwardRuleEntity>>

    @Query("SELECT * FROM port_forwarding_rules ORDER BY createdAt DESC")
    suspend fun getAll(): List<PortForwardRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: PortForwardRuleEntity)

    @Query("DELETE FROM port_forwarding_rules WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SnippetDao {
    @Query("SELECT * FROM snippet_packages ORDER BY name ASC")
    fun observePackages(): Flow<List<SnippetPackageEntity>>

    @Query("SELECT * FROM snippet_packages ORDER BY name ASC")
    suspend fun getAllPackages(): List<SnippetPackageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPackage(pkg: SnippetPackageEntity)

    @Query("DELETE FROM snippet_packages WHERE id = :id")
    suspend fun deletePackageById(id: String)

    @Query("SELECT * FROM snippets ORDER BY updatedAt DESC")
    fun observeSnippets(): Flow<List<SnippetEntity>>

    @Query("SELECT * FROM snippets ORDER BY updatedAt DESC")
    suspend fun getAllSnippets(): List<SnippetEntity>

    @Query("SELECT * FROM snippets WHERE id = :id")
    suspend fun getSnippetById(id: String): SnippetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSnippet(snippet: SnippetEntity)

    @Query("DELETE FROM snippets WHERE id = :id")
    suspend fun deleteSnippetById(id: String)
}

@Dao
interface KnownHostDao {
    @Query("SELECT * FROM known_hosts ORDER BY lastVerifiedAt DESC")
    fun observeAll(): Flow<List<KnownHostEntity>>

    @Query("SELECT * FROM known_hosts ORDER BY lastVerifiedAt DESC")
    suspend fun getAll(): List<KnownHostEntity>

    @Query("SELECT * FROM known_hosts WHERE hostPattern = :host AND port = :port")
    suspend fun findByHostAndPort(host: String, port: Int): List<KnownHostEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: KnownHostEntity)

    @Query("DELETE FROM known_hosts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SessionLogDao {
    @Query("SELECT * FROM session_logs ORDER BY isBookmarked DESC, startedAt DESC")
    fun observeAll(): Flow<List<SessionLogEntity>>

    @Query("SELECT * FROM session_logs WHERE hostId = :hostId AND isBookmarked = 0 ORDER BY startedAt DESC")
    suspend fun findUnbookmarkedForHost(hostId: String): List<SessionLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(log: SessionLogEntity)

    @Query("UPDATE session_logs SET isBookmarked = :bookmarked, comment = :comment WHERE id = :id")
    suspend fun updateBookmark(id: String, bookmarked: Boolean, comment: String)

    @Query("DELETE FROM session_logs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface CommandHistoryDao {
    @Query("SELECT * FROM command_history ORDER BY executedAt DESC LIMIT 200")
    fun observeRecent(): Flow<List<CommandHistoryEntity>>

    @Query("SELECT * FROM command_history WHERE command = :command AND (:hostId IS NULL OR hostId = :hostId) LIMIT 1")
    suspend fun findExisting(command: String, hostId: String?): CommandHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: CommandHistoryEntity)

    @Query("DELETE FROM command_history")
    suspend fun clearAll()
}

@Dao
interface WorkspaceTemplateDao {
    @Query("SELECT * FROM workspace_templates ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<WorkspaceTemplateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(template: WorkspaceTemplateEntity)

    @Query("DELETE FROM workspace_templates WHERE id = :id")
    suspend fun deleteById(id: String)
}
