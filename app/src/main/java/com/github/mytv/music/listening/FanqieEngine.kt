package com.github.mytv.music.listening

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.*
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 只执行安装包内的插件，网络由宿主白名单代理，不允许此 WebView 打开任何网页。 */
internal class FanqieEngine(private val context: Context, private val cookie: String) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("fanqie-session", Context.MODE_PRIVATE)
    private val ready = CompletableDeferred<Unit>()
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<String>>()
    private val sequence = AtomicInteger()
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS).build()
    // 番茄网页端只允许读取书架详情，以及用户主动触发的四种写入。
    private val webPosts = setOf(
        "/api/bookshelf/multidetail",
        "/reading/bookapi/bookshelf/add/v:version/",
        "/reading/bookapi/bookshelf/delete/v:version/",
        "/reading/ugc/novel_comment/digg/v:version/",
        "/reading/ugc/novel_comment/add/v:version/",
    )
    private val hosts = setOf("api5-normal-sinfonlinea.fqnovel.com", "log5-applog-lq.fqnovel.com",
        "api-sinfonlinea.fanqiesdk.com", "fanqienovel.com")
    private val web = scope.async(start = CoroutineStart.LAZY) {
        val js = context.assets.open("fanqie.js").bufferedReader().use { it.readText() }
        withContext(Dispatchers.Main) { start(js) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start(js: String) = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        addJavascriptInterface(Bridge(), "Android")
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String) {
                if (!ready.isCompleted && url == "about:blank") {
                    view.evaluateJavascript(js, null)
                }
            }
        }
        loadUrl("about:blank")
    }

    suspend fun call(method: String, args: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val view = web.await()
        withTimeoutOrNull(8000) { ready.await() } ?: throw IOException("听书组件启动失败，请检查系统 WebView")
        val serial = sequence.incrementAndGet()
        val reply = CompletableDeferred<String>()
        pending[serial] = reply
        try {
            withContext(Dispatchers.Main) {
                view.evaluateJavascript("window.callPlugin($serial,${JSONObject.quote(method)},$args)", null)
            }
            val raw = withTimeoutOrNull(45000) { reply.await() } ?: throw IOException("番茄响应超时，请重试")
            JSONObject(raw)
        } finally {
            pending.remove(serial)
        }
    }

    fun close() {
        pending.values.forEach { it.cancel() }
        if (web.isCompleted && !web.isCancelled) scope.launch(Dispatchers.Main.immediate) { web.await().destroy() }
        scope.cancel()
    }

    private inner class Bridge {
        @JavascriptInterface fun ready() { ready.complete(Unit) }

        @JavascriptInterface fun get(key: String): String =
            if (key == "fanqie.web.cookie") JSONObject.quote(cookie)
            else prefs.getString("plugin.$key", null) ?: "null"

        @JavascriptInterface fun set(key: String, value: String) {
            if (key != "fanqie.web.cookie" && value.length < 256000) prefs.edit().putString("plugin.$key", value).apply()
        }

        @JavascriptInterface fun finish(serial: Int, value: String, error: String) {
            val deferred = pending.remove(serial) ?: return
            if (error.isEmpty()) deferred.complete(value) else deferred.completeExceptionally(IOException(error))
        }

        @JavascriptInterface fun request(id: Int, url: String, method: String, headers: String, body: String) {
            scope.launch {
                val result = runCatching { fetch(url, method, headers, body) }.getOrNull()
                withContext(Dispatchers.Main) { web.await().evaluateJavascript("window.finishRequest($id,$result)", null) }
            }
        }
    }

    private fun fetch(url: String, method: String, headers: String, data: String): JSONObject {
        val target = url.toHttpUrl()
        require(target.isHttps && target.port == 443 && target.host in hosts && target.username.isEmpty() && target.password.isEmpty())
        require(method == "GET" || method == "POST")
        // 阅读进度不参与听书同步，禁止桌面插件的进度写请求。
        if (method == "POST" && target.host == "fanqienovel.com") require(target.encodedPath in webPosts)
        val request = Request.Builder().url(target)
        val fields = JSONObject(headers)
        fields.keys().forEach { name ->
            if (name.lowercase() !in setOf("host", "accept-encoding", "content-length", "connection")) {
                if (name.equals("cookie", true) && cookie.isNotEmpty() && fields.getString(name).contains(cookie)) {
                    require(target.host == "fanqienovel.com")
                }
                request.header(name, fields.getString(name))
            }
        }
        if (method == "POST") request.post(Base64.decode(data, Base64.DEFAULT).toRequestBody())
        return client.newCall(request.build()).execute().use { response ->
            val source = response.body.source()
            if (source.request(12L * 1024 * 1024 + 1)) throw IOException("番茄返回的内容过大")
            JSONObject().put("status", response.code).put("cookies", JSONArray(response.headers("Set-Cookie")))
                .put("data", Base64.encodeToString(source.readByteArray(), Base64.NO_WRAP))
        }
    }
}
