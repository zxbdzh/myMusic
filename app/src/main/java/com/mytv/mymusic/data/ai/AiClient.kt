package com.mytv.mymusic.data.ai

import com.mytv.mymusic.data.native.NativeHttp
import com.mytv.mymusic.data.native.NativeResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException

/**
 * OpenAI-compatible chat completions 客户端。只做一次单曲推荐；失败直接抛出，
 * 由界面显示原因，不自动加歌单、不批量跑。
 */
class AiClient(
    private val tavilyEndpoint: String = "https://api.tavily.com/search",
    private val anySearchEndpoint: String = "https://api.anysearch.com/v1/search",
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun suggest(
        settings: AiSettings,
        song: AiSong,
        candidates: List<AiCandidate>,
    ): AiSuggestion {
        if (!settings.enabled) throw AiSuggestionException("AI 推荐未开启")
        if (!settings.configured) throw AiSuggestionException("请先在设置中填写 AI 地址和模型")
        if (candidates.isEmpty()) return AiSuggestion("", 0.0, "")

        val content = complete(settings, messages(settings, song, candidates), nativeWeb(settings))
        return AiPrompt.parse(content, candidates)
    }

    /** 收藏自动分类：只让模型从固定曲风里选一个，避免自由文本把歌单越分越碎。 */
    suspend fun classifyGenre(settings: AiSettings, song: AiSong): AiGenreSuggestion {
        if (!settings.enabled) throw AiSuggestionException("AI 推荐未开启")
        if (!settings.configured) throw AiSuggestionException("请先在设置中填写 AI 地址和模型")
        val web = webResults(settings, song)
        val messages = buildJsonArray {
            add(message("system", AiPrompt.genreSystemPrompt(settings.promptTemplate)))
            if (web.isNotEmpty()) {
                add(message("system", AiPrompt.webGuard()))
                add(message("system", AiPrompt.webContext(web)))
            }
            add(message("user", AiPrompt.genreUserPrompt(song)))
        }
        return AiPrompt.parseGenre(complete(settings, messages, nativeWeb(settings)))
    }

    private suspend fun messages(
        settings: AiSettings,
        song: AiSong,
        candidates: List<AiCandidate>,
    ): JsonArray {
        val web = webResults(settings, song)
        return buildJsonArray {
            add(message("system", AiPrompt.systemPrompt(settings.promptTemplate)))
            if (web.isNotEmpty()) {
                add(message("system", AiPrompt.webGuard()))
                add(message("system", AiPrompt.webContext(web)))
            }
            add(message("user", AiPrompt.userPrompt(song, candidates)))
        }
    }

    private suspend fun webResults(settings: AiSettings, song: AiSong): List<AiWebResult> =
        when (settings.webSearch) {
            AiWebSearchMode.Tavily -> searchTavily(settings.tavilyApiKey, song)
            AiWebSearchMode.AnySearch -> searchAnySearch(settings.anySearchApiKey, song)
            else -> emptyList()
        }

    private fun nativeWeb(settings: AiSettings): Boolean =
        settings.webSearch == AiWebSearchMode.Native

    private suspend fun complete(
        settings: AiSettings,
        messages: JsonArray,
        nativeWeb: Boolean,
    ): String {
        val headers = mutableMapOf("Content-Type" to "application/json; charset=utf-8")
        if (settings.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${settings.apiKey}"

        suspend fun post(withTools: Boolean): String {
            val body = buildJsonObject {
                put("model", settings.model)
                put("temperature", 0.2)
                put("messages", messages)
                if (withTools) {
                    putJsonArray("tools") { add(buildJsonObject { put("type", "web_search") }) }
                }
            }.toString()
            val response = NativeHttp.postJson(
                chatUrl(settings.baseUrl),
                body,
                headers,
                userAgent = "myMusic",
            )
            val root = runCatching { json.parseToJsonElement(response.body).jsonObject }
                .getOrElse { throw AiSuggestionException("AI 返回的内容不是合法 JSON", it) }
            val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject
                ?.get("content")?.jsonPrimitive?.contentOrNull
                .orEmpty()
            if (content.isBlank()) throw AiSuggestionException("AI 没有返回内容")
            return content
        }

        if (!nativeWeb) return post(false)
        return try {
            post(true)
        } catch (error: IOException) {
            if (!toolUnsupported(error)) throw error
            post(false)
        } catch (error: AiSuggestionException) {
            // 有些服务把工具调用放在 tool_calls 而不是 content；退回普通请求，至少给出推荐。
            post(false)
        }
    }

    private suspend fun searchTavily(key: String, song: AiSong): List<AiWebResult> {
        if (key.isBlank()) throw AiSuggestionException("请先在设置中填写 Tavily API Key")
        val query = listOf(song.name, song.artist).filter { it.isNotBlank() }.joinToString(" ")
        val body = buildJsonObject {
            put("api_key", key)
            put("query", query)
            put("max_results", 3)
            put("search_depth", "basic")
            put("include_answer", false)
        }.toString()
        val response = postSearch(
            tavilyEndpoint,
            body,
            mapOf("Content-Type" to "application/json; charset=utf-8"),
        )
        val root = runCatching { json.parseToJsonElement(response.body).jsonObject }
            .getOrElse { throw AiSuggestionException("网页搜索结果无法解析", it) }
        val results = root["results"] as? JsonArray ?: return emptyList()
        return results.take(3).mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val title = item["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val url = item["url"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val snippet = (item["content"]?.jsonPrimitive?.contentOrNull
                ?: item["snippet"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()
            if (title.isEmpty() && snippet.isEmpty()) null
            else AiWebResult(title = title.ifEmpty { url }, url = url, snippet = snippet.take(300))
        }
    }

    private suspend fun searchAnySearch(key: String, song: AiSong): List<AiWebResult> {
        if (key.isBlank()) throw AiSuggestionException("请先在设置中填写 AnySearch API Key")
        val query = listOf(song.name, song.artist).filter { it.isNotBlank() }.joinToString(" ")
        val body = buildJsonObject {
            put("query", query)
            put("max_results", 3)
        }.toString()
        val response = postSearch(
            anySearchEndpoint,
            body,
            mapOf(
                "Content-Type" to "application/json; charset=utf-8",
                "Authorization" to "Bearer $key",
            ),
        )
        val root = runCatching { json.parseToJsonElement(response.body).jsonObject }
            .getOrElse { throw AiSuggestionException("AnySearch 结果无法解析", it) }
        val data = root["data"] as? JsonObject ?: return emptyList()
        val results = data["results"] as? JsonArray ?: return emptyList()
        return results.take(3).mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val title = item["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val url = item["url"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            val snippet = (item["snippet"]?.jsonPrimitive?.contentOrNull
                ?: item["content"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()
            if (title.isEmpty() && snippet.isEmpty()) null
            else AiWebResult(title = title.ifEmpty { url }, url = url, snippet = snippet.take(300))
        }
    }

    private suspend fun postSearch(url: String, body: String, headers: Map<String, String>): NativeResponse {
        val response = try {
            NativeHttp.postJson(url, body, headers, userAgent = "myMusic", throwOnError = false)
        } catch (error: IOException) {
            throw AiSuggestionException("网页搜索失败：${error.message}", error)
        }
        if (response.code !in 200..299) {
            // AnySearch 的 402 响应体可能带自动生成的账号密码，错误里只留状态码。
            throw AiSuggestionException("网页搜索失败：HTTP ${response.code}")
        }
        return response
    }

    private fun chatUrl(base: String): String {
        val trimmed = base.trim().trimEnd('/')
        return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
    }

    private fun toolUnsupported(error: IOException): Boolean {
        val message = error.message.orEmpty()
        return (message.contains("HTTP 400") || message.contains("HTTP 422")) &&
            message.contains("tool", ignoreCase = true)
    }

    private fun message(role: String, content: String): JsonObject = buildJsonObject {
        put("role", role)
        put("content", content)
    }
}
