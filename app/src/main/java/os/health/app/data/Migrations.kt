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

/** v3 → v4: advisor replies, experiments and small settings. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `advisor_report` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `kind` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `provider` TEXT NOT NULL, `model` TEXT NOT NULL, `question` TEXT, `body` TEXT NOT NULL, `contextChars` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `experiment` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `title` TEXT NOT NULL, `change` TEXT NOT NULL, `markerKey` TEXT, `startDate` TEXT NOT NULL, `retestDate` TEXT, `baseline` TEXT, `status` TEXT NOT NULL, `resultNote` TEXT, `createdAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `setting` (`key` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `value` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`key`))")
    }
}

/** v4 → v5: the training tab. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `training_program` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `startDate` TEXT NOT NULL, `endDate` TEXT NOT NULL, `status` TEXT NOT NULL, `sourceText` TEXT, `analysisJson` TEXT, `analysisModel` TEXT, `reviewJson` TEXT, `createdAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `training_exercise` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `programId` TEXT NOT NULL, `day` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, `sets` TEXT, `reps` TEXT, `weightKg` TEXT, `notes` TEXT, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_exercise_programId` ON `training_exercise` (`programId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `training_weight` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `exerciseId` TEXT NOT NULL, `date` TEXT NOT NULL, `weightKg` TEXT NOT NULL, `recordedAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_weight_exerciseId` ON `training_weight` (`exerciseId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `training_checkpoint` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `programId` TEXT NOT NULL, `kind` TEXT NOT NULL, `date` TEXT NOT NULL, `bodyWeights` TEXT, `bodyFatPct` TEXT, `muscle` TEXT, `muscleUnit` TEXT, `waistCm` TEXT, `photoSourceId` TEXT, `updatedAt` INTEGER NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_checkpoint_programId` ON `training_checkpoint` (`programId`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `training_measure` (`id` TEXT NOT NULL, `vaultId` TEXT NOT NULL, `checkpointId` TEXT NOT NULL, `exerciseId` TEXT NOT NULL, `weightKg` TEXT, `reps` INTEGER, `rir` INTEGER, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_measure_checkpointId` ON `training_measure` (`checkpointId`)")
    }
}

val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
