package io.github.achierwdd.dailypulse.data.remote

import io.github.achierwdd.dailypulse.data.model.EditionDto
import io.github.achierwdd.dailypulse.data.model.ManifestDto
import io.github.achierwdd.dailypulse.data.model.SchemaV1Json
import java.io.IOException
import java.security.MessageDigest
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

sealed interface ConditionalHttpResponse {
    val resourceUrl: String
    val etag: String?
    val lastModified: String?

    data class NotModified(
        override val resourceUrl: String,
        override val etag: String?,
        override val lastModified: String?
    ) : ConditionalHttpResponse

    data class Modified(
        override val resourceUrl: String,
        val rawBytes: ByteArray,
        override val etag: String?,
        override val lastModified: String?
    ) : ConditionalHttpResponse {
        val bodyText: String
            get() = rawBytes.toString(Charsets.UTF_8)
    }
}

class StaticFeedClient(
    baseUrl: String,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val json: Json = SchemaV1Json,
    private val maxRetries: Int = 2,
    private val initialBackoffMs: Long = 600L
) {
    private val normalizedBaseUrl: HttpUrl = normalizeBaseUrl(baseUrl)

    val sourceKey: String
        get() = normalizedBaseUrl.toString()

    suspend fun fetchManifest(): ManifestDto {
        val resp = fetchConditional("manifest.json") as ConditionalHttpResponse.Modified
        return json.decodeFromString(ManifestDto.serializer(), resp.bodyText)
    }

    suspend fun fetchEdition(relativePath: String = "latest.json"): EditionDto {
        val resp = fetchConditional(relativePath) as ConditionalHttpResponse.Modified
        return json.decodeFromString(EditionDto.serializer(), resp.bodyText)
    }

    suspend fun fetchConditional(
        relativePath: String,
        ifNoneMatch: String? = null,
        ifModifiedSince: String? = null
    ): ConditionalHttpResponse {
        val targetUrl = resolveUrl(relativePath)
        val requestBuilder = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .get()

        if (!ifNoneMatch.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", ifNoneMatch.trim())
        }
        if (!ifModifiedSince.isNullOrBlank()) {
            requestBuilder.header("If-Modified-Since", ifModifiedSince.trim())
        }

        val request = requestBuilder.build()

        var attempt = 0
        var lastException: IOException? = null

        while (attempt <= maxRetries) {
            try {
                return executeConditionalRequest(request, targetUrl.toString())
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

    fun resolveUrl(relativePath: String): HttpUrl {
        val clean = relativePath.trim().trimStart('/')
        require(clean.isNotEmpty() && !clean.contains("..")) {
            "非法相对数据路径: $relativePath"
        }
        return normalizedBaseUrl.resolve(clean)
            ?: throw IllegalArgumentException("无法解析数据地址: $relativePath")
    }

    private suspend fun executeConditionalRequest(
        request: Request,
        resourceUrl: String
    ): ConditionalHttpResponse = suspendCancellableCoroutine { continuation ->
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
                    val etag = resp.header("ETag")
                    val lastModified = resp.header("Last-Modified")

                    if (resp.code == 304) {
                        if (continuation.isActive) {
                            continuation.resume(
                                ConditionalHttpResponse.NotModified(
                                    resourceUrl = resourceUrl,
                                    etag = etag,
                                    lastModified = lastModified
                                )
                            )
                        }
                        return
                    }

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

                    val rawBytes = resp.body?.bytes()
                    if (rawBytes == null || rawBytes.isEmpty()) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(IOException("响应内容为空"))
                        }
                        return
                    }

                    if (continuation.isActive) {
                        continuation.resume(
                            ConditionalHttpResponse.Modified(
                                resourceUrl = resourceUrl,
                                rawBytes = rawBytes,
                                etag = etag,
                                lastModified = lastModified
                            )
                        )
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

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }

        private fun isRetryableStatus(code: Int): Boolean =
            code == 408 || code == 429 || code in 500..599
    }
}
