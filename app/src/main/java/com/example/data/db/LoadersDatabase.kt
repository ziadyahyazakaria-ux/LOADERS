package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.domain.model.ComponentType
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.ComponentUpdateStrategy
import com.example.domain.model.DownloadStatus

class LoadersTypeConverters {
  @TypeConverter fun fromDownloadStatus(v: DownloadStatus): String = v.name
  @TypeConverter fun toDownloadStatus(v: String): DownloadStatus =
    runCatching { DownloadStatus.valueOf(v) }.getOrDefault(DownloadStatus.FAILED)

  @TypeConverter fun fromComponentType(v: ComponentType): String = v.name
  @TypeConverter fun toComponentType(v: String): ComponentType =
    runCatching { ComponentType.valueOf(v) }.getOrDefault(ComponentType.YT_DLP)

  @TypeConverter fun fromComponentUpdateStatus(v: ComponentUpdateStatus): String = v.name
  @TypeConverter fun toComponentUpdateStatus(v: String): ComponentUpdateStatus =
    runCatching { ComponentUpdateStatus.valueOf(v) }.getOrDefault(ComponentUpdateStatus.UNAVAILABLE)

  @TypeConverter fun fromComponentUpdateStrategy(v: ComponentUpdateStrategy): String = v.name
  @TypeConverter fun toComponentUpdateStrategy(v: String): ComponentUpdateStrategy =
    runCatching { ComponentUpdateStrategy.valueOf(v) }.getOrDefault(ComponentUpdateStrategy.APP_RELEASE_BUNDLED)
}

@Database(
  entities = [
    DownloadTaskEntity::class,
    ComponentInfoEntity::class,
    UpdateHistoryEntity::class,
  ],
  version = 2,
  exportSchema = false,
)
@TypeConverters(LoadersTypeConverters::class)
abstract class LoadersDatabase : RoomDatabase() {
  abstract fun downloadTaskDao(): DownloadTaskDao
  abstract fun componentDao(): ComponentDao

  companion object {
    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE download_tasks ADD COLUMN expectsAudio INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE download_tasks ADD COLUMN preset TEXT NOT NULL DEFAULT 'BEST_AVAILABLE'")
        db.execSQL("ALTER TABLE download_tasks ADD COLUMN audioOutputFormat TEXT NOT NULL DEFAULT 'M4A'")
      }
    }

    @Volatile private var instance: LoadersDatabase? = null

    fun getInstance(context: Context): LoadersDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          LoadersDatabase::class.java,
          "loaders_app.db",
        )
          .addMigrations(MIGRATION_1_2)
          .build()
          .also { instance = it }
      }
    }
  }
}
