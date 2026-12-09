package app.shixu.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    private val migration1To2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE cached_schedule_items ADD COLUMN presentationJson TEXT")
        }
    }

    internal val migration2To3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE cached_schedule_items ADD COLUMN syncState TEXT NOT NULL DEFAULT 'SYNCED'",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pending_schedule_mutations` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`userId` TEXT NOT NULL, " +
                    "`localItemId` TEXT NOT NULL, " +
                    "`opType` TEXT NOT NULL, " +
                    "`idempotencyKey` TEXT, " +
                    "`expectedUpdatedAtIso` TEXT, " +
                    "`payloadJson` TEXT, " +
                    "`createdAtEpochMs` INTEGER NOT NULL, " +
                    "`retryCount` INTEGER NOT NULL, " +
                    "`status` TEXT NOT NULL, " +
                    "`lastError` TEXT)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_pending_schedule_mutations_userId` ON `pending_schedule_mutations` (`userId`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_pending_schedule_mutations_localItemId` ON `pending_schedule_mutations` (`localItemId`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_pending_schedule_mutations_status` ON `pending_schedule_mutations` (`status`)",
            )
        }
    }

    @Provides
    @Singleton
    fun provideShixuDatabase(
        @ApplicationContext context: Context,
    ): ShixuDatabase =
        Room.databaseBuilder(
            context,
            ShixuDatabase::class.java,
            "shixu_v2.db",
        ).addMigrations(migration1To2, migration2To3).build()

    @Provides
    fun providePendingBiometricDao(db: ShixuDatabase): PendingBiometricDao = db.pendingBiometricDao()

    @Provides
    fun provideCachedScheduleDao(db: ShixuDatabase): CachedScheduleDao = db.cachedScheduleDao()

    @Provides
    fun providePendingScheduleMutationDao(db: ShixuDatabase): PendingScheduleMutationDao =
        db.pendingScheduleMutationDao()
}
