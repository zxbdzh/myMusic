package com.github.mytv.music.listening

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.mytv.music.BuildConfig
import com.github.mytv.music.ui.MusicViewModel
import com.github.mytv.music.ui.components.tvFocusRing
import com.github.mytv.music.ui.components.AppAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val SITE = "https://fanqienovel.com/"

// 全局 CookieManager 还承载其他音乐平台的登录，只清理番茄站点。
private fun forgetWebSession() {
    val manager = CookieManager.getInstance()
    manager.getCookie(SITE).orEmpty().split(';').forEach {
        val key = it.substringBefore('=').trim()
        if (key.isNotEmpty()) {
            val expired = "$key=; Max-Age=0; Path=/; Secure"
            manager.setCookie(SITE, expired)
            manager.setCookie(SITE, "$expired; Domain=fanqienovel.com")
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ListeningAccount(model: MusicViewModel, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var warning by remember { mutableStateOf("") }
    fun change(cookie: String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                model.changeListeningAccount(cookie)
                forgetWebSession()
                close()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { warning = "无法确认账号，请重试" }
            finally { busy = false }
        }
    }
    if (model.listeningHistory.signedIn) {
        AppAlertDialog(onDismissRequest = close, title = { Text(model.listeningHistory.name) },
            text = { Text(warning.ifBlank { "退出后切回游客，保留此账号的收听记录。" }) },
            confirmButton = { TextButton({ change("") }, Modifier.tvFocusRing(), enabled = !busy) { Text("退出登录") } },
            dismissButton = { TextButton(close, Modifier.tvFocusRing()) { Text("取消") } })
        return
    }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                    TextButton(close, Modifier.tvFocusRing()) { Text("取消") }
                    Text(warning.ifBlank { "在番茄官网登录，完成后点右侧按钮" }, Modifier.weight(1f).padding(12.dp))
                    Button(onClick = {
                        val cookie = CookieManager.getInstance().getCookie(SITE).orEmpty()
                        if (cookie.split(';').any { it.trim().startsWith("sessionid=") }) change(cookie)
                        else warning = "请先完成网页登录"
                    }, enabled = !busy) { Text(if (busy) "验证中" else "完成登录") }
                }
                // 登录网页绝不注入插件的本地接口。
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                    // 调试构建允许 devtools 连进来排查登录页，正式包不暴露。
                    if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
                    WebView(context).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            // 不开 useWideViewPort：开了页面按 980px 宽排版，手机官网页头会退成没有头像的
                            // 平板样式，登录面板根本没有入口。
                            useWideViewPort = false
                            loadWithOverviewMode = false
                            builtInZoomControls = true
                            displayZoomControls = false
                            // 桌面 UA 下番茄给的是固定 1240px 宽的头栏，手机宽度里「登录」落在视口外，
                            // 而且桌面登录页在 WebView 里渲染成白屏。改用手机官网：登录面板是原生宽度，
                            // 页面加载完自动点开头像，别指望用户自己在首页找到入口。
                            userAgentString = "Mozilla/5.0 (Linux; Android 13; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.0.0 Mobile Safari/537.36"
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                request.url.scheme != "https" || request.url.host != "fanqienovel.com"

                            // 手机官网的登录面板是页头头像弹出来的浮层：载入后自动点开，用户直接看到登录框。
                            // WebView（Chrome 110）里这个浮层的 swiper 高度算成 0，面板看不见，所以量到塌陷时补一条高度。
                            override fun onPageFinished(view: WebView, url: String) {
                                view.evaluateJavascript(
                                    "(function(){if(window.__fyLogin)return;window.__fyLogin=1;" +
                                        // 登录浮层在 WebView 里高度算成 0，先补一条高度规则，否则点开头像也是空白。
                                        "var st=document.createElement('style');" +
                                        "st.textContent='.slogin-swiper-page .swiper,.slogin-swiper-page .swiper-wrapper,.slogin-swiper-page .swiper-slide,.slogin-swiper-page__main,.slogin-swiper-page form{height:100% !important}';" +
                                        "document.head.appendChild(st);" +
                                        "var n=0,t=setInterval(function(){" +
                                        "var s=document.querySelector('.slogin-swiper-page .swiper');" +
                                        "if(s&&s.getBoundingClientRect().height>10){window.__fyLogin=0;clearInterval(t);return}" +
                                        "var a=document.querySelector('.slogin-mobile-avatar__avatar');" +
                                        "if(a)a.click();" +
                                        "if(++n>30){window.__fyLogin=0;clearInterval(t)}},1000)})()",
                                    null
                                )
                            }
                        }
                        loadUrl(SITE + "?force_mobile=1")
                    }
                }, onRelease = { it.destroy(); forgetWebSession() })
            }
        }
    }
}

@Composable
internal fun ShelfButton(model: MusicViewModel, id: String) {
    if (!model.listeningHistory.signedIn || id.length !in 4..24 || !id.all(Char::isDigit)) return
    val version by model.fanqie.shelfRevision.collectAsState()
    val snackbar = com.github.mytv.music.ui.components.LocalAppSnackbar.current
    val api = model.fanqie
    val scope = rememberCoroutineScope()
    Box(Modifier.widthIn(max = 160.dp)) {
        RequestPanel(id, version, load = { api.call("shelf", "id" to id) }) {
            val on = it.optBoolean("on")
            var busy by remember { mutableStateOf(false) }
            TextButton(onClick = {
                busy = true
                scope.launch {
                    try {
                        api.call("favorite", "id" to id, "on" to !on)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { scope.launch { snackbar.showSnackbar("书架操作结果未知，正在重新核对") } }
                    finally {
                        api.shelfRevision.value++
                        busy = false
                    }
                }
            }, modifier = Modifier.tvFocusRing(), enabled = !busy) {
                Icon(if (on) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (on) "移出书架" else "加入书架")
            }
        }
    }
}

@Composable
internal fun ReviewDialog(model: MusicViewModel, id: String, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val api = model.fanqie
    var draft by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<JSONObject>()) }
    var more by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var offset by remember { mutableIntStateOf(0) }
    val signedIn = model.listeningHistory.signedIn
    fun write(command: suspend () -> Unit) {
        if (busy || uncertain) return
        busy = true
        scope.launch {
            try { command() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { uncertain = true }
            finally { busy = false }
        }
    }
    AppAlertDialog(onDismissRequest = dismiss, title = { Text("书评") },
        confirmButton = { TextButton(dismiss, Modifier.tvFocusRing()) { Text("关闭") } },
        text = {
            Column {
                if (signedIn) {
                    OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), enabled = !busy, maxLines = 3,
                        placeholder = { Text("写书评") })
                    TextButton(onClick = { write {
                        val posted = api.call("postComment", "id" to id, "text" to draft.trim())
                        rows = listOf(posted) + rows
                        draft = ""
                    } }, modifier = Modifier.tvFocusRing(), enabled = !busy && !uncertain && draft.isNotBlank()) { Text("发送书评") }
                }
                if (uncertain) TextButton(onClick = {
                    offset = 0
                    rows = emptyList()
                    more = true
                    verifying = true
                }, enabled = !verifying, modifier = Modifier.tvFocusRing()) {
                    Text(if (verifying) "正在重新核对" else "结果未知，刷新核对后再操作")
                }
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(rows) { row ->
                        var liked by remember(row) { mutableStateOf(row.optBoolean("liked")) }
                        var count by remember(row) { mutableIntStateOf(row.optInt("likes")) }
                        Text(row.optString("author"), style = MaterialTheme.typography.labelLarge)
                        Text(row.optString("text"))
                        TextButton(onClick = { write {
                            api.call("likeComment", "id" to id, "commentId" to row.getString("id"), "on" to !liked)
                            count += if (liked) -1 else 1
                            liked = !liked
                            row.put("liked", liked).put("likes", count)
                        } }, modifier = Modifier.tvFocusRing(), enabled = signedIn && !busy && !uncertain) { Text(if (liked) "已赞 · $count" else "点赞 · $count") }
                    }
                    if (more) item {
                        RequestPanel(offset, verifying, load = { api.call("comments", "id" to id, "offset" to offset) }) { response ->
                            LaunchedEffect(response) {
                                val page = response.objects("comments")
                                rows = (rows + page).distinctBy { it.optString("id") }
                                more = page.isNotEmpty() && response.optBoolean("more")
                                offset += page.size
                                if (verifying) {
                                    uncertain = false
                                    verifying = false
                                }
                            }
                        }
                    } else if (rows.isEmpty()) item { Text("还没有书评") }
                }
            }
        })
}
