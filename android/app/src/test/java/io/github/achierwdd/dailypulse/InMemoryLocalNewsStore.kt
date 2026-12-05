package io.github.achierwdd.dailypulse

import io.github.achierwdd.dailypulse.data.local.CachedArticle
import io.github.achierwdd.dailypulse.data.local.CachedEdition
import io.github.achierwdd.dailypulse.data.local.LocalNewsStore
import io.github.achierwdd.dailypulse.data.local.RoomLocalNewsStore
import io.github.achierwdd.dailypulse.data.local.entity.ArticleEntity
import io.github.achierwdd.dailypulse.data.local.entity.EditionEntity
import io.github.achierwdd.dailypulse.data.local.entity.HttpCacheMetaEntity
import io.github.achierwdd.dailypulse.data.local.entity.UserArticleStateEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * 仅用于 JVM 单元测试的内存版 LocalNewsStore，精确模拟 Room 事务原子性与用户状态隔离。
 */
class InMemoryLocalNewsStore : LocalNewsStore {

    private val editionsState = MutableStateFlow<Map<Pair<String, String>, EditionEntity>>(emptyMap())
    private val articlesState = MutableStateFlow<Map<Pair<String, String>, List<ArticleEntity>>>(emptyMap())
    private val userStates = MutableStateFlow<Map<String, UserArticleStateEntity>>(emptyMap())
    private val cacheMetas = mutableMapOf<Pair<String, String>, HttpCacheMetaEntity>()

    var failOnNextSaveEdition: Boolean = false

    fun clearEditionsAndArticlesOnly() {
        editionsState.value = emptyMap()
        articlesState.value = emptyMap()
    }

    override fun observeEditions(sourceKey: String): Flow<List<CachedEdition>> =
        editionsState.map { map ->
            map.values
                .filter { it.sourceKey == sourceKey }
                .sortedWith(compareByDescending<EditionEntity> { it.date }.thenByDescending { it.editionId })
                .map { it.toCached() }
        }

    override fun observeEdition(sourceKey: String, editionId: String): Flow<CachedEdition?> =
        editionsState.map { it[sourceKey to editionId]?.toCached() }

    override fun observeArticlesForEdition(
        sourceKey: String,
        editionId: String
    ): Flow<List<CachedArticle>> =
        articlesState.map { allArticles ->
            val list = allArticles[sourceKey to editionId].orEmpty()
            val states = userStates.value
            list.sortedBy { it.position }.map { it.toCached(states[it.articleId]) }
        }

    override fun observeBookmarkedArticles(sourceKey: String): Flow<List<CachedArticle>> =
        userStates.map { states ->
            val bookmarkedIds = states.values.filter { it.isBookmarked }.associateBy { it.articleId }
            articlesState.value.entries
                .filter { it.key.first == sourceKey }
                .flatMap { it.value }
                .filter { it.articleId in bookmarkedIds }
                .groupBy { it.articleId }
                .values
                .map { group -> group.maxBy { it.editionId } }
                .map { it.toCached(bookmarkedIds[it.articleId]) }
                .sortedByDescending { it.bookmarkedAtEpochMs ?: 0L }
        }

    override fun observeBookmarkedCount(): Flow<Int> =
        userStates.map { map -> map.values.count { it.isBookmarked } }

    override suspend fun getEdition(sourceKey: String, editionId: String): CachedEdition? =
        editionsState.value[sourceKey to editionId]?.toCached()

    override suspend fun getLatestFullEdition(sourceKey: String): CachedEdition? =
        editionsState.value.values
            .filter { it.sourceKey == sourceKey && it.isFullContentLoaded }
            .sortedWith(compareByDescending<EditionEntity> { it.date }.thenByDescending { it.editionId })
            .firstOrNull()
            ?.toCached()

    override suspend fun hasValidFullEditionCache(sourceKey: String, editionId: String): Boolean {
        val edition = editionsState.value[sourceKey to editionId] ?: return false
        if (!edition.isFullContentLoaded) return false
        return articlesState.value[sourceKey to editionId].orEmpty().isNotEmpty()
    }

    override suspend fun countEditions(sourceKey: String): Int =
        editionsState.value.values.count { it.sourceKey == sourceKey }

    override suspend fun getHttpCacheMeta(
        sourceKey: String,
        resourceUrl: String
    ): HttpCacheMetaEntity? = cacheMetas[sourceKey to resourceUrl]

    override suspend fun upsertHttpCacheMeta(meta: HttpCacheMetaEntity) {
        cacheMetas[meta.sourceKey to meta.resourceUrl] = meta
    }

    override suspend fun saveFullEditionAtomically(
        edition: EditionEntity,
        articles: List<ArticleEntity>,
        cacheMetas: List<HttpCacheMetaEntity>
    ) {
        if (failOnNextSaveEdition) {
            failOnNextSaveEdition = false
            throw IllegalStateException("模拟数据库事务异常回滚")
        }
        val key = edition.sourceKey to edition.editionId
        editionsState.value = editionsState.value + (key to edition)
        articlesState.value = articlesState.value + (key to articles)
        for (meta in cacheMetas) {
            this.cacheMetas[meta.sourceKey to meta.resourceUrl] = meta
        }
    }

    override suspend fun saveArchiveEntriesAtomically(
        stubs: List<EditionEntity>,
        cacheMetas: List<HttpCacheMetaEntity>
    ) {
        val current = editionsState.value.toMutableMap()
        for (stub in stubs) {
            val key = stub.sourceKey to stub.editionId
            val existing = current[key]
            if (existing == null || !existing.isFullContentLoaded) {
                current[key] = stub
            }
        }
        editionsState.value = current
        for (meta in cacheMetas) {
            this.cacheMetas[meta.sourceKey to meta.resourceUrl] = meta
        }
    }

    override suspend fun markArticleRead(articleId: String, nowEpochMs: Long) {
        val current = userStates.value[articleId]
        val next = current?.copy(isRead = true, readAtEpochMs = nowEpochMs)
            ?: UserArticleStateEntity(articleId = articleId, isRead = true, readAtEpochMs = nowEpochMs)
        userStates.value = userStates.value + (articleId to next)
    }

    override suspend fun toggleBookmark(articleId: String, nowEpochMs: Long): Boolean {
        val current = userStates.value[articleId]
        val nextBookmarked = !(current?.isBookmarked ?: false)
        val next = (current ?: UserArticleStateEntity(articleId = articleId)).copy(
            isBookmarked = nextBookmarked,
            bookmarkedAtEpochMs = if (nextBookmarked) nowEpochMs else null
        )
        userStates.value = userStates.value + (articleId to next)
        return nextBookmarked
    }

    private fun EditionEntity.toCached() = CachedEdition(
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

    private fun ArticleEntity.toCached(state: UserArticleStateEntity?) = CachedArticle(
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
        isRead = state?.isRead ?: false,
        readAtEpochMs = state?.readAtEpochMs,
        isBookmarked = state?.isBookmarked ?: false,
        bookmarkedAtEpochMs = state?.bookmarkedAtEpochMs
    )
}
