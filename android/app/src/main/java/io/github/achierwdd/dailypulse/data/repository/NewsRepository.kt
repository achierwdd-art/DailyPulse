package io.github.achierwdd.dailypulse.data.repository

import io.github.achierwdd.dailypulse.data.local.CachedArticle
import io.github.achierwdd.dailypulse.data.local.CachedEdition
import io.github.achierwdd.dailypulse.data.local.LocalNewsStore
import io.github.achierwdd.dailypulse.data.local.RoomLocalNewsStore
import io.github.achierwdd.dailypulse.data.local.entity.ArticleEntity
import io.github.achierwdd.dailypulse.data.local.entity.EditionEntity
import io.github.achierwdd.dailypulse.data.local.entity.HttpCacheMetaEntity
import io.github.achierwdd.dailypulse.data.model.EditionDto
import io.github.achierwdd.dailypulse.data.model.ManifestDto
import io.github.achierwdd.dailypulse.data.model.MonthArchiveDto
import io.github.achierwdd.dailypulse.data.model.MonthsIndexDto
import io.github.achierwdd.dailypulse.data.model.SchemaV1Json
import io.github.achierwdd.dailypulse.data.remote.ConditionalHttpResponse
import io.github.achierwdd.dailypulse.data.remote.FeedHttpException
import io.github.achierwdd.dailypulse.data.remote.StaticFeedClient
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class DataIntegrityException(override val message: String) : IllegalStateException(message)

sealed interface SyncResult {
    data class Updated(val editionId: String, val fromNetwork: Boolean = true) : SyncResult
    data class UpToDate(val editionId: String) : SyncResult
    data class Error(
        val message: String,
        val isNetworkError: Boolean,
        val hasLocalCache: Boolean
    ) : SyncResult
}

interface NewsDataSource {
    val sourceKey: String
    fun observeEditions(): Flow<List<CachedEdition>>
    fun observeEdition(editionId: String): Flow<CachedEdition?>
    fun observeArticles(editionId: String): Flow<List<CachedArticle>>
    fun observeBookmarkedArticles(): Flow<List<CachedArticle>>
    fun observeBookmarkedCount(): Flow<Int>
    suspend fun getLatestCachedEditionId(): String?

    suspend fun syncLatestEdition(): SyncResult
    suspend fun syncArchiveIndex(maxMonths: Int = 3): Result<Int>
    suspend fun loadOrFetchEdition(editionId: String, forceRefresh: Boolean = false): SyncResult

    suspend fun markArticleRead(articleId: String)
    suspend fun toggleBookmark(articleId: String): Boolean
}

class NewsRepository(
    private val feedClient: StaticFeedClient,
    private val localStore: LocalNewsStore,
    private val json: Json = SchemaV1Json,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : NewsDataSource {

    override val sourceKey: String
        get() = feedClient.sourceKey

    override fun observeEditions(): Flow<List<CachedEdition>> =
        localStore.observeEditions(sourceKey)

    override fun observeEdition(editionId: String): Flow<CachedEdition?> =
        localStore.observeEdition(sourceKey, editionId)

    override fun observeArticles(editionId: String): Flow<List<CachedArticle>> =
        localStore.observeArticlesForEdition(sourceKey, editionId)

    override fun observeBookmarkedArticles(): Flow<List<CachedArticle>> =
        localStore.observeBookmarkedArticles(sourceKey)

    override fun observeBookmarkedCount(): Flow<Int> =
        localStore.observeBookmarkedCount()

    override suspend fun getLatestCachedEditionId(): String? =
        localStore.getLatestFullEdition(sourceKey)?.editionId

    override suspend fun syncLatestEdition(): SyncResult {
        return try {
            val manifestUrl = feedClient.resolveUrl("manifest.json").toString()
            val manifestMeta = localStore.getHttpCacheMeta(sourceKey, manifestUrl)
            val cachedEditionId = manifestMeta?.editionId
            val canUseConditionalManifest =
                !cachedEditionId.isNullOrBlank() &&
                    localStore.hasValidFullEditionCache(sourceKey, cachedEditionId)

            var manifestResp = feedClient.fetchConditional(
                relativePath = "manifest.json",
                ifNoneMatch = if (canUseConditionalManifest) manifestMeta?.etag else null,
                ifModifiedSince = if (canUseConditionalManifest) manifestMeta?.lastModified else null
            )

            if (manifestResp is ConditionalHttpResponse.NotModified) {
                if (!cachedEditionId.isNullOrBlank() &&
                    localStore.hasValidFullEditionCache(sourceKey, cachedEditionId)
                ) {
                    localStore.upsertHttpCacheMeta(
                        manifestMeta!!.copy(
                            etag = manifestResp.etag ?: manifestMeta.etag,
                            lastModified = manifestResp.lastModified ?: manifestMeta.lastModified,
                            updatedAtEpochMs = clockMs()
                        )
                    )
                    return SyncResult.UpToDate(cachedEditionId)
                }
                // 本地缓存实际无效时严禁采信 304，重新发起无条件请求
                manifestResp = feedClient.fetchConditional("manifest.json")
            }

            val modifiedManifest = manifestResp as ConditionalHttpResponse.Modified
            val manifest = parseAndValidateManifest(modifiedManifest.bodyText)

            val manifestCacheMeta = HttpCacheMetaEntity(
                sourceKey = sourceKey,
                resourceUrl = manifestUrl,
                etag = modifiedManifest.etag,
                lastModified = modifiedManifest.lastModified,
                contentSha256 = manifest.contentSha256.lowercase(Locale.ROOT).ifBlank { null },
                editionId = manifest.latestEditionId,
                updatedAtEpochMs = clockMs()
            )

            // 应用层 content_sha256 比对：若本地已有完整有效缓存且 SHA-256 完全匹配，跳过下载正文
            val existingEdition = localStore.getEdition(sourceKey, manifest.latestEditionId)
            val expectedSha = manifest.contentSha256.trim().lowercase(Locale.ROOT)
            if (expectedSha.isNotEmpty() &&
                existingEdition != null &&
                existingEdition.contentSha256.equals(expectedSha, ignoreCase = true) &&
                localStore.hasValidFullEditionCache(sourceKey, manifest.latestEditionId)
            ) {
                localStore.upsertHttpCacheMeta(manifestCacheMeta)
                return SyncResult.UpToDate(manifest.latestEditionId)
            }

            val targetRelPath = manifest.latestPath.ifBlank { "latest.json" }
            val canonicalEditionPath = manifest.latestEditionPath.ifBlank {
                defaultEditionPath(manifest.latestDate)
            }

            fetchAndPersistEdition(
                relativePath = targetRelPath,
                canonicalEditionPath = canonicalEditionPath,
                expectedEditionId = manifest.latestEditionId,
                expectedSha256 = expectedSha.ifEmpty { null },
                extraCacheMetas = listOf(manifestCacheMeta)
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val hasCache = localStore.getLatestFullEdition(sourceKey) != null
            SyncResult.Error(
                message = toReadableMessage(t),
                isNetworkError = isNetworkFailure(t),
                hasLocalCache = hasCache
            )
        }
    }

    override suspend fun syncArchiveIndex(maxMonths: Int): Result<Int> {
        return try {
            val monthsRelPath = "archive/months.json"
            val monthsUrl = feedClient.resolveUrl(monthsRelPath).toString()
            val monthsMeta = localStore.getHttpCacheMeta(sourceKey, monthsUrl)
            val hasExistingEditions = localStore.countEditions(sourceKey) > 0

            var monthsResp = feedClient.fetchConditional(
                relativePath = monthsRelPath,
                ifNoneMatch = if (hasExistingEditions) monthsMeta?.etag else null,
                ifModifiedSince = if (hasExistingEditions) monthsMeta?.lastModified else null
            )

            if (monthsResp is ConditionalHttpResponse.NotModified) {
                if (localStore.countEditions(sourceKey) > 0) {
                    return Result.success(localStore.countEditions(sourceKey))
                }
                monthsResp = feedClient.fetchConditional(monthsRelPath)
            }

            val modifiedMonths = monthsResp as ConditionalHttpResponse.Modified
            val monthsIndex = json.decodeFromString(MonthsIndexDto.serializer(), modifiedMonths.bodyText)
            if (monthsIndex.schemaVersion != 1) {
                throw DataIntegrityException("不支持的归档月份索引协议版本: ${monthsIndex.schemaVersion}")
            }

            val now = clockMs()
            val cacheMetas = mutableListOf(
                HttpCacheMetaEntity(
                    sourceKey = sourceKey,
                    resourceUrl = monthsUrl,
                    etag = modifiedMonths.etag,
                    lastModified = modifiedMonths.lastModified,
                    updatedAtEpochMs = now
                )
            )
            val stubs = mutableListOf<EditionEntity>()

            for (month in monthsIndex.months.take(maxMonths)) {
                val monthRelPath = "archive/$month.json"
                val monthUrl = feedClient.resolveUrl(monthRelPath).toString()
                val monthMeta = localStore.getHttpCacheMeta(sourceKey, monthUrl)
                var monthResp = feedClient.fetchConditional(
                    relativePath = monthRelPath,
                    ifNoneMatch = if (hasExistingEditions) monthMeta?.etag else null,
                    ifModifiedSince = if (hasExistingEditions) monthMeta?.lastModified else null
                )
                if (monthResp is ConditionalHttpResponse.NotModified) {
                    if (localStore.countEditions(sourceKey) > 0) {
                        continue
                    }
                    monthResp = feedClient.fetchConditional(monthRelPath)
                }

                val modifiedMonth = monthResp as ConditionalHttpResponse.Modified
                val monthArchive = json.decodeFromString(
                    MonthArchiveDto.serializer(),
                    modifiedMonth.bodyText
                )
                if (monthArchive.schemaVersion != 1) {
                    throw DataIntegrityException("不支持的月度归档协议版本: ${monthArchive.schemaVersion}")
                }

                cacheMetas.add(
                    HttpCacheMetaEntity(
                        sourceKey = sourceKey,
                        resourceUrl = monthUrl,
                        etag = modifiedMonth.etag,
                        lastModified = modifiedMonth.lastModified,
                        updatedAtEpochMs = now
                    )
                )

                for (entry in monthArchive.editions) {
                    if (entry.editionId.isBlank() || entry.date.isBlank() || entry.editionPath.isBlank()) {
                        continue
                    }
                    stubs.add(
                        EditionEntity(
                            sourceKey = sourceKey,
                            editionId = entry.editionId,
                            date = entry.date,
                            timezone = "Asia/Shanghai",
                            generatedAt = entry.generatedAt,
                            headlinePreview = entry.headlinePreview,
                            dailyOverview = "",
                            articleCount = entry.articleCount,
                            contentSha256 = entry.contentSha256.trim().lowercase(Locale.ROOT),
                            editionPath = entry.editionPath,
                            cachedAtEpochMs = 0L,
                            isFullContentLoaded = false
                        )
                    )
                }
            }

            localStore.saveArchiveEntriesAtomically(stubs = stubs, cacheMetas = cacheMetas)
            Result.success(localStore.countEditions(sourceKey))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(toReadableMessage(t), t))
        }
    }

    override suspend fun loadOrFetchEdition(
        editionId: String,
        forceRefresh: Boolean
    ): SyncResult {
        return try {
            val hasValidLocal = localStore.hasValidFullEditionCache(sourceKey, editionId)
            if (!forceRefresh && hasValidLocal) {
                return SyncResult.UpToDate(editionId)
            }

            val existing = localStore.getEdition(sourceKey, editionId)
            val targetPath = existing?.editionPath?.takeIf { it.isNotBlank() }
                ?: defaultEditionPath(existing?.date ?: editionId)
            val expectedSha = existing?.contentSha256?.takeIf { it.isNotBlank() && !forceRefresh }

            fetchAndPersistEdition(
                relativePath = targetPath,
                canonicalEditionPath = targetPath,
                expectedEditionId = editionId,
                expectedSha256 = expectedSha,
                extraCacheMetas = emptyList()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val hasCache = localStore.hasValidFullEditionCache(sourceKey, editionId)
            SyncResult.Error(
                message = toReadableMessage(t),
                isNetworkError = isNetworkFailure(t),
                hasLocalCache = hasCache
            )
        }
    }

    override suspend fun markArticleRead(articleId: String) {
        if (articleId.isBlank()) return
        localStore.markArticleRead(articleId, clockMs())
    }

    override suspend fun toggleBookmark(articleId: String): Boolean {
        if (articleId.isBlank()) return false
        return localStore.toggleBookmark(articleId, clockMs())
    }

    private suspend fun fetchAndPersistEdition(
        relativePath: String,
        canonicalEditionPath: String,
        expectedEditionId: String?,
        expectedSha256: String?,
        extraCacheMetas: List<HttpCacheMetaEntity>
    ): SyncResult {
        val resourceUrl = feedClient.resolveUrl(relativePath).toString()
        val existingMeta = localStore.getHttpCacheMeta(sourceKey, resourceUrl)
        val cachedIdForResource = expectedEditionId ?: existingMeta?.editionId
        val canUseConditional =
            !cachedIdForResource.isNullOrBlank() &&
                localStore.hasValidFullEditionCache(sourceKey, cachedIdForResource)

        var resp = feedClient.fetchConditional(
            relativePath = relativePath,
            ifNoneMatch = if (canUseConditional) existingMeta?.etag else null,
            ifModifiedSince = if (canUseConditional) existingMeta?.lastModified else null
        )

        if (resp is ConditionalHttpResponse.NotModified) {
            if (!cachedIdForResource.isNullOrBlank() &&
                localStore.hasValidFullEditionCache(sourceKey, cachedIdForResource)
            ) {
                val now = clockMs()
                localStore.upsertHttpCacheMeta(
                    HttpCacheMetaEntity(
                        sourceKey = sourceKey,
                        resourceUrl = resourceUrl,
                        etag = resp.etag ?: existingMeta?.etag,
                        lastModified = resp.lastModified ?: existingMeta?.lastModified,
                        contentSha256 = existingMeta?.contentSha256,
                        editionId = cachedIdForResource,
                        updatedAtEpochMs = now
                    )
                )
                for (extra in extraCacheMetas) {
                    localStore.upsertHttpCacheMeta(extra)
                }
                return SyncResult.UpToDate(cachedIdForResource)
            }
            // 本地缓存不存在或无效，严禁采信 304，回退无条件请求
            resp = feedClient.fetchConditional(relativePath)
        }

        val modified = resp as ConditionalHttpResponse.Modified
        val actualSha256 = StaticFeedClient.sha256Hex(modified.rawBytes)
        if (!expectedSha256.isNullOrBlank() && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
            throw DataIntegrityException("日报内容 SHA-256 校验不匹配，已拒绝覆盖本地缓存。")
        }

        val editionDto = parseAndValidateEdition(modified.bodyText, expectedEditionId)
        val now = clockMs()
        val resolvedEditionPath = canonicalEditionPath.ifBlank { defaultEditionPath(editionDto.date) }

        val editionEntity = EditionEntity(
            sourceKey = sourceKey,
            editionId = editionDto.editionId,
            date = editionDto.date,
            timezone = editionDto.timezone,
            generatedAt = editionDto.generatedAt,
            headlinePreview = editionDto.headlinePreview,
            dailyOverview = editionDto.dailyOverview,
            articleCount = editionDto.articles.size,
            contentSha256 = actualSha256,
            editionPath = resolvedEditionPath,
            cachedAtEpochMs = now,
            isFullContentLoaded = true
        )

        val articleEntities = editionDto.articles.mapIndexed { index, art ->
            ArticleEntity(
                sourceKey = sourceKey,
                editionId = editionDto.editionId,
                articleId = art.id,
                position = index,
                category = art.category,
                relatedCategoriesJson = RoomLocalNewsStore.encodeStringList(art.relatedCategories),
                titleZh = art.titleZh,
                titleOriginal = art.titleOriginal,
                summaryZh = art.summaryZh,
                keyPointsJson = RoomLocalNewsStore.encodeStringList(art.keyPoints),
                aiInsight = art.aiInsight,
                sourceName = art.sourceName,
                sourceUrl = art.sourceUrl,
                publishedAt = art.publishedAt,
                importance = art.importance,
                tagsJson = RoomLocalNewsStore.encodeStringList(art.tags)
            )
        }

        val allMetas = buildList {
            addAll(extraCacheMetas)
            add(
                HttpCacheMetaEntity(
                    sourceKey = sourceKey,
                    resourceUrl = resourceUrl,
                    etag = modified.etag,
                    lastModified = modified.lastModified,
                    contentSha256 = actualSha256,
                    editionId = editionDto.editionId,
                    updatedAtEpochMs = now
                )
            )
        }

        localStore.saveFullEditionAtomically(
            edition = editionEntity,
            articles = articleEntities,
            cacheMetas = allMetas
        )
        return SyncResult.Updated(editionId = editionDto.editionId, fromNetwork = true)
    }

    private fun parseAndValidateManifest(rawJson: String): ManifestDto {
        val manifest = json.decodeFromString(ManifestDto.serializer(), rawJson)
        if (manifest.schemaVersion != 1) {
            throw DataIntegrityException("不支持的 manifest 协议版本: ${manifest.schemaVersion}")
        }
        if (manifest.latestEditionId.isBlank() || manifest.latestDate.isBlank()) {
            throw DataIntegrityException("manifest 缺少 latest_edition_id 或 latest_date")
        }
        return manifest
    }

    private fun parseAndValidateEdition(
        rawJson: String,
        expectedEditionId: String?
    ): EditionDto {
        val edition = json.decodeFromString(EditionDto.serializer(), rawJson)
        if (edition.schemaVersion != 1) {
            throw DataIntegrityException("不支持的日报协议版本: ${edition.schemaVersion}")
        }
        if (edition.editionId.isBlank() || edition.date.isBlank()) {
            throw DataIntegrityException("日报数据缺少 edition_id 或 date")
        }
        if (!expectedEditionId.isNullOrBlank() && edition.editionId != expectedEditionId) {
            throw DataIntegrityException(
                "日报期号不匹配（期望 $expectedEditionId，实际 ${edition.editionId}）"
            )
        }
        if (edition.articles.isEmpty()) {
            throw DataIntegrityException("日报文章列表为空，拒绝覆盖本地缓存。")
        }

        val seenIds = HashSet<String>(edition.articles.size)
        for (article in edition.articles) {
            if (article.id.isBlank() || !seenIds.add(article.id)) {
                throw DataIntegrityException("日报包含空或重复的文章 ID: ${article.id}")
            }
            if (article.titleZh.isBlank() && article.titleOriginal.isBlank()) {
                throw DataIntegrityException("文章缺少标题: ${article.id}")
            }
            if (article.summaryZh.isBlank() || article.sourceName.isBlank() || article.sourceUrl.isBlank()) {
                throw DataIntegrityException("文章核心事实字段不完整: ${article.id}")
            }
        }
        return edition
    }

    companion object {
        fun defaultEditionPath(date: String): String {
            val month = if (date.length >= 7) date.substring(0, 7) else date
            return "editions/$month/$date.json"
        }

        fun isNetworkFailure(throwable: Throwable): Boolean =
            throwable is IOException && throwable !is FeedHttpException

        fun toReadableMessage(throwable: Throwable): String = when (throwable) {
            is DataIntegrityException -> throwable.message
            is FeedHttpException -> "获取日报失败：服务端返回 HTTP ${throwable.statusCode}，请稍后重试。"
            is UnknownHostException -> "当前网络不可用，已切换为本地缓存阅读。"
            is SocketTimeoutException -> "连接数据源超时，请检查网络状况后重试。"
            is SerializationException -> "日报数据格式解析失败，已保留原有本地缓存。"
            is IOException -> "网络请求异常：${throwable.message ?: "连接中断"}，已保留原有本地缓存。"
            else -> "同步日报失败：${throwable.message ?: "未知错误"}"
        }
    }
}
