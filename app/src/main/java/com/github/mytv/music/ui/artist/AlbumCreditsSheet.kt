package com.github.mytv.music.ui.artist

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.mytv.music.data.Song
import com.github.mytv.music.ui.components.AdaptiveSheet
import com.github.mytv.music.ui.components.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Composable
internal fun AlbumCreditsSheet(songs: List<Song>, read: suspend (Song) -> String, close: () -> Unit) = key(songs) {
    val tracks = remember { songs.filter { it.id.isNotBlank() }.distinctBy { it.key } }
    var count by remember { mutableIntStateOf(0) }
    var failed by remember { mutableIntStateOf(0) }
    var people by remember { mutableStateOf(albumCreators(songs, emptyMap())) }
    var selected by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        val credits = mutableMapOf<String, List<Pair<String, String>>>()
        for (song in tracks) {
            ensureActive()
            try {
                val raw = read(song)
                credits[song.key] = withContext(Dispatchers.Default) { creditLines(raw) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed++ }
            count++
        }
        val updated = withContext(Dispatchers.Default) { albumCreators(songs, credits) }
        // 词曲署名会改变列表位置，不能让正在查看的人变成另一位。
        val previous = selected?.let(people::get)
        selected = previous?.let { old ->
            updated.indexOfFirst { it.name == old.name && it.id == old.id && it.works.keys.first() == old.works.keys.first() }
                .takeIf { it >= 0 }
        }
        people = updated
    }
    val subtitle = when {
        count < tracks.size -> "正在核对曲目署名 $count / "+tracks.size
        failed > 0 -> "有 $failed 首未能读取歌词，仅列出已知署名"
        else -> "按专辑曲序 · 仅列出明确署名"
    }
    AdaptiveSheet(close, "专辑创作者", subtitle) {
        val duplicates = remember(people) { people.groupingBy { it.name }.eachCount() }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(16.dp)) {
            if (people.isEmpty() && count == tracks.size) item { Text("这些曲目暂未提供创作者署名") }
            itemsIndexed(people) { index, person ->
                val suffix = if (duplicates.getValue(person.name) == 1) "" else " · 第 "+(person.works.keys.first()+1)+" 首" +
                    if (person.id.isBlank()) "（仅文字署名）" else " · ID "+person.id
                TextButton(onClick = { selected = if (selected == index) null else index }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(person.name + suffix, style = MaterialTheme.typography.titleMedium)
                        Text(person.works.values.flatten().distinct().joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(if (selected == index) "收起" else person.works.size.toString()+" 首 ›")
                }
                if (selected == index) {
                    person.works.forEach { (track, roles) ->
                        Text((track + 1).toString().padStart(2, '0')+"   "+songs[track].title+" · "+roles.joinToString("、"),
                            Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
