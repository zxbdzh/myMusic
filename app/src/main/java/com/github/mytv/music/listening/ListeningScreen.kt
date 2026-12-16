package com.github.mytv.music.listening

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.mytv.music.ui.*
import com.github.mytv.music.ui.components.LocalAppWindow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.charts.TvDefaultFocus
import com.github.mytv.music.ui.components.requestFocusWithRetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import com.github.mytv.music.ui.components.LocalOverlayPadding
import kotlinx.coroutines.delay

internal fun clock(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
internal fun RequestPanel(vararg keys: Any?, load: suspend () -> JSONObject, content: @Composable (JSONObject) -> Unit) {
    var reload by remember { mutableIntStateOf(0) }
    var result by remember(*keys, reload) { mutableStateOf<JSONObject?>(null) }
    var failed by remember(*keys, reload) { mutableStateOf(false) }
    LaunchedEffect(*keys, reload) {
        try { result = load() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val data = result
    when {
        data != null -> content(data)
        failed -> TextButton(onClick = { reload++ }, modifier = Modifier.tvFocusRing()) { Text("未能加载，点击重试") }
        else -> LinearProgressIndicator(Modifier.widthIn(max = 480.dp).fillMaxWidth())
    }
}

// 列表离开组合后，普通焦点会丢失。随列表项保存选中标记，返回时等它重新挂载。
@Composable
private fun Modifier.bookClick(id: String, open: () -> Unit): Modifier {
    if (!LocalAppWindow.current.isTv) return clickable(onClick = open)
    val focus = remember { FocusRequester() }
    var restore by rememberSaveable(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        if (restore) {
            restore = false
            focus.requestFocusWithRetry()
        }
    }
    return focusRequester(focus).tvFocusRing().clickable {
        restore = true
        open()
    }
}
@Composable
internal fun BookRow(title: String, subtitle: String, cover: String, id: String = title, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().bookClick(id, open).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Cover(cover, title, 56.dp, corner = 8.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BookList(books: List<JSONObject>, open: (String) -> Unit, more: (@Composable () -> Unit)? = null) {
    if (books.isEmpty() && more == null) Text("暂无书籍")
    LazyColumn {
        items(books) { book ->
            BookRow(book.optString("name"), book.optString("publisher").ifBlank { book.optString("description") },
                book.optString("imageUrl"), book.getString("id")) { open(book.getString("id")) }
        }
        if (more != null) item { more() }
    }
}

@Composable
private fun BookStrip(title: String, books: List<JSONObject>, open: (String) -> Unit, expand: (() -> Unit)? = null) {
    if (books.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (expand != null) TextButton(onClick = expand, modifier = Modifier.tvFocusRing()) { Text("查看全部") }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(books) { book ->
            val name = book.optString("name")
            Column(Modifier.width(104.dp).bookClick(book.getString("id")) { open(book.getString("id")) }) {
                Cover(book.optString("imageUrl"), name, 104.dp)
                Text(name, Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun ListeningScreen(model: MusicViewModel, connect: () -> Unit) {
    val account by model.listeningHistory.account.collectAsState()
    key(account) {
        LaunchedEffect(Unit) { model.listeningSync.refresh() }
        ListeningPages(model, connect)
    }
}

@Composable
private fun ListeningPages(model: MusicViewModel, connect: () -> Unit) {
    TvExitBackHandler()
    val api = model.fanqie
    val history = model.listeningHistory
    val points by history.points.collectAsState()
    var section by rememberSaveable { mutableStateOf("") }
    var path by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val book = path.lastOrNull().orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf(false) }
    var login by rememberSaveable { mutableStateOf(false) }
    // 搜索结果保留在详情页外，返回时才能恢复长列表原来的焦点和位置。
    val results = remember(search, text) { mutableStateListOf<JSONObject>() }
    var offset by remember(search, text) { mutableIntStateOf(0) }
    val open: (String) -> Unit = { id -> if (id != book && id.isNotBlank()) path = path + id }
    val back: () -> Unit = {
        when {
            book.isNotBlank() -> path = path.dropLast(1)
            section == "search" && search.isNotBlank() -> { search = ""; query = "" }
            else -> section = ""
        }
    }
    var syncOpen by rememberSaveable { mutableStateOf(false) }
    val sync by model.listeningSync.state.collectAsState()
    if (syncOpen) ListeningSyncDialog(model, connect) { syncOpen = false }
    val labels = linkedMapOf("shelf" to "我的书架", "listen" to "我的听书", "history" to "历史记录", "radio" to "漫游电台")
    val window = LocalAppWindow.current
    val entry = remember { FocusRequester() }
    val atHome = section.isEmpty() && book.isEmpty()
    TvDefaultFocus(entry, book.ifEmpty { section })
    BackHandler(section.isNotBlank() || book.isNotBlank(), back)
    if (login) ListeningAccount(model) { login = false }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(LocalOverlayPadding.current).padding(horizontal = window.gutter)
        .padding(top = 12.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (book.isNotEmpty() || section.isNotEmpty()) TextButton(onClick = back, modifier = Modifier.focusRequester(entry).tvFocusRing()) { Text("返回") }
            Text(if (book.isNotEmpty()) "书籍详情" else labels[section] ?: when (section) {
                "search" -> "搜书"
                "" -> "听书"
                else -> "书城"
            }, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (window.isTv && atHome) {
                val state by model.state.collectAsState()
                SwitchQueueButton(model, state.current?.source == FANQIE)
            }
            if (atHome) TextButton(onClick = { section = "search" }, modifier = Modifier.focusRequester(entry).tvFocusRing()) {
                Icon(Icons.Filled.Search, null)
                Text("搜书")
            }
            if (atHome) TextButton(onClick = { syncOpen = true }, modifier = Modifier.tvFocusRing()) {
                Text(if (sync.conflicts.isEmpty()) "同步" else "待选 ${sync.conflicts.size}")
            }
            TextButton(onClick = { login = true }, modifier = Modifier.tvFocusRing()) {
                Text(history.name.ifBlank { "登录" }, Modifier.widthIn(max = 100.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        holder.SaveableStateProvider(book.ifEmpty { section.ifEmpty { "home" } }) {
            when {
                book.isNotEmpty() -> BookDetail(model, book, open)
                section == "history" -> LazyColumn {
                    if (points.isEmpty()) item { Text("听过的书会出现在这里") }
                    items(points) { point -> HeardRow(point, model) }
                }
                section == "radio" -> Column {
                    Text("从一个频道开始，听完一本后自动接下一本。")
                    for ((id, title) in listOf(5 to "听书", 11 to "经典", 12 to "知识", 2 to "推荐")) {
                        TextButton(onClick = { model.roam("tab:$id") }, modifier = Modifier.tvFocusRing()) { Text(title) }
                    }
                    points.firstOrNull()?.chapter?.let { last ->
                        TextButton(onClick = { model.roam("author:${last.albumId}") }, modifier = Modifier.tvFocusRing()) { Text("与《${last.artist}》同作者") }
                    }
                }
                section == "search" -> {
                    val focus = LocalFocusManager.current
                    fun submit(value: String) { query = value; search = value.trim(); focus.clearFocus() }
                    OutlinedTextField(query, { query = it; search = "" }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("书名或作者") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                        trailingIcon = { IconButton(onClick = { submit(query) }) { Icon(Icons.Filled.Search, "搜索") } })
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilterChip(!text, { text = false }, modifier = Modifier.tvFocusRing(), label = { Text("听书") })
                        FilterChip(text, { text = true }, modifier = Modifier.tvFocusRing(), label = { Text("书籍") })
                    }
                    if (search.isNotBlank()) key(search, text) {
                        BookList(results, open) {
                            if (offset < 0 && results.isEmpty()) Text("未找到匹配的书籍")
                            if (offset >= 0) RequestPanel(offset, load = {
                                api.call("search", "query" to search, "text" to text, "offset" to offset)
                            }) { response ->
                                LaunchedEffect(response) {
                                    val page = response.objects("shows")
                                    val seen = results.mapTo(mutableSetOf()) { it.optString("id") }
                                    val added = results.addAll(page.filter { seen.add(it.optString("id")) })
                                    offset = if (added && response.optBoolean("more")) offset + page.size else -1
                                }
                            }
                        }
                    }
                    else if (query.isNotBlank()) RequestPanel(query, load = {
                        delay(350)
                        api.call("suggest", "query" to query)
                    }) { data ->
                        val items = data.optJSONArray("items")
                        LazyColumn { items(items?.length() ?: 0) { index ->
                            val value = items!!.getString(index)
                            TextButton({ submit(value) }, Modifier.tvFocusRing()) { Text(value) }
                        } }
                    }
                }
                section.isNotEmpty() -> RequestPanel(section, load = { api.call("browse", "page" to section) }) { data ->
                    val area = data.objects("sections").firstOrNull()
                    if (area?.optString("empty").isNullOrBlank()) BookList(area?.objects("shows").orEmpty(), open)
                    else Text(area.getString("empty"))
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        if (points.isNotEmpty()) {
                            Text("继续收听", style = MaterialTheme.typography.titleMedium)
                            HeardRow(points.first(), model)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(labels.keys.toList()) { key ->
                                OutlinedButton({ section = key }, modifier = Modifier.tvFocusRing(), contentPadding = PaddingValues(horizontal = 12.dp)) { Text(labels.getValue(key)) }
                            }
                        }
                    }
                    item {
                        RequestPanel(load = { api.call("browse", "page" to "home") }) { home ->
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                for (area in home.objects("sections")) {
                                    BookStrip(area.optString("title"), area.objects("shows"), open) {
                                        section = area.optString("morePage")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeardRow(point: ListeningPoint, model: MusicViewModel) {
    val song = point.chapter
    val state by model.listeningSync.state.collectAsState()
    val detail = bookLabels(model, song.albumId, song.extra["imported"] == "true")
    val edition = when {
        song.albumId in state.conflicts -> "请选择进度"
        detail?.optBoolean("recorded") == true || song.extra["recorded"] == "true" -> "真人听书"
        song.extra["imported"] == "true" && detail == null -> "已同步"
        else -> "正文朗读"
    }
    val chapter = detail?.chapterTitle(song.id.substringAfter('-')) ?: song.name
    BookRow(detail?.optString("name") ?: song.artist, "$edition · $chapter · ${clock(point.positionMs)}",
        detail?.optString("imageUrl") ?: song.cover, song.albumId) {
        model.playBook(song.albumId)
    }
}


@Composable
private fun BookDetail(model: MusicViewModel, id: String, open: (String) -> Unit) {
    var reviews by remember { mutableStateOf(false) }
    if (reviews) ReviewDialog(model, id) { reviews = false }
    RequestPanel(id, load = { model.fanqie.call("detail", "id" to id) }) { book ->
        val chapters = remember(book) { book.objects("chapters") }
        val points by model.listeningHistory.points.collectAsState()
        val point = points.firstOrNull { it.chapter.albumId == id }
        val sync by model.listeningSync.state.collectAsState()
        val list = rememberLazyListState()
        val scope = rememberCoroutineScope()
        var filter by rememberSaveable { mutableStateOf("") }
        val shown = remember(filter, chapters) { chapters.withIndex().filter { (i, chapter) ->
            filter.isBlank() || filter == (i + 1).toString() || chapter.optString("name").contains(filter, true)
        } }
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                BookRow(book.optString("name"), listOf(book.optString("publisher"), if (book.optBoolean("recorded")) "真人听书" else "正文朗读",
                    "共 ${chapters.size} 章").joinToString(" · "), book.optString("imageUrl")) { model.playBook(id) }
                var expanded by remember { mutableStateOf(false) }
                Text(book.optString("description"), Modifier.tvFocusRing().clickable { expanded = !expanded }.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) 100 else 3, overflow = TextOverflow.Ellipsis)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Button({ model.playBook(id) }, Modifier.tvFocusRing()) {
                        Text(when {
                            id in sync.conflicts -> "选择进度"
                            point == null -> "开始收听"
                            else -> "继续 ${clock(point.positionMs)}"
                        })
                    } }
                    item { ShelfButton(model, book.optString("plain")) }
                    item { TextButton({ reviews = true }, Modifier.tvFocusRing()) { Text("书评") } }
                    val plain = book.optString("plain")
                    if (plain.isNotEmpty() && plain != id) item { TextButton({ open(plain) }, Modifier.tvFocusRing()) { Text("正文朗读") } }
                    val audio = book.optJSONArray("audio")
                    items(audio?.length() ?: 0) { index -> TextButton({ open(audio!!.getString(index)) }, Modifier.tvFocusRing()) { Text("听书版 ${index + 1}") } }
                }
                point?.let { p ->
                    TextButton(onClick = {
                        filter = ""
                        scope.launch { list.scrollToItem((chapters.indexOfFirst { "$id-${it.optString("id")}" == p.chapter.id } + 1).coerceAtLeast(0)) }
                    }, modifier = Modifier.tvFocusRing()) { Text("定位到 · ${p.chapter.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                RequestPanel(id, load = { model.fanqie.call("related", "id" to id) }) {
                    BookStrip("相关推荐", it.objects("shows").take(8), open)
                }
                OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    placeholder = { Text("查找章节名或序号") }, singleLine = true)
            }
            items(shown) { (index, chapter) ->
                val key = "$id-${chapter.getString("id")}"
                val current = point?.chapter?.id == key
                Text("${if (current) "上次听到" else index + 1}    ${chapter.optString("name")}",
                    Modifier.fillMaxWidth().tvFocusRing().clickable { model.playBook(id, key) }.padding(vertical = 14.dp),
                    color = if (current) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            }
        }
    }
}
