package com.github.mytv.music.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.mytv.music.MyMusicApp
import com.github.mytv.music.aggregate.AggregateLane
import com.github.mytv.music.data.ListeningMode
import com.github.mytv.music.data.ProviderInfo
import com.github.mytv.music.ui.AggregateListenUi
import com.github.mytv.music.ui.ListenSourceUi
import com.github.mytv.music.ui.MusicActions
import com.github.mytv.music.ui.MusicUiState
import com.github.mytv.music.ui.PlaylistsUiState
import com.github.mytv.music.ui.playlists.AggregateListenCard
import com.github.mytv.music.ui.theme.Appearance
import com.github.mytv.music.ui.theme.MyMusicTheme

/**
 * 仅调试：用固定假数据渲染聚合漫游卡片，方便在模拟器上截图核对布局。
 * 真实卡片要登录并起播才会出现「换一批」，这里不依赖账号。
 */
class AggregateCardPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = (application as MyMusicApp).musicViewModel
        setContent {
            val actions = remember { MusicActions(model) }
            MyMusicTheme(Appearance(), coverSeed = null) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AggregateListenCard(previewState, previewPlaylists, actions)
                }
            }
        }
    }
}

private val previewSources = listOf(
    ListenSourceUi(
        "netease",
        "网易云音乐",
        listOf(
            ListeningMode(id = "heartbeat", name = "心动模式", group = "私人漫游", subtitle = "按最近的喜欢挑歌"),
            ListeningMode(id = "fm:DEFAULT", name = "私人漫游", group = "私人漫游"),
        ),
    ),
    ListenSourceUi("soda", "汽水音乐", listOf(ListeningMode(id = "recommend", name = "推荐", group = "推荐"))),
    ListenSourceUi("qq", "QQ 音乐", listOf(ListeningMode(id = "radio", name = "随心听", group = "电台"))),
)

private val previewState = MusicUiState(
    providers = previewSources.map { ProviderInfo(id = it.providerId, name = it.providerName) },
)

private val previewPlaylists = PlaylistsUiState(
    listenSources = previewSources,
    aggregateListen = AggregateListenUi(
        selectedModes = mapOf(
            "netease" to listOf("fm:DEFAULT", "heartbeat"),
            "soda" to listOf("recommend"),
        ),
        // 频率按轨道记：网易云默认私人漫游较多，心动模式保持普通。
        weights = mapOf(AggregateLane("netease", "fm:DEFAULT").key to 2),
        settingsReady = true,
        active = true,
        message = "新来源暂未接入，保留原队列",
        // 同平台还有能用的轨道时只在卡片里提示，不算总错误。
        sourceErrors = mapOf(AggregateLane("netease", "heartbeat").key to "心动模式暂时没有推荐歌曲"),
        retryable = true,
    ),
)
