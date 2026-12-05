package io.github.achierwdd.dailypulse.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.achierwdd.dailypulse.data.local.entity.ArticleEntity
import io.github.achierwdd.dailypulse.data.local.entity.ArticleWithStateRow
import io.github.achierwdd.dailypulse.data.local.entity.EditionEntity
import io.github.achierwdd.dailypulse.data.local.entity.HttpCacheMetaEntity
import io.github.achierwdd.dailypulse.data.local.entity.UserArticleStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface EditionDao {
    @Query(
        """
        SELECT * FROM editions
        WHERE source_key = :sourceKey
        ORDER BY date DESC, edition_id DESC
        """
    )
    fun observeEditions(sourceKey: String): Flow<List<EditionEntity>>

    @Query(
        """
        SELECT * FROM editions
        WHERE source_key = :sourceKey AND edition_id = :editionId
        LIMIT 1
        """
    )
    fun observeEdition(sourceKey: String, editionId: String): Flow<EditionEntity?>

    @Query(
        """
        SELECT * FROM editions
        WHERE source_key = :sourceKey AND edition_id = :editionId
        LIMIT 1
        """
    )
    suspend fun getEdition(sourceKey: String, editionId: String): EditionEntity?

    @Query(
        """
        SELECT * FROM editions
        WHERE source_key = :sourceKey AND is_full_content_loaded = 1
        ORDER BY date DESC, edition_id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestFullEdition(sourceKey: String): EditionEntity?

    @Query(
        """
        SELECT COUNT(*) FROM editions
        WHERE source_key = :sourceKey
        """
    )
    suspend fun countEditions(sourceKey: String): Int

    @Upsert
    suspend fun upsertEdition(edition: EditionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArchivePlaceholderIgnore(edition: EditionEntity): Long

    @Query(
        """
        UPDATE editions
        SET date = :date,
            generated_at = :generatedAt,
            headline_preview = :headlinePreview,
            article_count = :articleCount,
            content_sha256 = CASE WHEN :contentSha256 != '' THEN :contentSha256 ELSE content_sha256 END,
            edition_path = CASE WHEN :editionPath != '' THEN :editionPath ELSE edition_path END
        WHERE source_key = :sourceKey
          AND edition_id = :editionId
          AND is_full_content_loaded = 0
        """
    )
    suspend fun updateArchiveStubIfNotFull(
        sourceKey: String,
        editionId: String,
        date: String,
        generatedAt: String,
        headlinePreview: String,
        articleCount: Int,
        contentSha256: String,
        editionPath: String
    )
}

@Dao
interface ArticleDao {
    @Query(
        """
        SELECT a.*,
               COALESCE(u.is_read, 0) AS is_read,
               u.read_at_epoch_ms AS read_at_epoch_ms,
               COALESCE(u.is_bookmarked, 0) AS is_bookmarked,
               u.bookmarked_at_epoch_ms AS bookmarked_at_epoch_ms
        FROM articles a
        LEFT JOIN user_article_states u ON a.article_id = u.article_id
        WHERE a.source_key = :sourceKey AND a.edition_id = :editionId
        ORDER BY a.position ASC
        """
    )
    fun observeArticlesForEdition(sourceKey: String, editionId: String): Flow<List<ArticleWithStateRow>>

    @Query(
        """
        SELECT a.*,
               COALESCE(u.is_read, 0) AS is_read,
               u.read_at_epoch_ms AS read_at_epoch_ms,
               u.is_bookmarked AS is_bookmarked,
               u.bookmarked_at_epoch_ms AS bookmarked_at_epoch_ms
        FROM articles a
        INNER JOIN user_article_states u ON a.article_id = u.article_id
        WHERE a.source_key = :sourceKey
          AND u.is_bookmarked = 1
          AND a.edition_id = (
              SELECT MAX(a2.edition_id)
              FROM articles a2
              WHERE a2.source_key = a.source_key AND a2.article_id = a.article_id
          )
        ORDER BY u.bookmarked_at_epoch_ms DESC, a.published_at DESC
        """
    )
    fun observeBookmarkedArticles(sourceKey: String): Flow<List<ArticleWithStateRow>>

    @Query(
        """
        SELECT COUNT(*) FROM articles
        WHERE source_key = :sourceKey AND edition_id = :editionId
        """
    )
    suspend fun countArticlesForEdition(sourceKey: String, editionId: String): Int

    @Query(
        """
        DELETE FROM articles
        WHERE source_key = :sourceKey AND edition_id = :editionId
        """
    )
    suspend fun deleteArticlesForEdition(sourceKey: String, editionId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArticles(articles: List<ArticleEntity>)
}

@Dao
interface UserArticleStateDao {
    @Query("SELECT * FROM user_article_states WHERE article_id = :articleId LIMIT 1")
    suspend fun getState(articleId: String): UserArticleStateEntity?

    @Query("SELECT COUNT(*) FROM user_article_states WHERE is_bookmarked = 1")
    fun observeBookmarkedCount(): Flow<Int>

    @Upsert
    suspend fun upsertState(state: UserArticleStateEntity)

    @Transaction
    suspend fun markRead(articleId: String, nowEpochMs: Long) {
        val current = getState(articleId)
        val updated = if (current == null) {
            UserArticleStateEntity(
                articleId = articleId,
                isRead = true,
                readAtEpochMs = nowEpochMs,
                isBookmarked = false,
                bookmarkedAtEpochMs = null
            )
        } else if (current.isRead) {
            return
        } else {
            current.copy(isRead = true, readAtEpochMs = nowEpochMs)
        }
        upsertState(updated)
    }

    @Transaction
    suspend fun toggleBookmark(articleId: String, nowEpochMs: Long): Boolean {
        val current = getState(articleId)
        val nextBookmarked = !(current?.isBookmarked ?: false)
        val updated = if (current == null) {
            UserArticleStateEntity(
                articleId = articleId,
                isRead = false,
                readAtEpochMs = null,
                isBookmarked = nextBookmarked,
                bookmarkedAtEpochMs = if (nextBookmarked) nowEpochMs else null
            )
        } else {
            current.copy(
                isBookmarked = nextBookmarked,
                bookmarkedAtEpochMs = if (nextBookmarked) nowEpochMs else null
            )
        }
        upsertState(updated)
        return nextBookmarked
    }
}

@Dao
interface HttpCacheMetaDao {
    @Query(
        """
        SELECT * FROM http_cache_meta
        WHERE source_key = :sourceKey AND resource_url = :resourceUrl
        LIMIT 1
        """
    )
    suspend fun getMeta(sourceKey: String, resourceUrl: String): HttpCacheMetaEntity?

    @Upsert
    suspend fun upsertMeta(meta: HttpCacheMetaEntity)

    @Query(
        """
        DELETE FROM http_cache_meta
        WHERE source_key = :sourceKey AND resource_url = :resourceUrl
        """
    )
    suspend fun deleteMeta(sourceKey: String, resourceUrl: String)
}
