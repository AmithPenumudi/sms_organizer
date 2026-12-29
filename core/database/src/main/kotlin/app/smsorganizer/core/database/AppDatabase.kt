package app.smsorganizer.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's own store (`04-data-storage.md` §3): derived data about messages,
 * never the messages. Open it through [buildAppDatabase] or
 * [openEncryptedDatabase], not `Room.databaseBuilder`, so that the migrations
 * are always registered.
 */
@Database(
    entities =
        [
            MessageLabelEntity::class,
            SenderProfileEntity::class,
            ScanStateEntity::class,
            ConversationMetaEntity::class,
            ScheduledMessageEntity::class,
        ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun messageLabels(): MessageLabelDao

    abstract fun senderProfiles(): SenderProfileDao

    abstract fun scanState(): ScanStateDao

    abstract fun senderMoves(): SenderMoveDao

    abstract fun labelMaintenance(): LabelMaintenanceDao

    abstract fun labelRebuild(): LabelRebuildDao

    abstract fun conversationMeta(): ConversationMetaDao

    abstract fun scheduledMessages(): ScheduledMessageDao

    companion object {
        /** The schema version; `schemas/` holds one JSON per version (docs/04 §5). */
        const val VERSION = 3
    }
}
