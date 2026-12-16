package os.health.app.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema changes only ever add. Existing rows are never rewritten by a migration.
 * v1 → v2: supplements and medications, wearable observations.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `regimen` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `name` TEXT NOT NULL, `nameKey` TEXT NOT NULL, `kind` TEXT NOT NULL, `amount` TEXT, `unit` TEXT, `schedule` TEXT, `startDate` TEXT, `startPrecision` TEXT, `stopDate` TEXT, `stopReason` TEXT, `purpose` TEXT, `status` TEXT NOT NULL, `confirmation` TEXT NOT NULL, `sourceId` TEXT, `revision` INTEGER NOT NULL, `supersedes` TEXT, `recordedAt` INTEGER NOT NULL, `zone` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_regimen_nameKey` ON `regimen` (`nameKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_regimen_sourceId` ON `regimen` (`sourceId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `observation` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `metric` TEXT NOT NULL, `value` REAL NOT NULL, `unit` TEXT NOT NULL, `startAt` INTEGER NOT NULL, `endAt` INTEGER NOT NULL, `zoneOffsetSeconds` INTEGER NOT NULL, `origin` TEXT NOT NULL, `sourceRecordId` TEXT, `lastModified` INTEGER NOT NULL, `payloadJson` TEXT NOT NULL, `recordedAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_observation_metric` ON `observation` (`metric`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_observation_startAt` ON `observation` (`startAt`)")
    }
}

/** v2 → v3: the user's notes on markers. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `marker_note` (`markerKey` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `text` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`markerKey`))")
    }
}

val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
