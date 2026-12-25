package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [
    ProxyEntity::class,
    DeviceProfileEntity::class,
    BrowserSessionEntity::class,
    SessionLogEntity::class,
    WebsiteTestEntity::class,
    AppSettingsEntity::class,
    ErrorLogEntity::class,
    ActivityEventEntity::class
  ],
  version = 2,
  exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun proxyDao(): ProxyDao
  abstract fun deviceProfileDao(): DeviceProfileDao
  abstract fun browserSessionDao(): BrowserSessionDao
  abstract fun sessionLogDao(): SessionLogDao
  abstract fun websiteTestDao(): WebsiteTestDao
  abstract fun appSettingsDao(): AppSettingsDao
  abstract fun errorLogDao(): ErrorLogDao
  abstract fun activityEventDao(): ActivityEventDao

  companion object {
    @Volatile
    private var INSTANCE: AppDatabase? = null

    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE proxies ADD COLUMN region TEXT")
        db.execSQL("ALTER TABLE proxies ADD COLUMN city TEXT")
        db.execSQL("ALTER TABLE proxies ADD COLUMN timezone TEXT")
        db.execSQL("ALTER TABLE proxies ADD COLUMN utcOffsetSeconds INTEGER")

        db.execSQL("ALTER TABLE website_tests ADD COLUMN proxyExitIp TEXT")
        db.execSQL("ALTER TABLE website_tests ADD COLUMN proxyLocation TEXT")
        db.execSQL("ALTER TABLE website_tests ADD COLUMN proxyTimezone TEXT")
        db.execSQL("ALTER TABLE website_tests ADD COLUMN dwellSeconds INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE website_tests ADD COLUMN deviceSpecs TEXT")

        db.execSQL("ALTER TABLE app_settings ADD COLUMN websiteTestDwellSeconds INTEGER NOT NULL DEFAULT 15")
        db.execSQL("ALTER TABLE app_settings ADD COLUMN autoRandomizeProfile INTEGER NOT NULL DEFAULT 1")
      }
    }

    fun getInstance(context: Context): AppDatabase {
      return INSTANCE ?: synchronized(this) {
        val instance = Room.databaseBuilder(
          context.applicationContext,
          AppDatabase::class.java,
          "proxy_browser_manager.db"
        )
          .addMigrations(MIGRATION_1_2)
          .build()
        INSTANCE = instance
        instance
      }
    }
  }
}
