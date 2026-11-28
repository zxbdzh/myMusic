package com.mytv.mymusic.data.ai

import kotlinx.serialization.Serializable

/** 网页搜索来源：关闭 / 聊天服务自带 / Tavily / AnySearch。 */
@Serializable
enum class AiWebSearchMode { Off, Native, Tavily, AnySearch }

/**
 * AI 歌单推荐的配置。API Key 先跟现有 Cookie 一样存本机，设置页需要明确提示；
 * 默认关闭，不配置就不会发任何请求。
 */
@Serializable
data class AiSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    /** 用户可编辑的分类规则/样板；固定的 JSON 输出契约不在这里。 */
    val promptTemplate: String = "",
    /** 收藏后自动按曲风归入本地歌单；取消收藏时移出，撤销收藏时恢复。 */
    val autoClassifyOnFavorite: Boolean = false,
    val webSearch: AiWebSearchMode = AiWebSearchMode.Off,
    val tavilyApiKey: String = "",
    val anySearchApiKey: String = "",
) {
    val configured: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()
}

data class AiSong(
    val name: String,
    val artist: String = "",
    val album: String = "",
)

/** 送给模型的歌单候选；samples 是少量曲目，方便模型判断风格。 */
data class AiCandidate(
    val id: String,
    val name: String,
    val trackCount: Int = 0,
    val samples: List<String> = emptyList(),
)

data class AiSuggestion(
    val playlistId: String,
    val confidence: Double,
    val reason: String,
)

/** 收藏自动分类用的固定曲风；不让模型自由造词，避免歌单越分越碎。 */
enum class AiGenre(val label: String) {
    Pop("流行"),
    Rock("摇滚"),
    Folk("民谣"),
    Electronic("电子"),
    HipHop("说唱"),
    Rnb("R&B"),
    Jazz("爵士"),
    Classical("古典"),
    Instrumental("纯音乐"),
    Other("其他");

    val playlistName: String get() = AI_GENRE_PLAYLIST_PREFIX + label

    companion object {
        fun fromLabel(raw: String): AiGenre? {
            val value = raw.trim().lowercase().replace(" ", "")
            return entries.firstOrNull { it.label.lowercase().replace(" ", "") == value }
        }
    }
}

const val AI_GENRE_PLAYLIST_PREFIX = "AI 曲风 · "

data class AiGenreSuggestion(
    val genre: AiGenre,
    val confidence: Double,
    val reason: String,
)

data class AiWebResult(
    val title: String,
    val url: String = "",
    val snippet: String = "",
)

/** 构建候选前的本地歌单输入：由 ViewModel 从本地歌单和曲目条目映射。 */
data class AiPlaylistInput(
    val id: String,
    val name: String,
    val trackCount: Int = 0,
    /** 形如「歌名 - 歌手」的样本，构建候选时统一裁剪。 */
    val tracks: List<String> = emptyList(),
)

class AiSuggestionException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
