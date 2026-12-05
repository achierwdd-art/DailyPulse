package io.github.achierwdd.dailypulse.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.achierwdd.dailypulse.data.local.dao.ArticleDao
import io.github.achierwdd.dailypulse.data.local.dao.EditionDao
import io.github.achierwdd.dailypulse.data.local.dao.HttpCacheMetaDao
import io.github.achierwdd.dailypulse.data.local.dao.UserArticleStateDao
import io.github.achierwdd.dailypulse.data.local.entity.ArticleEntity
import io.github.achierwdd.dailypulse.data.local.entity.EditionEntity
import io.github.achierwdd.dailypulse.data.local.entity.HttpCacheMetaEntity
import io.github.achierwdd.dailypulse.data.local.entity.UserArticleStateEntity

@Database(
    entities = [
        EditionEntity::class,
        ArticleEntity::class,
        UserArticleStateEntity::class,
        HttpCacheMetaEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class DailyPulseDatabase : RoomDatabase() {
    abstract fun editionDao(): EditionDao
    abstract fun articleDao(): ArticleDao
    abstract fun userArticleStateDao(): UserArticleStateDao
    abstract fun httpCacheMetaDao(): HttpCacheMetaDao

    companion object {
        const val DATABASE_NAME = "dailypulse.db"

        fun create(context: Context): DailyPulseDatabase {
            // 严禁默认使用 fallbackToDestructiveMigration()，后续版本升级必须提供显式 Migration
            return Room.databaseBuilder(
                context.applicationContext,
                DailyPulseDatabase::class.java,
                DATABASE_NAME
            ).build()
        }
    }
}
