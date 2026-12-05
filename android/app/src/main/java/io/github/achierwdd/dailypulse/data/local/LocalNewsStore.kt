package io.github.achierwdd.dailypulse.data.local

import androidx.room.withTransaction
import io.github.achierwdd.dailypulse.data.local.entity.ArticleEntity
import io.github.achierwdd.dailypulse.data.local.entity.ArticleWithStateRow
import io.github.achierwdd.dailypulse.data.local.entity.EditionEntity
import io.github.achierwdd.dailypulse.data.local.entity.HttpCacheMetaEntity
import io.github.achierwdd.dailypulse.data.model.SchemaV1Json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

data class CachedEdition(
    val sourceKey: String,
    val editionId: String,
    val date: String,
    val timezone: String,
    val generatedAt: String,
    val headlinePreview: String,
    val dailyOverview: String,
    val articleCount: Int,
    val contentSha256: String,
    val editionPath: String,
    val cachedAtEpochMs: Long,
    val isFullContentLoaded: Boolean
)

data class CachedArticle(
    val sourceKey: String,
    val editionId: String,
    val articleId: String,
    val position: Int,
    val category: String,
    val relatedCategories: List<String>,
    val titleZh: String,
    val titleOriginal: String,
    val summaryZh: String,
    val keyPoints: List<String>,
    val aiInsight: String,
    val sourceName: String,
    val sourceUrl: String,
    val publishedAt: String,
    val importance: Int,
    val tags: List<String>,
    val isRead: Boolean,
    val readAtEpochMs: Long?,
    val isBookmarked: Boolean,
    val bookmarkedAtEpochMs: Long?
)

interface LocalNewsStore {
    fun observeEditions(sourceKey: String): Flow<List<CachedEdition>>
    fun observeEdition(sourceKey: String, editionId: String): Flow<CachedEdition?>
    fun observeArticlesForEdition(sourceKey: String, editionId: String): Flow<List<CachedArticle>>
    fun observeBookmarkedArticles(sourceKey: String): Flow<List<CachedArticle>>
    fun observeBookmarkedCount(): Flow<Int>

    suspend fun getEdition(sourceKey: String, editionId: String): CachedEdition?
    suspend fun getLatestFullEdition(sourceKey: String): CachedEdition?
    suspend fun hasValidFullEditionCache(sourceKey: String, editionId: String): Boolean
    suspend fun countEditions(sourceKey: String): Int

    suspend fun getHttpCacheMeta(sourceKey: String, resourceUrl: String): HttpCacheMetaEntity?
    suspend fun upsertHttpCacheMeta(meta: HttpCacheMetaEntity)

    suspend fun saveFullEditionAtomically(
        edition: EditionEntity,
        articles: List<ArticleEntity>,
        cacheMetas: List<HttpCacheMetaEntity>
    )

    suspend fun saveArchiveEntriesAtomically(
        stubs: List<EditionEntity>,
        cacheMetas: List<HttpCacheMetaEntity>
    )

    suspend fun markArticleRead(articleId: String, nowEpochMs: Long)
    suspend fun toggleBookmark(articleId: String, nowEpochMs: Long): Boolean
}

class RoomLocalNewsStore(
    private val database: DailyPulseDatabase
) : LocalNewsStore {

    private val editionDao = database.editionDao()
    private val articleDao = database.articleDao()
    private val userStateDao = database.userArticleStateDao()
    private val httpCacheMetaDao = database.httpCacheMetaDao()

    override fun observeEditions(sourceKey: String): Flow<List<CachedEdition>> =
        editionDao.observeEditions(sourceKey).map { list -> list.map { it.toDomain() } }

    override fun observeEdition(sourceKey: String, editionId: String): Flow<CachedEdition?> =
        editionDao.observeEdition(sourceKey, editionId).map { it?.toDomain() }

    override fun observeArticlesForEdition(
        sourceKey: String,
        editionId: String
    ): Flow<List<CachedArticle>> =
        articleDao.observeArticlesForEdition(sourceKey, editionId).map { rows ->
            rows.map { it.toDomain() }
        }

    override fun observeBookmarkedArticles(sourceKey: String): Flow<List<CachedArticle>> =
        articleDao.observeBookmarkedArticles(sourceKey).map { rows ->
            rows.map { it.toDomain() }
        }

    override fun observeBookmarkedCount(): Flow<Int> =
        userStateDao.observeBookmarkedCount()

    override suspend fun getEdition(sourceKey: String, editionId: String): CachedEdition? =
        editionDao.getEdition(sourceKey, editionId)?.toDomain()

    override suspend fun getLatestFullEdition(sourceKey: String): CachedEdition? =
        editionDao.getLatestFullEdition(sourceKey)?.toDomain()

    override suspend fun hasValidFullEditionCache(sourceKey: String, editionId: String): Boolean {
        if (editionId.isBlank()) return false
        val edition = editionDao.getEdition(sourceKey, editionId) ?: return false
        if (!edition.isFullContentLoaded) return false
        return articleDao.countArticlesForEdition(sourceKey, editionId) > 0
    }

    override suspend fun countEditions(sourceKey: String): Int =
        editionDao.countEditions(sourceKey)

    override suspend fun getHttpCacheMeta(
        sourceKey: String,
        resourceUrl: String
    ): HttpCacheMetaEntity? = httpCacheMetaDao.getMeta(sourceKey, resourceUrl)

    override suspend fun upsertHttpCacheMeta(meta: HttpCacheMetaEntity) {
        httpCacheMetaDao.upsertMeta(meta)
    }

    override suspend fun saveFullEditionAtomically(
        edition: EditionEntity,
        articles: List<ArticleEntity>,
        cacheMetas: List<HttpCacheMetaEntity>
    ) {
        database.withTransaction {
            editionDao.upsertEdition(edition)
            articleDao.deleteArticlesForEdition(edition.sourceKey, edition.editionId)
            articleDao.insertArticles(articles)
            for (meta in cacheMetas) {
                httpCacheMetaDao.upsertMeta(meta)
            }
        }
    }

    override suspend fun saveArchiveEntriesAtomically(
        stubs: List<EditionEntity>,
        cacheMetas: List<HttpCacheMetaEntity>
    ) {
        database.withTransaction {
            for (stub in stubs) {
                val insertedId = editionDao.insertArchivePlaceholderIgnore(stub)
                if (insertedId == -1L) {
                    editionDao.updateArchiveStubIfNotFull(
                        sourceKey = stub.sourceKey,
                        editionId = stub.editionId,
                        date = stub.date,
                        generatedAt = stub.generatedAt,
                        headlinePreview = stub.headlinePreview,
                        articleCount = stub.articleCount,
                        contentSha256 = stub.contentSha256,
                        editionPath = stub.editionPath
                    )
                }
            }
            for (meta in cacheMetas) {
                httpCacheMetaDao.upsertMeta(meta)
            }
        }
    }

    override suspend fun markArticleRead(articleId: String, nowEpochMs: Long) {
        userStateDao.markRead(articleId, nowEpochMs)
    }

    override suspend fun toggleBookmark(articleId: String, nowEpochMs: Long): Boolean =
        userStateDao.toggleBookmark(articleId, nowEpochMs)

    companion object {
        private val stringListSerializer = ListSerializer(String.serializer())

        fun encodeStringList(items: List<String>): String =
            SchemaV1Json.encodeToString(stringListSerializer, items)

        fun decodeStringList(rawJson: String): List<String> =
            if (rawJson.isBlank()) {
                emptyList()
            } else {
                runCatching {
                    SchemaV1Json.decodeFromString(stringListSerializer, rawJson)
                }.getOrDefault(emptyList())
            }
    }
}

private fun EditionEntity.toDomain(): CachedEdition = CachedEdition(
    sourceKey = sourceKey,
    editionId = editionId,
    date = date,
    timezone = timezone,
    generatedAt = generatedAt,
    headlinePreview = headlinePreview,
    dailyOverview = dailyOverview,
    articleCount = articleCount,
    contentSha256 = contentSha256,
    editionPath = editionPath,
    cachedAtEpochMs = cachedAtEpochMs,
    isFullContentLoaded = isFullContentLoaded
)

private fun ArticleWithStateRow.toDomain(): CachedArticle = CachedArticle(
    sourceKey = sourceKey,
    editionId = editionId,
    articleId = articleId,
    position = position,
    category = category,
    relatedCategories = RoomLocalNewsStore.decodeStringList(relatedCategoriesJson),
    titleZh = titleZh,
    titleOriginal = titleOriginal,
    summaryZh = summaryZh,
    keyPoints = RoomLocalNewsStore.decodeStringList(keyPointsJson),
    aiInsight = aiInsight,
    sourceName = sourceName,
    sourceUrl = sourceUrl,
    publishedAt = publishedAt,
    importance = importance,
    tags = RoomLocalNewsStore.decodeStringList(tagsJson),
    isRead = isRead,
    readAtEpochMs = readAtEpochMs,
    isBookmarked = isBookmarked,
    bookmarkedAtEpochMs = bookmarkedAtEpochMs
)
