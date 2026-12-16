package me.rerere.search

import android.util.Log
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.search.SearchResult.SearchResultItem
import me.rerere.search.SearchService.Companion.httpClient
import me.rerere.search.SearchService.Companion.json
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.net.URLEncoder

private const val TAG = "SearXNGService"

object SearXNGService : SearchService<SearchServiceOptions.SearXNGOptions> {
    override val name: String = "SearXNG"

    @Composable
    override fun Description() {
        Text(stringResource(R.string.searxng_desc_1))
        Text(stringResource(R.string.searxng_desc_2))
    }

    override fun parameters(options: SearchServiceOptions.SearXNGOptions): InputSchema? =
        InputSchema.Obj(
            properties = buildJsonObject {
                put("query", buildJsonObject {
                    put("type", "string")
                    put("description", SEARCH_QUERY_DESCRIPTION)
                })
            },
            required = listOf("query")
        )

    override fun scrapingParameters(options: SearchServiceOptions.SearXNGOptions): InputSchema = InputSchema.Obj(buildJsonObject {
        put("url", buildJsonObject {
            put("type", "string")
            put("description", "Public HTTPS URL, no redirects. Static HTML or plain text.")
        })
    }, listOf("url"))

    override suspend fun search(
        params: JsonObject,
        commonOptions: SearchCommonOptions,
        serviceOptions: SearchServiceOptions.SearXNGOptions
    ): Result<SearchResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(serviceOptions.url.isNotBlank()) {
                "SearXNG URL cannot be empty"
            }

            val query = params["query"]?.jsonPrimitive?.content ?: error("query is required")

            // 构建查询URL
            val baseUrl = serviceOptions.url.trim().trimEnd('/').removeSuffix("/search")
            val endpoint = baseUrl.toHttpUrl()
            require(endpoint.query == null && endpoint.fragment == null) { "Use the SearXNG instance URL without query or fragment" }
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val url = "$baseUrl/search?q=$encodedQuery&format=json"
                .toHttpUrl()
                .newBuilder()
                .apply {
                    if (serviceOptions.engines.isNotBlank()) {
                        addQueryParameter("engines", serviceOptions.engines)
                    }
                    if (serviceOptions.language.isNotBlank()) {
                        addQueryParameter("language", serviceOptions.language)
                    }
                }
                .build()

            // 发送请求
            val request = Request.Builder()
                .url(url)
                .get()
                .apply {
                    // 添加HTTP Basic Auth支持
                    if (serviceOptions.username.isNotBlank() && serviceOptions.password.isNotBlank()) {
                        header("Authorization", Credentials.basic(serviceOptions.username, serviceOptions.password))
                    }
                }
                .build()

            require(url.username.isEmpty() && url.password.isEmpty())
            require(url.isHttps || url.host in setOf("localhost","127.0.0.1","::1"))

            val response = httpClient.newBuilder().followRedirects(false).build().newCall(request).await()
            if (response.isSuccessful) {
                val searchResponse = response.use {
                    require(it.body.contentType()?.subtype == "json") { "SearXNG requires JSON search enabled. Check access restrictions." }
                    require(!it.body.source().request(4194305)) { "Response exceeds 4 MiB" }
                    json.decodeFromString<SearXNGResponse>(it.body.string())
                }
                // 转换为标准格式，取前 N 个结果
                val items = searchResponse.results
                    .take(commonOptions.resultSize)
                    .map { result ->
                        SearchResultItem(
                            title = result.title,
                            url = result.url,
                            text = result.content.orEmpty(),
                            publishedDate = result.publishedDate,
                            engines = result.engines.ifEmpty { listOfNotNull(result.engine) }
                        )
                    }

                return@withContext Result.success(SearchResult(items = items))
            } else {
                response.close()
                if (response.code == 401) {
                    if (response.challenges().any { it.scheme.equals("Basic", true) }) error("SearXNG requires HTTP Basic credentials")
                    error("SearXNG requires unsupported authentication")
                }
                if (response.code == 403) error("SearXNG denied access. Check JSON format permissions")
                error("SearXNG request failed with status ${response.code}")
            }
        }
    }

    override suspend fun scrape(
        params: JsonObject,
        commonOptions: SearchCommonOptions,
        serviceOptions: SearchServiceOptions.SearXNGOptions
    ): Result<ScrapedResult> {
        return withContext(Dispatchers.IO) {
            try {
                Result.success(readPublicPage(requireNotNull(params["url"]?.jsonPrimitive?.content)))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(IllegalArgumentException("Public page unavailable or blocked"))
            }
        }
    }


    @Serializable
    data class SearXNGResponse(
        @SerialName("results")
        val results: List<SearXNGResult>,
    )

    @Serializable
    data class SearXNGResult(
        @SerialName("url")
        val url: String,
        @SerialName("title")
        val title: String,
        @SerialName("content")
        val content: String? = null,
        val publishedDate: String? = null,
        val engines: List<String> = emptyList(),
        val engine: String? = null,
    )
}
