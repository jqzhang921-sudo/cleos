package com.cleo.cleos.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// Rebuilding conversations can cascade-delete messages when foreign keys are enabled.
internal object ConversationImportMigration : Migration(71, 72) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE conversations ADD COLUMN importSource TEXT")
        db.execSQL("CREATE UNIQUE INDEX index_conversations_companionId_importSource ON conversations (companionId, importSource)")
    }
}
