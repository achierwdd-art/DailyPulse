package io.github.achierwdd.dailypulse

import io.github.achierwdd.dailypulse.data.remote.StaticFeedClient
import io.github.achierwdd.dailypulse.data.repository.NewsRepository
import io.github.achierwdd.dailypulse.data.repository.SyncResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3BUnitTests {

    private fun buildEditionJson(
        editionId: String,
        title: String,
        articleId: String = "art_$editionId"
    ): String = """
        {
          "schema_version": 1,
          "edition_id": "$editionId",
          "date": "$editionId",
          "timezone": "Asia/Shanghai",
          "generated_at": "${editionId}T00:00:00Z",
          "headline_preview": "速览 $editionId",
          "daily_overview": "总览 $editionId",
          "articles": [
            {
              "id": "$articleId",
              "category": "ai",
              "title_zh": "$title",
              "title_original": "Original $title",
              "summary_zh": "客观事实摘要 $title",
              "source_name": "TechSource",
              "source_url": "https://example.com/$articleId",
              "published_at": "${editionId}T00:00:00Z"
            }
          ]
        }
    """.trimIndent()

    private fun buildManifestJson(editionId: String, sha256: String): String = """
        {
          "schema_version": 1,
          "updated_at": "${editionId}T00:00:00Z",
          "latest_edition_id": "$editionId",
          "latest_date": "$editionId",
          "latest_path": "latest.json",
          "latest_edition_path": "editions/${editionId.substring(0, 7)}/$editionId.json",
          "content_sha256": "$sha256"
        }
    """.trimIndent()

    @Test
    fun `uses ETag 304 only when local cache is valid and falls back to unconditional request when cache missing`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val editionBody = buildEditionJson("2026-12-05", "首期新闻")
            val sha = StaticFeedClient.sha256Hex(editionBody.toByteArray(Charsets.UTF_8))
            val manifestBody = buildManifestJson("2026-12-05", sha)

            val store = InMemoryLocalNewsStore()
            val client = StaticFeedClient(
                baseUrl = server.url("/DailyPulse/v1/").toString(),
                maxRetries = 0,
                initialBackoffMs = 1L
            )
            val repo = NewsRepository(client, store)

            // 1. 首次无本地缓存：不发送 If-None-Match，获取 200 并持久化
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .addHeader("ETag", "\"etag-m-1\"")
                    .setBody(manifestBody)
            )
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .addHeader("ETag", "\"etag-l-1\"")
                    .setBody(editionBody)
            )
            val firstSync = repo.syncLatestEdition()
            assertTrue(firstSync is SyncResult.Updated)

            val req1 = server.takeRequest()
            val req2 = server.takeRequest()
            assertNull(req1.getHeader("If-None-Match"))
            assertNull(req2.getHeader("If-None-Match"))

            // 2. 二次请求（本地缓存有效）：携带 If-None-Match，收到 304 直接命中，不再请求 latest.json
            server.enqueue(
                MockResponse().setResponseCode(304)
                    .addHeader("ETag", "\"etag-m-1\"")
            )
            val secondSync = repo.syncLatestEdition()
            assertEquals(SyncResult.UpToDate("2026-12-05"), secondSync)

            val req3 = server.takeRequest()
            assertEquals("\"etag-m-1\"", req3.getHeader("If-None-Match"))
            assertEquals(3, server.requestCount)

            // 3. 模拟本地缓存内容丢失（但 http_cache_meta 仍有旧 ETag）：不得携带 If-None-Match / 不采信 304
            store.clearEditionsAndArticlesOnly()
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .addHeader("ETag", "\"etag-m-1\"")
                    .setBody(manifestBody)
            )
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .addHeader("ETag", "\"etag-l-1\"")
                    .setBody(editionBody)
            )

            val thirdSync = repo.syncLatestEdition()
            assertTrue(thirdSync is SyncResult.Updated)
            val req4 = server.takeRequest()
            val req5 = server.takeRequest()
            assertNull("本地缓存缺失时必须发起无条件请求", req4.getHeader("If-None-Match"))
            assertNull("本地缓存缺失时必须发起无条件请求", req5.getHeader("If-None-Match"))
            assertEquals(1, repo.observeArticles("2026-12-05").first().size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `isolates HTTP cache metadata by sourceKey and full resourceUrl`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val sharedStore = InMemoryLocalNewsStore()
            val editionA = buildEditionJson("2026-12-05", "源A新闻", "art_a")
            val shaA = StaticFeedClient.sha256Hex(editionA.toByteArray(Charsets.UTF_8))
            val editionB = buildEditionJson("2026-12-05", "源B新闻", "art_b")
            val shaB = StaticFeedClient.sha256Hex(editionB.toByteArray(Charsets.UTF_8))

            val repoA = NewsRepository(
                StaticFeedClient(server.url("/sourceA/v1/").toString(), maxRetries = 0, initialBackoffMs = 1L),
                sharedStore
            )
            val repoB = NewsRepository(
                StaticFeedClient(server.url("/sourceB/v1/").toString(), maxRetries = 0, initialBackoffMs = 1L),
                sharedStore
            )

            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-a\"").setBody(buildManifestJson("2026-12-05", shaA)))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-la\"").setBody(editionA))
            assertTrue(repoA.syncLatestEdition() is SyncResult.Updated)

            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-b\"").setBody(buildManifestJson("2026-12-05", shaB)))
            server.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"etag-lb\"").setBody(editionB))
            assertTrue(repoB.syncLatestEdition() is SyncResult.Updated)

            // 验证两源的缓存元数据独立存储
            val metaA = sharedStore.getHttpCacheMeta(repoA.sourceKey, server.url("/sourceA/v1/manifest.json").toString())
            val metaB = sharedStore.getHttpCacheMeta(repoB.sourceKey, server.url("/sourceB/v1/manifest.json").toString())
            assertEquals("\"etag-a\"", metaA?.etag)
            assertEquals("\"etag-b\"", metaB?.etag)

            // 验证两源文章互不覆盖
            assertEquals("源A新闻", repoA.observeArticles("2026-12-05").first().first().titleZh)
            assertEquals("源B新闻", repoB.observeArticles("2026-12-05").first().first().titleZh)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `rejects corrupted JSON or mismatched sha256 without clearing existing cache`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val validBody = buildEditionJson("2026-12-05", "正常缓存文章")
            val validSha = StaticFeedClient.sha256Hex(validBody.toByteArray(Charsets.UTF_8))

            val store = InMemoryLocalNewsStore()
            val repo = NewsRepository(
                StaticFeedClient(server.url("/v1/").toString(), maxRetries = 0, initialBackoffMs = 1L),
                store
            )

            server.enqueue(MockResponse().setResponseCode(200).setBody(buildManifestJson("2026-12-05", validSha)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(validBody))
            assertTrue(repo.syncLatestEdition() is SyncResult.Updated)

            // 1. manifest sha256 与实际正文不匹配：必须拒绝并保留原缓存
            server.enqueue(MockResponse().setResponseCode(200).setBody(buildManifestJson("2026-12-05", "deadbeef0000")))
            server.enqueue(MockResponse().setResponseCode(200).setBody(buildEditionJson("2026-12-05", "篡改正文")))
            val shaMismatch = repo.syncLatestEdition()
            assertTrue(shaMismatch is SyncResult.Error)
            assertTrue((shaMismatch as SyncResult.Error).hasLocalCache)
            assertEquals("正常缓存文章", repo.observeArticles("2026-12-05").first().first().titleZh)

            // 2. 服务端返回损坏 JSON：必须保留原缓存
            server.enqueue(MockResponse().setResponseCode(200).setBody("{invalid_json"))
            val brokenJson = repo.syncLatestEdition()
            assertTrue(brokenJson is SyncResult.Error)
            assertEquals("正常缓存文章", repo.observeArticles("2026-12-05").first().first().titleZh)

            // 3. 数据库写入事务失败：必须保留原缓存
            val newBody = buildEditionJson("2026-12-05", "新版本文章")
            val newSha = StaticFeedClient.sha256Hex(newBody.toByteArray(Charsets.UTF_8))
            store.failOnNextSaveEdition = true
            server.enqueue(MockResponse().setResponseCode(200).setBody(buildManifestJson("2026-12-05", newSha)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(newBody))
            val txError = repo.syncLatestEdition()
            assertTrue(txError is SyncResult.Error)
            assertEquals("正常缓存文章", repo.observeArticles("2026-12-05").first().first().titleZh)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `preserves bookmarks and read state across repeated syncs and supports archive switching`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = InMemoryLocalNewsStore()
            var now = 1_700_000_000_000L
            val repo = NewsRepository(
                StaticFeedClient(server.url("/v1/").toString(), maxRetries = 0, initialBackoffMs = 1L),
                store,
                clockMs = { now }
            )

            // 首次同步 2026-12-05
            val day5V1 = buildEditionJson("2026-12-05", "第5日初版", "shared_art_1")
            val sha5V1 = StaticFeedClient.sha256Hex(day5V1.toByteArray(Charsets.UTF_8))
            server.enqueue(MockResponse().setResponseCode(200).setBody(buildManifestJson("2026-12-05", sha5V1)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(day5V1))
            assertTrue(repo.syncLatestEdition() is SyncResult.Updated)

            // 用户收藏并已读
            assertTrue(repo.toggleBookmark("shared_art_1"))
            now += 1000L
            repo.markArticleRead("shared_art_1")

            // 云端修订 2026-12-05 重新入库：不得覆盖收藏与已读
            val day5V2 = buildEditionJson("2026-12-05", "第5日修订版", "shared_art_1")
            val sha5V2 = StaticFeedClient.sha256Hex(day5V2.toByteArray(Charsets.UTF_8))
            server.enqueue(MockResponse().setResponseCode(200).setBody(buildManifestJson("2026-12-05", sha5V2)))
            server.enqueue(MockResponse().setResponseCode(200).setBody(day5V2))
            assertTrue(repo.syncLatestEdition() is SyncResult.Updated)

            val updatedArticle = repo.observeArticles("2026-12-05").first().first()
            assertEquals("第5日修订版", updatedArticle.titleZh)
            assertTrue(updatedArticle.isBookmarked)
            assertTrue(updatedArticle.isRead)
            assertEquals(1_700_000_000_000L, updatedArticle.bookmarkedAtEpochMs)

            // 同步历史归档 months.json + 2026-12.json 并按需下载 2026-12-04
            val day4Body = buildEditionJson("2026-12-04", "第4日历史新闻", "art_day4")
            val sha4 = StaticFeedClient.sha256Hex(day4Body.toByteArray(Charsets.UTF_8))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"schema_version": 1, "months": ["2026-12"]}"""
                )
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "schema_version": 1,
                      "month": "2026-12",
                      "editions": [
                        {
                          "edition_id": "2026-12-05",
                          "date": "2026-12-05",
                          "article_count": 1,
                          "headline_preview": "速览 2026-12-05",
                          "edition_path": "editions/2026-12/2026-12-05.json",
                          "content_sha256": "$sha5V2"
                        },
                        {
                          "edition_id": "2026-12-04",
                          "date": "2026-12-04",
                          "article_count": 1,
                          "headline_preview": "速览 2026-12-04",
                          "edition_path": "editions/2026-12/2026-12-04.json",
                          "content_sha256": "$sha4"
                        }
                      ]
                    }
                    """.trimIndent()
                )
            )
            val archiveCount = repo.syncArchiveIndex().getOrThrow()
            assertEquals(2, archiveCount)

            val editionsBeforeFetch = repo.observeEditions().first()
            assertTrue(editionsBeforeFetch.first { it.editionId == "2026-12-05" }.isFullContentLoaded)
            assertFalse(editionsBeforeFetch.first { it.editionId == "2026-12-04" }.isFullContentLoaded)

            // 按需下载 2026-12-04
            server.enqueue(MockResponse().setResponseCode(200).setBody(day4Body))
            val loadDay4 = repo.loadOrFetchEdition("2026-12-04")
            assertTrue(loadDay4 is SyncResult.Updated)
            assertEquals("第4日历史新闻", repo.observeArticles("2026-12-04").first().first().titleZh)

            // 切回 2026-12-05 应直接命中本地缓存不发网络请求
            val reqCountBeforeSwitch = server.requestCount
            val switchBack = repo.loadOrFetchEdition("2026-12-05")
            assertEquals(SyncResult.UpToDate("2026-12-05"), switchBack)
            assertEquals(reqCountBeforeSwitch, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
