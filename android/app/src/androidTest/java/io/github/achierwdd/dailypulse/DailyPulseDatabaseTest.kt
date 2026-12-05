package io.github.achierwdd.dailypulse

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.achierwdd.dailypulse.data.local.DailyPulseDatabase
import io.github.achierwdd.dailypulse.data.local.RoomLocalNewsStore
import io.github.achierwdd.dailypulse.data.local.entity.ArticleEntity
import io.github.achierwdd.dailypulse.data.local.entity.EditionEntity
import io.github.achierwdd.dailypulse.data.local.entity.HttpCacheMetaEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DailyPulseDatabaseTest {

    private lateinit var db: DailyPulseDatabase
    private lateinit var store: RoomLocalNewsStore

    private val sourceKey = "https://achierwdd-art.github.io/DailyPulse/v1/"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            DailyPulseDatabase::class.java
        ).allowMainThreadQueries().build()
        store = RoomLocalNewsStore(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sampleEdition(
        editionId: String,
        overview: String = "总览 $editionId",
        isFull: Boolean = true
    ) = EditionEntity(
        sourceKey = sourceKey,
        editionId = editionId,
        date = editionId,
        timezone = "Asia/Shanghai",
        generatedAt = "${editionId}T00:00:00Z",
        headlinePreview = "速览 $editionId",
        dailyOverview = overview,
        articleCount = 1,
        contentSha256 = "sha_$editionId",
        editionPath = "editions/${editionId.substring(0, 7)}/$editionId.json",
        cachedAtEpochMs = 1_000L,
        isFullContentLoaded = isFull
    )

    private fun sampleArticle(
        editionId: String,
        articleId: String,
        title: String,
        position: Int = 0
    ) = ArticleEntity(
        sourceKey = sourceKey,
        editionId = editionId,
        articleId = articleId,
        position = position,
        category = "ai",
        relatedCategoriesJson = "[\"computing\"]",
        titleZh = title,
        titleOriginal = "Orig $title",
        summaryZh = "客观摘要 $title",
        keyPointsJson = "[]",
        aiInsight = "",
        sourceName = "Source",
        sourceUrl = "https://example.com/$articleId",
        publishedAt = "${editionId}T00:00:00Z",
        importance = 5,
        tagsJson = "[\"AI\"]"
    )

    @Test
    fun transactionRollbackPreservesExistingEditionAndArticles() = runTest {
        store.saveFullEditionAtomically(
            edition = sampleEdition("2026-12-05", overview = "旧总览"),
            articles = listOf(sampleArticle("2026-12-05", "art_1", "旧标题")),
            cacheMetas = listOf(
                HttpCacheMetaEntity(
                    sourceKey = sourceKey,
                    resourceUrl = "${sourceKey}latest.json",
                    etag = "\"v1\"",
                    editionId = "2026-12-05",
                    updatedAtEpochMs = 1_000L
                )
            )
        )

        var rolledBack = false
        try {
            db.withTransaction {
                db.editionDao().upsertEdition(sampleEdition("2026-12-05", overview = "半写入新总览"))
                db.articleDao().deleteArticlesForEdition(sourceKey, "2026-12-05")
                error("模拟事务中途异常")
            }
        } catch (_: IllegalStateException) {
            rolledBack = true
        }

        assertTrue(rolledBack)
        assertEquals("旧总览", store.getEdition(sourceKey, "2026-12-05")?.dailyOverview)
        val articles = store.observeArticlesForEdition(sourceKey, "2026-12-05").first()
        assertEquals(1, articles.size)
        assertEquals("旧标题", articles.first().titleZh)
    }

    @Test
    fun repeatedSyncPreservesUserBookmarkAndReadStateInRealSqlite() = runTest {
        store.saveFullEditionAtomically(
            edition = sampleEdition("2026-12-05"),
            articles = listOf(sampleArticle("2026-12-05", "art_keep", "初版标题")),
            cacheMetas = emptyList()
        )

        assertTrue(store.toggleBookmark("art_keep", 1_700_000_111_000L))
        store.markArticleRead("art_keep", 1_700_000_222_000L)

        // 模拟云端刷新重建该期文章表
        store.saveFullEditionAtomically(
            edition = sampleEdition("2026-12-05", overview = "更新后总览"),
            articles = listOf(sampleArticle("2026-12-05", "art_keep", "修订后标题")),
            cacheMetas = emptyList()
        )

        val rows = store.observeArticlesForEdition(sourceKey, "2026-12-05").first()
        assertEquals(1, rows.size)
        val item = rows.first()
        assertEquals("修订后标题", item.titleZh)
        assertTrue(item.isBookmarked)
        assertEquals(1_700_000_111_000L, item.bookmarkedAtEpochMs)
        assertTrue(item.isRead)
        assertEquals(1_700_000_222_000L, item.readAtEpochMs)
    }

    @Test
    fun multiEditionCoexistenceAndArchiveStubDoesNotDowngradeFullEdition() = runTest {
        store.saveFullEditionAtomically(
            edition = sampleEdition("2026-12-05"),
            articles = listOf(sampleArticle("2026-12-05", "art_shared", "12月5日标题")),
            cacheMetas = emptyList()
        )
        store.saveFullEditionAtomically(
            edition = sampleEdition("2026-12-04"),
            articles = listOf(
                sampleArticle("2026-12-04", "art_shared", "12月4日同ID文章", position = 0),
                sampleArticle("2026-12-04", "art_day4_only", "12月4日独有文章", position = 1)
            ),
            cacheMetas = emptyList()
        )

        // 插入月度归档占位记录：已完整缓存的 2026-12-05 不应被降级，未下载的 2026-12-03 应作为占位入库
        store.saveArchiveEntriesAtomically(
            stubs = listOf(
                sampleEdition("2026-12-05", overview = "", isFull = false),
                sampleEdition("2026-12-03", overview = "", isFull = false)
            ),
            cacheMetas = emptyList()
        )

        val editions = store.observeEditions(sourceKey).first()
        assertEquals(listOf("2026-12-05", "2026-12-04", "2026-12-03"), editions.map { it.editionId })
        assertTrue(editions.first { it.editionId == "2026-12-05" }.isFullContentLoaded)
        assertTrue(editions.first { it.editionId == "2026-12-04" }.isFullContentLoaded)
        assertFalse(editions.first { it.editionId == "2026-12-03" }.isFullContentLoaded)

        // 收藏跨期重复文章 ID，验证跨期收藏去重且仅展示最新一期版本
        store.toggleBookmark("art_shared", 2_000L)
        store.toggleBookmark("art_day4_only", 3_000L)
        val bookmarked = store.observeBookmarkedArticles(sourceKey).first()
        assertEquals(listOf("art_day4_only", "art_shared"), bookmarked.map { it.articleId })
        assertEquals("2026-12-05", bookmarked.first { it.articleId == "art_shared" }.editionId)
    }
}
