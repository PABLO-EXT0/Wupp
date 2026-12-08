package com.wa.beastclient.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class DatabaseSchemaMigrationTest {

    @Test
    fun migration9To10CreatesAllAliasAndSenderIndexes() {
        val executedSql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        WaUiDatabase.MIGRATION_9_10.migrate(db)

        assertEquals(9, WaUiDatabase.MIGRATION_9_10.startVersion)
        assertEquals(10, WaUiDatabase.MIGRATION_9_10.endVersion)
        assertEquals(
            listOf(
                "CREATE INDEX IF NOT EXISTS `index_messages_sender_jid` ON `messages` (`sender_jid`)",
                "CREATE INDEX IF NOT EXISTS `index_messages_quoted_sender` ON `messages` (`quoted_sender`)",
                "CREATE INDEX IF NOT EXISTS `index_message_reactions_actor` ON `message_reactions` (`actor`)",
                "CREATE INDEX IF NOT EXISTS `index_statuses_sender_jid` ON `statuses` (`sender_jid`)",
                "CREATE INDEX IF NOT EXISTS `index_group_receipts_participant_jid` ON `group_receipts` (`participant_jid`)"
            ),
            executedSql
        )
        assertTrue(executedSql.all { it.contains("IF NOT EXISTS") })
    }

    @Test
    fun migration10To11AddsLinkPreviewColumnsWithDefaults() {
        val executedSql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        WaUiDatabase.MIGRATION_10_11.migrate(db)

        assertEquals(10, WaUiDatabase.MIGRATION_10_11.startVersion)
        assertEquals(11, WaUiDatabase.MIGRATION_10_11.endVersion)
        assertEquals(
            listOf(
                "ALTER TABLE messages ADD COLUMN link_url TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE messages ADD COLUMN link_title TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE messages ADD COLUMN link_description TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE messages ADD COLUMN link_thumb_path TEXT NOT NULL DEFAULT ''"
            ),
            executedSql
        )
    }

    @Test
    fun migration11To12AddsMediaSizeAndHdCopyColumnsWithDefaults() {
        val executedSql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        WaUiDatabase.MIGRATION_11_12.migrate(db)

        assertEquals(11, WaUiDatabase.MIGRATION_11_12.startVersion)
        assertEquals(12, WaUiDatabase.MIGRATION_11_12.endVersion)
        assertEquals(
            listOf(
                "ALTER TABLE messages ADD COLUMN media_width INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE messages ADD COLUMN media_height INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE messages ADD COLUMN has_hd_copy INTEGER NOT NULL DEFAULT 0"
            ),
            executedSql
        )
    }

    @Test
    fun migration16To17AddsForwardedColumnsWithDefaults() {
        val executedSql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        WaUiDatabase.MIGRATION_16_17.migrate(db)

        assertEquals(16, WaUiDatabase.MIGRATION_16_17.startVersion)
        assertEquals(17, WaUiDatabase.MIGRATION_16_17.endVersion)
        assertEquals(
            listOf(
                "ALTER TABLE messages ADD COLUMN is_forwarded INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE messages ADD COLUMN forwarding_score INTEGER NOT NULL DEFAULT 0"
            ),
            executedSql
        )
    }

    @Test
    fun migration17To18AddsAlbumColumnWithDefault() {
        val executedSql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        WaUiDatabase.MIGRATION_17_18.migrate(db)

        assertEquals(17, WaUiDatabase.MIGRATION_17_18.startVersion)
        assertEquals(18, WaUiDatabase.MIGRATION_17_18.endVersion)
        assertEquals(
            listOf(
                "ALTER TABLE messages ADD COLUMN album_parent_id TEXT NOT NULL DEFAULT ''"
            ),
            executedSql
        )
    }

    @Test
    fun migration18To19AddsBroadcastColumnWithDefault() {
        val executedSql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        WaUiDatabase.MIGRATION_18_19.migrate(db)

        assertEquals(18, WaUiDatabase.MIGRATION_18_19.startVersion)
        assertEquals(19, WaUiDatabase.MIGRATION_18_19.endVersion)
        assertEquals(
            listOf("ALTER TABLE messages ADD COLUMN is_broadcast INTEGER NOT NULL DEFAULT 0"),
            executedSql
        )
    }
}
