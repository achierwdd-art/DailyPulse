package io.github.achierwdd.dailypulse.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "editions",
    primaryKeys = ["source_key", "edition_id"],
    indices = [
        Index(value = ["source_key", "date"]),
        Index(value = ["source_key", "cached_at_epoch_ms"])
    ]
)
data class EditionEntity(
    @ColumnInfo(name = "source_key") val sourceKey: String,
    @ColumnInfo(name = "edition_id") val editionId: String,
    @ColumnInfo(name = "date") val date: String,
    @ColumnInfo(name = "timezone") val timezone: String,
    @ColumnInfo(name = "generated_at") val generatedAt: String,
    @ColumnInfo(name = "headline_preview") val headlinePreview: String,
    @ColumnInfo(name = "daily_overview") val dailyOverview: String,
    @ColumnInfo(name = "article_count") val articleCount: Int,
    @ColumnInfo(name = "content_sha256") val contentSha256: String,
    @ColumnInfo(name = "edition_path") val editionPath: String,
    @ColumnInfo(name = "cached_at_epoch_ms") val cachedAtEpochMs: Long,
    @ColumnInfo(name = "is_full_content_loaded") val isFullContentLoaded: Boolean
)

@Entity(
    tableName = "articles",
    primaryKeys = ["source_key", "edition_id", "article_id"],
    foreignKeys = [
        ForeignKey(
            entity = EditionEntity::class,
            parentColumns = ["source_key", "edition_id"],
            childColumns = ["source_key", "edition_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["source_key", "edition_id", "position"]),
        Index(value = ["article_id"])
    ]
)
data class ArticleEntity(
    @ColumnInfo(name = "source_key") val sourceKey: String,
    @ColumnInfo(name = "edition_id") val editionId: String,
    @ColumnInfo(name = "article_id") val articleId: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "related_categories_json") val relatedCategoriesJson: String,
    @ColumnInfo(name = "title_zh") val titleZh: String,
    @ColumnInfo(name = "title_original") val titleOriginal: String,
    @ColumnInfo(name = "summary_zh") val summaryZh: String,
    @ColumnInfo(name = "key_points_json") val keyPointsJson: String,
    @ColumnInfo(name = "ai_insight") val aiInsight: String,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "source_url") val sourceUrl: String,
    @ColumnInfo(name = "published_at") val publishedAt: String,
    @ColumnInfo(name = "importance") val importance: Int,
    @ColumnInfo(name = "tags_json") val tagsJson: String
)

/**
 * 独立存储用户阅读与收藏状态，不与 articles 表建立级联删除外键，
 * 确保云端内容刷新、跨期同步或重复入库绝不覆盖或丢失用户状态。
 */
@Entity(
    tableName = "user_article_states",
    indices = [
        Index(value = ["is_bookmarked", "bookmarked_at_epoch_ms"])
    ]
)
data class UserArticleStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "article_id") val articleId: String,
    @ColumnInfo(name = "is_read") val isRead: Boolean = false,
    @ColumnInfo(name = "read_at_epoch_ms") val readAtEpochMs: Long? = null,
    @ColumnInfo(name = "is_bookmarked") val isBookmarked: Boolean = false,
    @ColumnInfo(name = "bookmarked_at_epoch_ms") val bookmarkedAtEpochMs: Long? = null
)

/**
 * HTTP 条件请求元数据表，按数据源（source_key）与完整资源 URL（resource_url）双重隔离。
 */
@Entity(
    tableName = "http_cache_meta",
    primaryKeys = ["source_key", "resource_url"]
)
data class HttpCacheMetaEntity(
    @ColumnInfo(name = "source_key") val sourceKey: String,
    @ColumnInfo(name = "resource_url") val resourceUrl: String,
    @ColumnInfo(name = "etag") val etag: String? = null,
    @ColumnInfo(name = "last_modified") val lastModified: String? = null,
    @ColumnInfo(name = "content_sha256") val contentSha256: String? = null,
    @ColumnInfo(name = "edition_id") val editionId: String? = null,
    @ColumnInfo(name = "updated_at_epoch_ms") val updatedAtEpochMs: Long
)

data class ArticleWithStateRow(
    @ColumnInfo(name = "source_key") val sourceKey: String,
    @ColumnInfo(name = "edition_id") val editionId: String,
    @ColumnInfo(name = "article_id") val articleId: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "related_categories_json") val relatedCategoriesJson: String,
    @ColumnInfo(name = "title_zh") val titleZh: String,
    @ColumnInfo(name = "title_original") val titleOriginal: String,
    @ColumnInfo(name = "summary_zh") val summaryZh: String,
    @ColumnInfo(name = "key_points_json") val keyPointsJson: String,
    @ColumnInfo(name = "ai_insight") val aiInsight: String,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "source_url") val sourceUrl: String,
    @ColumnInfo(name = "published_at") val publishedAt: String,
    @ColumnInfo(name = "importance") val importance: Int,
    @ColumnInfo(name = "tags_json") val tagsJson: String,
    @ColumnInfo(name = "is_read") val isRead: Boolean,
    @ColumnInfo(name = "read_at_epoch_ms") val readAtEpochMs: Long?,
    @ColumnInfo(name = "is_bookmarked") val isBookmarked: Boolean,
    @ColumnInfo(name = "bookmarked_at_epoch_ms") val bookmarkedAtEpochMs: Long?
)
