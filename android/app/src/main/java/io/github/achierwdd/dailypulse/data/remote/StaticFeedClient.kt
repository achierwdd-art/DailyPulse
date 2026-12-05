package io.github.achierwdd.dailypulse.data.remote

import io.github.achierwdd.dailypulse.data.model.EditionDto
import io.github.achierwdd.dailypulse.data.model.ManifestDto
import io.github.achierwdd.dailypulse.data.model.SchemaV1Json
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class FeedHttpException(
    val statusCode: Int,
    override val message: String
) : IOException(message)

class StaticFeedClient(
    baseUrl: String,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val json: Json = SchemaV1Json,
    private val maxRetries: Int = 2,
    private val initialBackoffMs: Long = 600L
) {
    private val normalizedBaseUrl: HttpUrl = normalizeBaseUrl(baseUrl)

    suspend fun fetchManifest(): ManifestDto {
        val raw = getJsonString("manifest.json")
        return json.decodeFromString(ManifestDto.serializer(), raw)
    }

    suspend fun fetchEdition(relativePath: String = "latest.json"): EditionDto {
        val raw = getJsonString(relativePath)
        return json.decodeFromString(EditionDto.serializer(), raw)
    }

    internal fun resolveUrl(relativePath: String): HttpUrl {
        val clean = relativePath.trim().trimStart('/')
        require(clean.isNotEmpty() && !clean.contains("..")) {
            "非法相对数据路径: $relativePath"
        }
        return normalizedBaseUrl.resolve(clean)
            ?: throw IllegalArgumentException("无法解析数据地址: $relativePath")
    }

    private suspend fun getJsonString(relativePath: String): String {
        val targetUrl = resolveUrl(relativePath)
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .get()
            .build()

        var attempt = 0
        var lastException: IOException? = null

        while (attempt <= maxRetries) {
            try {
                return executeStringRequest(request)
            } catch (e: FeedHttpException) {
                if (!isRetryableStatus(e.statusCode) || attempt >= maxRetries) {
                    throw e
                }
                lastException = e
            } catch (e: SerializationException) {
                throw e
            } catch (e: IOException) {
                if (attempt >= maxRetries) {
                    throw e
                }
                lastException = e
            }

            val backoff = initialBackoffMs * (1L shl attempt)
            attempt++
            delay(backoff)
        }

        throw lastException ?: IOException("请求失败: $targetUrl")
    }

    private suspend fun executeStringRequest(request: Request): String =
        suspendCancellableCoroutine { continuation ->
            val call = okHttpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (!resp.isSuccessful) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(
                                    FeedHttpException(
                                        statusCode = resp.code,
                                        message = "服务器返回异常状态（HTTP ${resp.code}）"
                                    )
                                )
                            }
                            return
                        }
                        val bodyText = resp.body?.string()
                        if (bodyText.isNullOrBlank()) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(IOException("响应内容为空"))
                            }
                            return
                        }
                        if (continuation.isActive) {
                            continuation.resume(bodyText)
                        }
                    }
                }
            })
        }

    companion object {
        fun defaultOkHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .build()

        fun normalizeBaseUrl(rawBaseUrl: String): HttpUrl {
            val trimmed = rawBaseUrl.trim()
            val withSlash = if (trimmed.endsWith("/")) trimmed else "$trimmed/"
            val parsed = withSlash.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("无效的数据源地址: $rawBaseUrl")
            require(parsed.scheme == "https" || parsed.scheme == "http") {
                "不支持的协议类型: ${parsed.scheme}"
            }
            return parsed
        }

        private fun isRetryableStatus(code: Int): Boolean =
            code == 408 || code == 429 || code in 500..599
    }
}
