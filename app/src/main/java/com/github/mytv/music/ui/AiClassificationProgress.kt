package com.github.mytv.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.mytv.music.ui.components.AppSnackbar

@Composable
internal fun AiClassificationProgress(titles: Collection<String>) {
    if (titles.isEmpty()) return
    AppSnackbar(
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = MaterialTheme.colorScheme.inversePrimary,
                strokeWidth = 2.dp,
            )
            Text(
                if (titles.size == 1) "已收藏，AI 正在为「${titles.first()}」分类…"
                else "已收藏，AI 正在为 ${titles.size} 首歌曲分类…",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
