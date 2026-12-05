package io.github.achierwdd.dailypulse.data.repository

import io.github.achierwdd.dailypulse.data.model.EditionDto
import io.github.achierwdd.dailypulse.data.remote.FeedHttpException
import io.github.achierwdd.dailypulse.data.remote.StaticFeedClient
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException

interface NewsDataSource {
    suspend fun loadLatestEdition(): Result<EditionDto>
}

class NewsRepository(
    private val feedClient: StaticFeedClient
) : NewsDataSource {

    override suspend fun loadLatestEdition(): Result<EditionDto> {
        return try {
            val manifest = feedClient.fetchManifest()
            val targetPath = manifest.latestPath.ifBlank { "latest.json" }
            val edition = feedClient.fetchEdition(targetPath)
            Result.success(edition)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException(toReadableMessage(t), t)
            )
        }
    }

    companion object {
        fun toReadableMessage(throwable: Throwable): String = when (throwable) {
            is FeedHttpException -> "获取日报失败：服务端返回 HTTP ${throwable.statusCode}，请稍后重试。"
            is UnknownHostException -> "无法连接数据源服务器，请检查当前网络连接后重试。"
            is SocketTimeoutException -> "连接数据源超时，请检查网络状况后下拉或点击刷新重试。"
            is SerializationException -> "日报数据格式解析失败，请稍后重试。"
            is IOException -> "网络请求异常：${throwable.message ?: "连接中断"}，请重试。"
            else -> "加载日报失败：${throwable.message ?: "未知错误"}"
        }
    }
}
