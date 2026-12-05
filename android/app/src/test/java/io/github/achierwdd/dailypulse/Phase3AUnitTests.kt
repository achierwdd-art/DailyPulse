package io.github.achierwdd.dailypulse

import io.github.achierwdd.dailypulse.data.model.CategoryLabels
import io.github.achierwdd.dailypulse.data.model.EditionDto
import io.github.achierwdd.dailypulse.data.model.ManifestDto
import io.github.achierwdd.dailypulse.data.model.SchemaV1Json
import io.github.achierwdd.dailypulse.data.remote.FeedHttpException
import io.github.achierwdd.dailypulse.data.remote.StaticFeedClient
import io.github.achierwdd.dailypulse.data.repository.NewsRepository
import io.github.achierwdd.dailypulse.data.repository.SyncResult
import io.github.achierwdd.dailypulse.ui.feed.FeedViewModel
import io.github.achierwdd.dailypulse.ui.feed.ThemeMode
import io.github.achierwdd.dailypulse.ui.util.TimeFormatter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Phase3AUnitTests {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun resolveSampleDataDir(): File {
        val candidates = listOf(
            File("../../sample-data/v1"),
            File("../sample-data/v1"),
            File("sample-data/v1")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("未找到 sample-data/v1 目录，当前工作目录: ${File(".").absolutePath}")
    }

    @Test
    fun `deserializes real sample-data manifest and latest json with Schema v1 contract`() {
        val sampleV1Dir = resolveSampleDataDir()
        val manifestRaw = File(sampleV1Dir, "manifest.json").readText(Charsets.UTF_8)
        val latestRaw = File(sampleV1Dir, "latest.json").readText(Charsets.UTF_8)

        val manifest = SchemaV1Json.decodeFromString(ManifestDto.serializer(), manifestRaw)
        assertEquals(1, manifest.schemaVersion)
        assertTrue(manifest.latestDate.isNotBlank())
        assertEquals("latest.json", manifest.latestPath)

        val edition = SchemaV1Json.decodeFromString(EditionDto.serializer(), latestRaw)
        assertEquals(1, edition.schemaVersion)
        assertEquals(manifest.latestEditionId, edition.editionId)
        assertTrue(edition.headlinePreview.isNotBlank())
        assertTrue(edition.dailyOverview.isNotBlank())
        assertTrue("应包含至少 15 条精选文章", edition.articles.size >= 15)

        val first = edition.articles.first()
        assertTrue(first.id.isNotBlank())
        assertTrue(first.titleZh.isNotBlank())
        assertTrue(first.summaryZh.isNotBlank())
        assertTrue(first.sourceName.isNotBlank())
        assertTrue(first.sourceUrl.startsWith("http"))
    }

    @Test
    fun `ignores unknown future JSON fields safely`() {
        val futureManifestJson = """
            {
              "schema_version": 1,
              "latest_edition_id": "2026-12-05",
              "latest_date": "2026-12-05",
              "latest_path": "latest.json",
              "future_experimental_field": {"nested": true},
              "extra_array": [1, 2, 3]
            }
        """.trimIndent()

        val manifest = SchemaV1Json.decodeFromString(ManifestDto.serializer(), futureManifestJson)
        assertEquals("2026-12-05", manifest.latestEditionId)
        assertEquals("latest.json", manifest.latestPath)
    }

    @Test
    fun `StaticFeedClient fetches manifest and latest edition and retries transient 503`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val latestBody = """
                {
                  "schema_version": 1,
                  "edition_id": "2026-12-05",
                  "date": "2026-12-05",
                  "generated_at": "2026-12-04T22:48:13Z",
                  "headline_preview": "测试速览",
                  "daily_overview": "测试总览",
                  "articles": [
                    {
                      "id": "abc1234567890def",
                      "category": "ai",
                      "title_zh": "测试新闻标题",
                      "title_original": "Test Original Title",
                      "summary_zh": "测试客观事实摘要",
                      "source_name": "Ars Technica",
                      "source_url": "https://example.com/news/1",
                      "published_at": "2026-12-04T20:00:00Z"
                    }
                  ]
                }
            """.trimIndent()
            val sha = StaticFeedClient.sha256Hex(latestBody.toByteArray(Charsets.UTF_8))

            server.enqueue(MockResponse().setResponseCode(503).setBody("Temporary Overload"))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "schema_version": 1,
                      "latest_edition_id": "2026-12-05",
                      "latest_date": "2026-12-05",
                      "latest_path": "latest.json",
                      "content_sha256": "$sha"
                    }
                    """.trimIndent()
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(latestBody))

            val client = StaticFeedClient(
                baseUrl = server.url("/DailyPulse/v1").toString(),
                maxRetries = 2,
                initialBackoffMs = 10L
            )
            val store = InMemoryLocalNewsStore()
            val repo = NewsRepository(client, store)
            val result = repo.syncLatestEdition()

            assertTrue(result is SyncResult.Updated)
            val articles = repo.observeArticles("2026-12-05").first()
            assertEquals(1, articles.size)
            assertEquals("测试新闻标题", articles.first().titleZh)
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `StaticFeedClient fails fast on 404 without unnecessary retries and blocks path traversal`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(404).setBody("Not Found"))
            val client = StaticFeedClient(
                baseUrl = server.url("/DailyPulse/v1/").toString(),
                maxRetries = 2,
                initialBackoffMs = 10L
            )

            var caught: Throwable? = null
            try {
                client.fetchManifest()
            } catch (t: Throwable) {
                caught = t
            }
            assertTrue(caught is FeedHttpException)
            assertEquals(404, (caught as FeedHttpException).statusCode)
            assertEquals(1, server.requestCount)

            var traversalRejected = false
            try {
                client.resolveUrl("../secrets.json")
            } catch (_: IllegalArgumentException) {
                traversalRejected = true
            }
            assertTrue("必须拒绝包含 .. 的路径穿越请求", traversalRejected)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `FeedViewModel handles error recovery preserves cached content and cycles theme`() = runTest(testDispatcher) {
        val sampleEdition = io.github.achierwdd.dailypulse.data.local.CachedEdition(
            sourceKey = "https://example.com/v1/",
            editionId = "2026-12-05",
            date = "2026-12-05",
            timezone = "Asia/Shanghai",
            generatedAt = "2026-12-04T22:48:13Z",
            headlinePreview = "今日测试速览",
            dailyOverview = "今日测试总览内容",
            articleCount = 1,
            contentSha256 = "sha1",
            editionPath = "editions/2026-12/2026-12-05.json",
            cachedAtEpochMs = 1_000L,
            isFullContentLoaded = true
        )
        val sampleArticle = io.github.achierwdd.dailypulse.data.local.CachedArticle(
            sourceKey = "https://example.com/v1/",
            editionId = "2026-12-05",
            articleId = "art_001",
            position = 0,
            category = "ai",
            relatedCategories = emptyList(),
            titleZh = "测试新闻",
            titleOriginal = "Test News",
            summaryZh = "测试摘要",
            keyPoints = emptyList(),
            aiInsight = "",
            sourceName = "TestSource",
            sourceUrl = "https://example.com/1",
            publishedAt = "2026-12-04T20:00:00Z",
            importance = 5,
            tags = emptyList(),
            isRead = false,
            readAtEpochMs = null,
            isBookmarked = false,
            bookmarkedAtEpochMs = null
        )

        val editionsFlow = kotlinx.coroutines.flow.MutableStateFlow<List<io.github.achierwdd.dailypulse.data.local.CachedEdition>>(emptyList())
        val articlesFlow = kotlinx.coroutines.flow.MutableStateFlow<List<io.github.achierwdd.dailypulse.data.local.CachedArticle>>(emptyList())
        var shouldFail = true

        val fakeRepo = object : io.github.achierwdd.dailypulse.data.repository.NewsDataSource {
            override val sourceKey: String = "https://example.com/v1/"
            override fun observeEditions() = editionsFlow
            override fun observeEdition(editionId: String) = kotlinx.coroutines.flow.flowOf(
                editionsFlow.value.firstOrNull { it.editionId == editionId }
            )
            override fun observeArticles(editionId: String) = articlesFlow
            override fun observeBookmarkedArticles() = kotlinx.coroutines.flow.flowOf(emptyList<io.github.achierwdd.dailypulse.data.local.CachedArticle>())
            override fun observeBookmarkedCount() = kotlinx.coroutines.flow.flowOf(0)
            override suspend fun getLatestCachedEditionId(): String? = editionsFlow.value.firstOrNull()?.editionId
            override suspend fun syncLatestEdition(): SyncResult {
                return if (shouldFail) {
                    SyncResult.Error("模拟网络断开", isNetworkError = true, hasLocalCache = editionsFlow.value.isNotEmpty())
                } else {
                    editionsFlow.value = listOf(sampleEdition)
                    articlesFlow.value = listOf(sampleArticle)
                    SyncResult.Updated("2026-12-05")
                }
            }
            override suspend fun syncArchiveIndex(maxMonths: Int) = Result.success(editionsFlow.value.size)
            override suspend fun loadOrFetchEdition(editionId: String, forceRefresh: Boolean) = syncLatestEdition()
            override suspend fun markArticleRead(articleId: String) {}
            override suspend fun toggleBookmark(articleId: String) = true
        }

        val viewModel = FeedViewModel(fakeRepo)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isInitialLoading)
        assertNull(viewModel.uiState.value.currentEdition)
        assertTrue(viewModel.uiState.value.isOfflineMode)
        assertEquals("模拟网络断开", viewModel.uiState.value.errorMessage)

        // 网络恢复后刷新成功
        shouldFail = false
        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("2026-12-05", viewModel.uiState.value.currentEdition?.editionId)
        assertEquals(1, viewModel.uiState.value.articles.size)
        assertFalse(viewModel.uiState.value.isOfflineMode)
        assertNull(viewModel.uiState.value.errorMessage)

        // 再次刷新遇错时必须保留已有本地缓存并标记离线模式
        shouldFail = true
        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("2026-12-05", viewModel.uiState.value.currentEdition?.editionId)
        assertEquals(1, viewModel.uiState.value.articles.size)
        assertTrue(viewModel.uiState.value.isOfflineMode)
        assertEquals("模拟网络断开", viewModel.uiState.value.errorMessage)

        // 主题循环切换
        assertEquals(ThemeMode.SYSTEM, viewModel.uiState.value.themeMode)
        viewModel.cycleThemeMode()
        advanceUntilIdle()
        assertEquals(ThemeMode.LIGHT, viewModel.uiState.value.themeMode)
        viewModel.cycleThemeMode()
        advanceUntilIdle()
        assertEquals(ThemeMode.DARK, viewModel.uiState.value.themeMode)
        viewModel.cycleThemeMode()
        advanceUntilIdle()
        assertEquals(ThemeMode.SYSTEM, viewModel.uiState.value.themeMode)
    }

    @Test
    fun `formats UTC timestamps and maps category labels accurately`() {
        assertEquals("12-05 06:48", TimeFormatter.formatUtcIso("2026-12-04T22:48:13Z"))
        assertEquals("人工智能", CategoryLabels.displayName("ai"))
        assertEquals("半导体", CategoryLabels.displayName("semiconductor"))
    }
}
