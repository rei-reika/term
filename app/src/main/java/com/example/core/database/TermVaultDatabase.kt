package com.example.core.database

import android.content.Context
import android.os.Build
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.example.core.crypto.VaultKeyManager
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        HostGroupEntity::class,
        HostEntity::class,
        SshKeyEntity::class,
        IdentityEntity::class,
        PortForwardRuleEntity::class,
        SnippetPackageEntity::class,
        SnippetEntity::class,
        KnownHostEntity::class,
        SessionLogEntity::class,
        CommandHistoryEntity::class,
        WorkspaceTemplateEntity::class,
        VaultMetaEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class TermVaultDatabase : RoomDatabase() {
    abstract fun hostGroupDao(): HostGroupDao
    abstract fun hostDao(): HostDao
    abstract fun sshKeyDao(): SshKeyDao
    abstract fun identityDao(): IdentityDao
    abstract fun portForwardRuleDao(): PortForwardRuleDao
    abstract fun snippetDao(): SnippetDao
    abstract fun knownHostDao(): KnownHostDao
    abstract fun sessionLogDao(): SessionLogDao
    abstract fun commandHistoryDao(): CommandHistoryDao
    abstract fun workspaceTemplateDao(): WorkspaceTemplateDao

    companion object {
        private const val DB_NAME = "termvault_encrypted.db"

        fun createEncrypted(context: Context, keyManager: VaultKeyManager): TermVaultDatabase {
            if ("robolectric".equals(Build.FINGERPRINT, ignoreCase = true)) {
                return Room.inMemoryDatabaseBuilder(
                    context.applicationContext,
                    TermVaultDatabase::class.java
                ).allowMainThreadQueries().build()
            }
            System.loadLibrary("sqlcipher")
            val passphrase = keyManager.getOrCreateDatabasePassphrase()
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(
                context.applicationContext,
                TermVaultDatabase::class.java,
                DB_NAME
            )
                .openHelperFactory(factory)
                .fallbackToDestructiveMigration(dropAllTables = false)
                .build()
        }
    }
}
