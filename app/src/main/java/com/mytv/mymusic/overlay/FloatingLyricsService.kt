package com.mytv.mymusic.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.mytv.mymusic.MyMusicApp
import com.mytv.mymusic.data.FloatingLyricsAlignment
import com.mytv.mymusic.data.FloatingLyricsStyle
import com.mytv.mymusic.ui.player.LyricFontRuntime
import com.mytv.mymusic.ui.player.LyricFonts
import com.mytv.mymusic.ui.player.styledLyricTypeface
import com.mytv.mymusic.ui.theme.isTelevision
import com.mytv.mymusic.widget.PlaybackSnapshot
import com.mytv.mymusic.widget.WidgetHub
import com.mytv.mymusic.widget.WidgetLinks
import com.mytv.mymusic.widget.WidgetTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 系统悬浮窗歌词。普通 started service 与已有媒体前台服务同进程，不再叠一张前台服务通知；
 * 用户授权、拖动、关闭都是显式操作，不用无障碍，也不会抢输入法焦点。
 */
class FloatingLyricsService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var windowContext: Context
    private var safeBounds = Rect()
    private var portrait = true
    // 临时出现操作条或字号变大只夹住窗口，不覆盖用户拖动时保存的位置。
    private var preferredPosition: FloatingLyricsPosition? = null
    private var dragRevision = 0
    private lateinit var params: WindowManager.LayoutParams
    private var root: View? = null
    private var primaryText: FloatingKaraokeText? = null
    private var secondaryText: TextView? = null
    private var tertiaryText: TextView? = null
    private var playButton: ImageButton? = null
    private var nextButton: ImageButton? = null
    private var controlsRow: View? = null
    private var controlsVisible = false
    private val hideControlsAction = Runnable(::hideControls)
    private var renderJob: Job? = null
    private var startJob: Job? = null
    private var words = emptyList<FloatingLyricWord>()
    private var hideControlsAt = Long.MAX_VALUE
    private var nextPermissionCheckAt = 0L
    private var snapshot: PlaybackSnapshot? = null
    private var shown: FloatingLyricsContent? = null
    /** 设置里导入的歌词字体；换字体时跟着刷新。 */
    private var lyricFont: LyricFontRuntime? = null
    /** 设置里选的颜色和字号；改完立刻套到已经显示出来的文字上。 */
    private var style: FloatingLyricsStyle = FloatingLyricsStyle()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowContext = if (Build.VERSION.SDK_INT >= 30) {
            // Service 本身未绑定显示屏，窗口上下文必须从显示屏上下文创建。
            val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(requireNotNull(display)).createWindowContext(overlayType(), null)
        } else this
        windowManager = windowContext.getSystemService(WindowManager::class.java)
        startObservers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!overlayRequested || isTelevision()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!hasPermission(this)) {
            reconcileRevokedAccess()
            return START_NOT_STICKY
        }
        if (root == null && startJob?.isActive != true) {
            startJob = scope.launch {
                val settings = (application as? MyMusicApp)?.settings?.state?.first()
                // 系统重建服务时也以磁盘开关为准，锁定窗口不能先以可触摸状态出现。
                if (!overlayRequested || settings?.floatingLyricsEnabled != true) {
                    stopSelf()
                    return@launch
                }
                if (!hasPermission(this@FloatingLyricsService)) {
                    reconcileRevokedAccess()
                    return@launch
                }
                style = settings.floatingLyricsStyle
                if (!showOverlay()) {
                    stopSelf()
                    return@launch
                }
                refreshLyrics()
            }
        }
        // 只在复用仍然真实挂载的窗口时恢复可见；已脱离的旧窗口不能谎报挂载成功。
        root?.let { window ->
            if (window.isAttachedToWindow) {
                window.visibility = View.VISIBLE
                _overlayLocked.value = style.locked
                _overlayAttached.value = true
            }
        }
        refreshLyrics()
        return START_STICKY
    }

    private fun reconcileRevokedAccess() {
        detachOverlay()
        stopAfterPermissionRevoked(this)
    }

    private fun startObservers() {
        scope.launch {
            WidgetHub.playback.collect {
                snapshot = it
                applyPrimaryTextColor()
                refreshLyrics()
            }
        }
        scope.launch {
            // 只保留撤权检查。暂停、无逐字轨等状态不再周期重画歌词。
            while (isActive) {
                delay(1_000)
                if (root != null && !hasPermission(this@FloatingLyricsService)) {
                    reconcileRevokedAccess()
                    break
                }
            }
        }
        val app = application as? MyMusicApp ?: return
        scope.launch {
            app.settings.state.map { it.lyricFonts }.distinctUntilChanged().collect { prefs ->
                val font = withContext(Dispatchers.IO) { LyricFonts.resolve(this@FloatingLyricsService, prefs) }
                lyricFont = font
                applyLyricFont()
            }
        }
        scope.launch {
            app.settings.state.map { it.floatingLyricsStyle }.distinctUntilChanged().collect { prefs ->
                val lockChanged = style.locked != prefs.locked
                style = prefs
                applyStyle()
                if (lockChanged) updateWindowLock()
                refreshLyrics()
            }
        }
    }

    /** 颜色和字号：第一次加上悬浮窗时和设置改动时都走这里，读到的值已经夹过范围。 */
    private fun applyStyle() {
        val horizontalGravity = when (style.alignment) {
            FloatingLyricsAlignment.Start -> Gravity.START
            FloatingLyricsAlignment.Center -> Gravity.CENTER_HORIZONTAL
            FloatingLyricsAlignment.End -> Gravity.END
        }
        listOfNotNull(primaryText, secondaryText, tertiaryText).forEach { text ->
            text.gravity = horizontalGravity
            text.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        }
        primaryText?.apply {
            textSize = floatingLyricsPrimaryTextSize(style.fontScale)
            setTextColor(floatingLyricsTextColor(primaryTextColor(), style.textAlpha))
            maxLines = clampFloatingLyricsPrimaryMaxLines(style.primaryMaxLines)
        }
        val secondaryColor = floatingLyricsTextColor(style.secondaryColor, style.textAlpha)
        listOfNotNull(secondaryText, tertiaryText).forEach { text ->
            text.textSize = floatingLyricsSecondaryTextSize(style.fontScale)
            text.setTextColor(secondaryColor)
        }
        root?.background = if (style.background) GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(0x99000000.toInt())
        } else null
        updateGeometry()
    }

    /**
     * 当前句的文字色：跟随封面且种子确实属于当前封面时用调亮后的封面主色，
     * 否则（没开、没封面、取色失败、上一首的结果晚到）回退设置里的固定色。
     */
    private fun primaryTextColor(): Int {
        val track = snapshot ?: return style.textColor
        return floatingLyricsCoverSeed(
            followCoverColor = style.followCoverColor,
            seed = track.seed,
            seedCover = track.seedCover,
            cover = track.song.cover,
        )?.let(::floatingLyricsCoverTextColor) ?: style.textColor
    }

    private fun applyPrimaryTextColor() {
        primaryText?.setTextColor(floatingLyricsTextColor(primaryTextColor(), style.textAlpha))
    }

    private fun applyWindowLock(params: WindowManager.LayoutParams) {
        val maximumOpacity = if (style.locked && Build.VERSION.SDK_INT >= 31) {
            getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch
        } else null
        params.flags = floatingLyricsWindowFlags(style.locked)
        if (Build.VERSION.SDK_INT < 30) {
            // 老系统没有 WindowMetrics，让窗口管理器按内容区布局。
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN.inv()
        }
        params.alpha = floatingLyricsWindowAlpha(style.locked, maximumOpacity)
    }

    private fun updateWindowLock() {
        val bar = root ?: return
        dragRevision++
        if (style.locked) hideControls()
        applyWindowLock(params)
        if (runCatching { windowManager.updateViewLayout(bar, params) }.isSuccess) {
            _overlayLocked.value = style.locked
        } else {
            // 系统拒绝更新时移除旧窗口，避免设置已经解锁而旧窗口仍然挡住触摸。
            detachOverlay()
            stopSelf()
        }
        updateOverlayDescription()
    }

    private fun applyLyricFont() {
        primaryText?.typeface = styledLyricTypeface(lyricFont, 700)
        secondaryText?.typeface = styledLyricTypeface(lyricFont, 400)
        tertiaryText?.typeface = styledLyricTypeface(lyricFont, 400)
    }

    private fun dp(value: Int): Int = (value * windowContext.resources.displayMetrics.density).toInt()

    private fun overlayType(): Int = if (Build.VERSION.SDK_INT >= 26) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
    }

    @Suppress("DEPRECATION")
    private fun displayBounds(): Pair<Rect, Rect> {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = Rect(metrics.bounds)
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            return bounds to Rect(insets.left, insets.top, bounds.width() - insets.right, bounds.height() - insets.bottom)
        }
        val size = android.graphics.Point()
        windowManager.defaultDisplay.getSize(size)
        val bounds = Rect(0, 0, size.x, size.y)
        return bounds to Rect(bounds)
    }

    private fun loadPosition(screen: Rect) {
        val prefs = getSharedPreferences(POSITION_PREFS, Context.MODE_PRIVATE)
        val oldWidth = prefs.getInt(POSITION_WIDTH, -1)
        // 旧窗口由系统处理系统栏，保存的偏移直接视为新安全区内的偏移。
        if (oldWidth > 0 && legacyFloatingLyricsOrientation(oldWidth, screen.width(), screen.height()) == portrait) {
            val key = positionKey()
            val edit = prefs.edit().remove(POSITION_X).remove(POSITION_Y).remove(POSITION_WIDTH)
            if (!prefs.contains("${key}_x")) {
                edit.putInt("${key}_x", prefs.getInt(POSITION_X, 0))
                    .putInt("${key}_y", prefs.getInt(POSITION_Y, dp(80)))
            }
            edit.apply()
        }
        val key = positionKey()
        preferredPosition = if (prefs.contains("${key}_x")) {
            FloatingLyricsPosition(prefs.getInt("${key}_x", 0), prefs.getInt("${key}_y", dp(80)))
        } else null
    }

    private fun positionKey() = if (portrait) "portrait" else "landscape"

    private fun showOverlay(): Boolean {
        val (screen, safe) = displayBounds()
        portrait = screen.width() <= screen.height()
        safeBounds = safe
        loadPosition(screen)
        val bar = LinearLayout(windowContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = null
            isClickable = true
        }

        val primary = FloatingKaraokeText(windowContext).apply {
            textSize = floatingLyricsPrimaryTextSize(style.fontScale)
            setTextColor(style.textColor)
            setTypeface(styledLyricTypeface(lyricFont, 700))
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), TEXT_SHADOW)
            gravity = Gravity.CENTER_HORIZONTAL
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            // 长句可选双行；1 行时超出部分省略，不额外撑高窗口。
            maxLines = clampFloatingLyricsPrimaryMaxLines(style.primaryMaxLines)
            ellipsize = TextUtils.TruncateAt.END
        }
        val secondary = TextView(windowContext).apply {
            textSize = floatingLyricsSecondaryTextSize(style.fontScale)
            setTextColor(style.secondaryColor)
            setTypeface(styledLyricTypeface(lyricFont, 400))
            setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), TEXT_SHADOW)
            gravity = Gravity.CENTER_HORIZONTAL
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        val tertiary = TextView(windowContext).apply {
            textSize = floatingLyricsSecondaryTextSize(style.fontScale)
            setTextColor(style.secondaryColor)
            setTypeface(styledLyricTypeface(lyricFont, 400))
            setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), TEXT_SHADOW)
            gravity = Gravity.CENTER_HORIZONTAL
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        bar.addView(primary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bar.addView(secondary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bar.addView(tertiary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        fun button(icon: Int, description: String, action: () -> Unit): ImageButton = ImageButton(windowContext).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            background = null
            contentDescription = description
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setOnClickListener { action() }
        }
        val play = button(android.R.drawable.ic_media_play, "播放或暂停") { transport("play") }
        val next = button(android.R.drawable.ic_media_next, "下一首") { transport("next") }
        val lock = button(android.R.drawable.ic_lock_lock, "锁定桌面歌词", ::lockFromOverlay)
        lock.alpha = CONTROL_ALPHA
        val close = button(android.R.drawable.ic_menu_close_clear_cancel, "关闭悬浮歌词", ::closeFromOverlay)
        close.alpha = CONTROL_ALPHA
        val controls = LinearLayout(windowContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            for (button in listOf(play, next, lock, close)) {
                addView(button, LinearLayout.LayoutParams(0, dp(36), 1f))
            }
        }
        bar.addView(controls, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(2) })

        params = WindowManager.LayoutParams(
            overlayWidth(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            floatingLyricsWindowFlags(style.locked),
            PixelFormat.TRANSLUCENT,
        ).apply {
            // 拖拽坐标恒为物理左上角，文字对齐仍随阅读方向。
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        placeAtPreferredPosition(height = 0)
        applyWindowLock(params)
        attachDragging(bar)
        bar.setOnClickListener {
            if (style.locked) return@setOnClickListener
            if (controlsVisible) {
                runCatching { startActivity(WidgetLinks.intent(this, WidgetTarget.Lyrics)) }
            } else {
                showControls()
            }
        }
        bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (root === bar && bottom - top != oldBottom - oldTop) {
                bar.post { if (root === bar) placeAtPreferredPosition(bar.height, update = true) }
            }
        }
        if (Build.VERSION.SDK_INT >= 30) bar.setOnApplyWindowInsetsListener { _, insets ->
            bar.post { if (root === bar) updateGeometry() }
            insets
        }
        // 系统接受 startService 仍可能挂窗失败，媒体卡片只根据实际挂载变化更新。
        bar.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                // 已请求停服的窗口仍可能收到挂载回调；在销毁前保持不可见。
                if (!overlayRequested) {
                    view.visibility = View.INVISIBLE
                } else {
                    _overlayLocked.value = style.locked
                    _overlayAttached.value = true
                }
            }

            override fun onViewDetachedFromWindow(view: View) {
                _overlayAttached.value = false
                _overlayLocked.value = false
            }
        })
        return runCatching {
            windowManager.addView(bar, params)
            root = bar
            primaryText = primary
            secondaryText = secondary
            tertiaryText = tertiary
            playButton = play
            nextButton = next
            controlsRow = controls
            controlsVisible = false
            applyStyle()
            true
        }.getOrElse {
            root = null
            false
        }
    }

    private fun showControls() {
        if (style.locked) return
        controlsRow?.visibility = View.VISIBLE
        controlsVisible = true
        root?.removeCallbacks(hideControlsAction)
        root?.postDelayed(hideControlsAction, CONTROLS_VISIBLE_MS)
        updateOverlayDescription()
    }

    private fun hideControls() {
        if (!controlsVisible) return
        controlsRow?.visibility = View.GONE
        controlsVisible = false
        root?.removeCallbacks(hideControlsAction)
        updateOverlayDescription()
    }

    private fun updateOverlayDescription() {
        val content = shown ?: return
        val interaction = when {
            style.locked -> "已锁定，可在设置或播放页解锁"
            controlsVisible -> "点按歌词打开应用，拖动调整位置"
            else -> "点按显示操作条，拖动调整位置"
        }
        root?.contentDescription = (listOf(content.primary) + content.secondaries)
            .filter { it.isNotBlank() }
            .joinToString("，") + "。$interaction"
    }

    private fun attachDragging(bar: View) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var gestureRevision = dragRevision
        bar.setOnTouchListener { view, event ->
            if (style.locked) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    gestureRevision = dragRevision
                }
                MotionEvent.ACTION_MOVE -> {
                    if (gestureRevision != dragRevision) return@setOnTouchListener true
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (moved || kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) {
                        moved = true
                        preferredPosition = clampFloatingLyricsPosition(
                            startX + dx - safeBounds.left, startY + dy - safeBounds.top,
                            params.width, bar.height, safeBounds.width(), safeBounds.height(),
                        )
                        placeAtPreferredPosition(bar.height, update = true)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (gestureRevision == dragRevision) {
                        if (moved) savePosition() else view.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> if (moved && gestureRevision == dragRevision) savePosition()
            }
            true
        }
    }

    private fun overlayWidth() = floatingLyricsWidth(safeBounds.width(), style.widthPercent, dp(152))

    private fun updateGeometry() {
        val bar = root ?: return
        val (screen, safe) = displayBounds()
        val newPortrait = screen.width() <= screen.height()
        if (portrait != newPortrait) {
            portrait = newPortrait
            loadPosition(screen)
            dragRevision++
        }
        if (safeBounds != safe) dragRevision++
        safeBounds = safe
        val width = overlayWidth()
        val resized = params.width != width
        params.width = width
        placeAtPreferredPosition(bar.height, update = true, force = resized)
    }

    private fun placeAtPreferredPosition(height: Int, update: Boolean = false, force: Boolean = false) {
        val desired = preferredPosition ?: FloatingLyricsPosition((safeBounds.width() - params.width) / 2, dp(80))
        val position = clampFloatingLyricsPosition(
            desired.x, desired.y, params.width, height, safeBounds.width(), safeBounds.height(),
        )
        val x = safeBounds.left + position.x
        val y = safeBounds.top + position.y
        if (force || x != params.x || y != params.y) {
            params.x = x
            params.y = y
            if (update) root?.let { runCatching { windowManager.updateViewLayout(it, params) } }
        }
    }

    private fun savePosition() {
        val position = preferredPosition ?: return
        val key = positionKey()
        getSharedPreferences(POSITION_PREFS, Context.MODE_PRIVATE).edit()
            .putInt("${key}_x", position.x)
            .putInt("${key}_y", position.y)
            .apply()
    }

    private fun refreshLyrics() {
        renderJob?.cancel()
        if (root == null) return
        renderJob = scope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                // 撤销权限时系统可能只隐藏窗口；按秒检查，避免每次歌词换句都查权限。
                if (now >= nextPermissionCheckAt) {
                    nextPermissionCheckAt = now + 1_000L
                    if (!hasPermission(this@FloatingLyricsService)) {
                        reconcileRevokedAccess()
                        return@launch
                    }
                }
                if (controlsVisible && now >= hideControlsAt) hideControls()
                val content = floatingLyricsContent(
                    snapshot,
                    now,
                    display = style.display,
                    showTranslation = style.showTranslation,
                    showRomanization = style.showRomanization,
                    showNextLine = style.showNextLine,
                )
                render(content, now)
                delay(floatingLyricsRefreshDelay(snapshot, now, content.nextStartMs, words) ?: break)
            }
        }
    }

    private fun render(content: FloatingLyricsContent, now: Long) {
        if (shown?.line !== content.line) words = floatingLyricWords(content.line, content.lineEndMs)
        if (shown?.primary != content.primary) {
            primaryText?.text = content.primary
            animatePrimaryChange()
        }
        primaryText?.highlightAt(words, snapshot?.positionAt(now) ?: 0L)
        if (content == shown) return
        shown = content
        applySecondaries(content.secondaries)
        playButton?.apply {
            setImageResource(if (content.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            isEnabled = content.canControl
            alpha = if (content.canControl) CONTROL_ALPHA else 0.25f
        }
        nextButton?.apply {
            isEnabled = content.canControl
            alpha = if (content.canControl) CONTROL_ALPHA else 0.25f
        }
        updateOverlayDescription()
    }

    /** 最多两条副行；缺哪条就隐藏哪条，不留空行。 */
    private fun applySecondaries(secondaries: List<String>) {
        listOfNotNull(secondaryText, tertiaryText).forEachIndexed { index, view ->
            view.text = secondaries.getOrNull(index).orEmpty()
            view.visibility = if (view.text.isBlank()) View.GONE else View.VISIBLE
        }
    }

    /** 切句时主行淡入并轻微上移；设置里可关。 */
    private fun animatePrimaryChange() {
        val view = primaryText ?: return
        view.animate().cancel()
        if (!style.fadeAnimation) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = dp(6).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(180L).start()
    }

    private fun transport(action: String) {
        showControls()
        val app = application as? MyMusicApp ?: return
        scope.launch {
            val ok = runCatching { app.musicViewModel.widgetTransport(action) }.getOrDefault(false)
            if (!ok) Toast.makeText(this@FloatingLyricsService, "暂时无法控制播放，请打开 myMusic 重试", Toast.LENGTH_SHORT).show()
        }
    }

    private fun lockFromOverlay() {
        val app = application as? MyMusicApp ?: return
        scope.launch {
            app.settings.floatingLyricsStyle { it.copy(locked = true) }
            Toast.makeText(this@FloatingLyricsService, "已锁定，可在设置或播放页菜单解锁", Toast.LENGTH_SHORT).show()
        }
    }

    private fun closeFromOverlay() {
        val app = application as? MyMusicApp ?: return
        app.appScope.launch {
            commandMutex.withLock {
                app.settings.floatingLyricsEnabled(false)
                sync(app, false)
                Toast.makeText(app, "悬浮歌词已关闭", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 原生 TextView 需重读 sp，应用新的系统字体缩放。
        root?.post { applyStyle() }
    }

    private fun detachOverlay() {
        renderJob?.cancel()
        val window = root
        window?.let {
            it.removeCallbacks(hideControlsAction)
            runCatching { windowManager.removeViewImmediate(it) }
        }
        // 等同步移除完成才确认关闭，避免媒体卡片提前报告成功。
        val stillVisible = window?.let { it.isAttachedToWindow && it.visibility == View.VISIBLE } == true &&
            hasPermission(this)
        _overlayAttached.value = stillVisible
        if (!stillVisible) _overlayLocked.value = false
        root = null
    }

    override fun onDestroy() {
        detachOverlay()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val POSITION_PREFS = "floating_lyrics_position"
        private const val POSITION_X = "x"
        private const val POSITION_Y = "y"
        private const val POSITION_WIDTH = "width"
        private const val CONTROLS_VISIBLE_MS = 3_000L
        private const val CONTROL_ALPHA = 0.72f
        private val TEXT_SHADOW = 0xE6000000.toInt()
        private val _overlayAttached = MutableStateFlow(false)
        internal val overlayAttached = _overlayAttached.asStateFlow()
        private val _overlayLocked = MutableStateFlow(false)
        internal val overlayLocked = _overlayLocked.asStateFlow()
        // 恢复、用户操作与撤权回写共用一把锁，避免旧操作最后才写入。
        internal val commandMutex = Mutex()
        // 只在主线程读写；系统重建进程时仍可恢复粘性服务，收到停服请求后屏蔽迟到的回调。
        private var overlayRequested = true

        fun hasPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

        /** 撤权由应用级作用域收尾，避免 stopService 销毁服务后取消设置回写。 */
        private fun stopAfterPermissionRevoked(context: Context): Boolean {
            _overlayAttached.value = false
            sync(context, false)
            val app = (context as? MyMusicApp)
                ?: context.applicationContext as? MyMusicApp ?: return false
            app.appScope.launch {
                commandMutex.withLock {
                    // 排队期间可能已重新授权并开启，不能按旧权限快照关闭新窗口。
                    stopFloatingLyricsForRevokedPermission(
                        hasPermission = hasPermission(app),
                        overlayAttached = _overlayAttached,
                        saveEnabled = { app.settings.floatingLyricsEnabled(it) },
                    )
                }
            }
            return true
        }

        fun permissionIntent(context: Context): Intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )

        /** 返回系统是否接受了启动 / 停止；挂窗结果由 [overlayAttached] 确认。 */
        fun sync(context: Context, enabled: Boolean): Boolean {
            val intent = Intent(context, FloatingLyricsService::class.java)
            if (!enabled || context.isTelevision()) {
                overlayRequested = false
                context.stopService(intent)
                return true
            }
            if (!hasPermission(context)) return stopAfterPermissionRevoked(context)
            return runCatching {
                if (context.startService(intent) == null) return@runCatching false
                overlayRequested = true
                true
            }.getOrDefault(false)
        }
    }
}
