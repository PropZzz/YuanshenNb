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

    @Provides
    @Singleton
    fun provideShixuDatabase(
        @ApplicationContext context: Context,
    ): ShixuDatabase =
        Room.databaseBuilder(
            context,
            ShixuDatabase::class.java,
            "shixu_v2.db",
        ).addMigrations(migration1To2).build()

    @Provides
    fun providePendingBiometricDao(db: ShixuDatabase): PendingBiometricDao = db.pendingBiometricDao()

    @Provides
    fun provideCachedScheduleDao(db: ShixuDatabase): CachedScheduleDao = db.cachedScheduleDao()
}
