package com.fast.vid.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ProjectEntity::class,
        ProjectSegmentEntity::class,
        TextOverlayEntity::class,
        CustomFontEntity::class,
        FavoriteFontEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class FastVidDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        private const val DB_NAME = "fastvid.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `text_overlays` (
                        `id` TEXT NOT NULL,
                        `projectId` INTEGER NOT NULL,
                        `kind` TEXT NOT NULL,
                        `text` TEXT NOT NULL,
                        `startMs` INTEGER NOT NULL,
                        `endMs` INTEGER NOT NULL,
                        `layerOrder` INTEGER NOT NULL,
                        `positionX` REAL NOT NULL,
                        `positionY` REAL NOT NULL,
                        `rotationDegrees` REAL NOT NULL,
                        `opacity` REAL NOT NULL,
                        `fontKey` TEXT NOT NULL,
                        `fontSizeSp` REAL NOT NULL,
                        `fontWeight` INTEGER NOT NULL,
                        `isBold` INTEGER NOT NULL,
                        `isItalic` INTEGER NOT NULL,
                        `isUnderline` INTEGER NOT NULL,
                        `alignment` TEXT NOT NULL,
                        `letterSpacing` REAL NOT NULL,
                        `lineSpacingMultiplier` REAL NOT NULL,
                        `textColorArgb` INTEGER NOT NULL,
                        `backgroundEnabled` INTEGER NOT NULL,
                        `backgroundColorArgb` INTEGER NOT NULL,
                        `backgroundOpacity` REAL NOT NULL,
                        `backgroundRounded` INTEGER NOT NULL,
                        `paddingDp` REAL NOT NULL,
                        `strokeEnabled` INTEGER NOT NULL,
                        `strokeColorArgb` INTEGER NOT NULL,
                        `strokeWidthDp` REAL NOT NULL,
                        `shadowEnabled` INTEGER NOT NULL,
                        `shadowColorArgb` INTEGER NOT NULL,
                        `shadowRadiusDp` REAL NOT NULL,
                        `glowEnabled` INTEGER NOT NULL,
                        `glowColorArgb` INTEGER NOT NULL,
                        `glowRadiusDp` REAL NOT NULL,
                        `animationType` TEXT NOT NULL,
                        `animationDurationMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_text_overlays_projectId` ON `text_overlays` (`projectId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_fonts` (
                        `fontKey` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `filePath` TEXT NOT NULL,
                        `importedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`fontKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `favorite_fonts` (
                        `fontKey` TEXT NOT NULL,
                        PRIMARY KEY(`fontKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Adds multi-clip per-segment metadata columns to project_segments and exportResolution
         * to projects, automatically backfilling existing single-video projects so nothing is lost.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `projects` ADD COLUMN `exportResolution` TEXT NOT NULL DEFAULT 'MATCH_FIRST'")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `sourceUri` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `sourceDurationMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `displayName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `thumbnailPath` TEXT")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `width` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `height` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `rotationDegrees` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `frameRate` REAL")
                db.execSQL("ALTER TABLE `project_segments` ADD COLUMN `mimeType` TEXT")

                // Backfill existing segment rows from parent project metadata.
                db.execSQL(
                    """
                    UPDATE `project_segments`
                    SET
                        `sourceUri` = COALESCE((SELECT p.`sourceUri` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`), ''),
                        `sourceDurationMs` = COALESCE((SELECT p.`originalDurationMs` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`), 0),
                        `displayName` = COALESCE((SELECT p.`title` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`), ''),
                        `thumbnailPath` = (SELECT p.`thumbnailPath` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`),
                        `width` = COALESCE((SELECT p.`width` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`), 0),
                        `height` = COALESCE((SELECT p.`height` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`), 0),
                        `rotationDegrees` = COALESCE((SELECT p.`rotationDegrees` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`), 0),
                        `frameRate` = (SELECT p.`frameRate` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`),
                        `mimeType` = (SELECT p.`mimeType` FROM `projects` p WHERE p.`id` = `project_segments`.`projectId`)
                    WHERE `sourceUri` = ''
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var instance: FastVidDatabase? = null

        fun getInstance(context: Context): FastVidDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FastVidDatabase::class.java,
                    DB_NAME,
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
