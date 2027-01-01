package com.github.mytv.music.ui.artist

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.github.mytv.music.ui.CollectionUiState
import com.github.mytv.music.ui.components.AdaptiveSheet
import com.github.mytv.music.ui.components.Button
import com.github.mytv.music.ui.components.LocalAppWindow
import com.github.mytv.music.ui.components.SheetDismissGuard
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.player.share.SHARE_ALBUM
import com.github.mytv.music.ui.player.share.loadShareCover
import com.github.mytv.music.ui.player.share.saveToGallery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AlbumShareSheet(collection: CollectionUiState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 打开时固定本次清单，异步补全「更多专辑」不重绘预览或清空保存反馈。
    val card = produceState<AlbumShareCard?>(null, collection.key) {
        val cover = loadShareCover(context, collection.album?.cover.orEmpty().ifBlank { collection.cover })
        value = withContext(Dispatchers.Default) { AlbumShareCard(collection, cover) }
    }.value
    var saving by remember { mutableStateOf(false) }
    var message by remember(collection.key) { mutableStateOf("") }
    fun save() {
        if (saving || card == null) return
        saving = true
        scope.launch {
            val stamp = System.currentTimeMillis()
            var saved = 0
            try {
                for (page in card.pages.indices) {
                    message = "正在保存第 ${page + 1} / ${card.pages.size} 张"
                    val image = withContext(Dispatchers.Default) { card.render(page) }
                    try {
                        val name = "专辑-$stamp-${(page + 1).toString().padStart(3, '0')}.png"
                        checkNotNull(saveToGallery(context, image, name))
                        saved++
                    } finally {
                        // 保存位图不用于预览，写完立即释放再画下一页。
                        image.recycle()
                    }
                }
                message = "已保存 $saved 张到相册 Pictures/$SHARE_ALBUM"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "已保存 $saved / ${card.pages.size} 张，请检查存储空间和权限"
            } finally {
                saving = false
            }
        }
    }
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) save() else message = "未获得存储权限，图片未保存"
    }
    AdaptiveSheet(
        onDismiss = onDismiss,
        title = "专辑分享图",
        subtitle = message.ifBlank {
            if (card?.linkTooLong == true) "专辑链接过长，图片不含二维码" else "${collection.songs.size} 首 · 仅保存到本机"
        },
        dismissGuard = SheetDismissGuard({ saving }, {}),
    ) {
        if (card == null) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp))
            return@AdaptiveSheet
        }
        val list = rememberLazyListState()
        // 单张长图可能高于电视面板。方向键滚动一屏，抵达首尾后交还焦点。
        val remote = if (LocalAppWindow.current.isTv) {
            Modifier.tvFocusRing(scale = 1f).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val direction = when {
                    event.key == Key.DirectionDown && list.canScrollForward -> 1
                    event.key == Key.DirectionUp && list.canScrollBackward -> -1
                    else -> return@onPreviewKeyEvent false
                }
                scope.launch { list.animateScrollBy(direction * list.layoutInfo.viewportSize.height * 0.8f) }
                true
            }.focusable()
        } else Modifier
        LazyColumn(
            Modifier.weight(1f, fill = false).padding(horizontal = 20.dp).then(remote),
            state = list,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(card.pages.size) { page ->
                val preview by produceState<ImageBitmap?>(null, card, page) {
                    value = withContext(Dispatchers.Default) { card.render(page, 640).asImageBitmap() }
                }
                Box(Modifier.fillMaxWidth().aspectRatio(960f / card.height(page)), contentAlignment = Alignment.Center) {
                    preview?.let {
                        Image(it, "专辑《${collection.title}》第 ${page + 1} 张", Modifier.fillMaxWidth())
                    } ?: CircularProgressIndicator()
                }
            }
        }
        Button(
            onClick = {
                if (Build.VERSION.SDK_INT < 29 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else save()
            },
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).fillMaxWidth().tvFocusRing(CircleShape),
            enabled = !saving,
        ) {
            Text(if (saving) "保存中…" else if (card.pages.size == 1) "保存到相册" else "保存全部 ${card.pages.size} 张")
        }
    }
}
