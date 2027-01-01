package com.github.mytv.music.data

import com.github.mytv.music.data.native.AudioQuality
import com.github.mytv.music.playback.PlaybackSpeed
import com.github.mytv.music.ui.components.DeviceKind
import com.github.mytv.music.ui.player.stage.LyricVisualizers
import com.github.mytv.music.ui.theme.BlurMode
import com.github.mytv.music.ui.theme.ColorSource
import com.github.mytv.music.ui.theme.SchemeStyle

enum class BackupGroup(val label: String) {
    Preferences("使用偏好"), Layout("设备布局"), Songs("单曲设置")
}

/** 新字段默认不迁移。只允许已知的字符串值域，避免把地址、路径或凭据当成设置。 */
internal class BackupField(
    val label: String,
    val type: String,
    val group: BackupGroup,
    val devices: Set<DeviceKind>,
    val valid: (Any) -> Boolean,
)

// 复合编号只在对应音源放行。咪咕的资源类型、音质可缺其一，云听区分回听和直播。
internal val songKeyPattern = Regex(
    "(netease|qq|qqweb|kugou|kuwo|migu|soda|apple|spotify|bilibili|youtubemusic|joox|jamendo|qianqian|mhub|yunting|fivesing)" +
        ":[a-zA-Z0-9_-]{1,128}([|][a-zA-Z0-9_-]{1,32})?" +
        "|migu:[A-Za-z0-9_-]{1,128}[|]([A-Za-z0-9_-]{1,32}[|][A-Za-z0-9_-]{0,32}|[|][A-Za-z0-9_-]{1,32})" +
        "|yunting:(rp|live):[A-Za-z0-9_-]{1,128}",
)
internal fun portableMode(id: String) = LyricVisualizers.all.any { it.id == id }

internal val backupFields = buildMap<String, BackupField> {
    var group = BackupGroup.Preferences
    var devices = DeviceKind.entries.toSet()
    fun flag(key: String, label: String) = put(key, BackupField(label, "boolean", group, devices) { it is Boolean })
    fun number(key: String, label: String, range: IntRange) =
        put(key, BackupField(label, "int", group, devices) { it is Int && it in range })
    fun decimal(key: String, label: String, valid: (Float) -> Boolean) =
        put(key, BackupField(label, "float", group, devices) { it is Float && it.isFinite() && valid(it) })
    fun text(key: String, label: String, valid: (String) -> Boolean) =
        put(key, BackupField(label, "string", group, devices) { it is String && valid(it) })
    fun choice(key: String, label: String, options: List<Enum<*>>) = text(key, label) { s -> options.any { it.name == s } }
    fun ids(key: String, label: String, allowed: List<String>, max: Int = allowed.size) = text(key, label) { raw ->
        raw.isEmpty() || raw.split(',').let { it.size <= max && it.distinct().size == it.size && allowed.containsAll(it) }
    }

    text("theme", "主题") { it in listOf("dark", "light", "system") }
    number("custom_seed", "自选颜色", Int.MIN_VALUE..Int.MAX_VALUE)
    decimal("contrast", "对比度") { it in -1f..1f }
    number("player_volume", "播放音量", 0..100)
    decimal("playback_speed", "播放倍速") { it in PlaybackSpeed.OPTIONS }
    text("audio_quality", "播放音质") { s -> AudioQuality.entries.any { it.id == s } }
    text("audio_quality_mobile", "移动网络音质") { s -> s.isEmpty() || AudioQuality.entries.any { it.id == s } }
    number("crossfade_seconds", "过渡秒数", 1..12)
    text("lyric_visualizer", "歌词动画", ::portableMode)
    val tabs = listOf("charts", "playlists", "search", "listening")
    text("startup_tab", "启动页") { it in tabs || it in listOf("", "library", "player", "poster_wall") }
    flag("high_contrast", "高对比度")
    flag("reduce_motion", "减少动态效果")
    flag("amoled", "纯黑背景")
    choice("color_source", "配色来源", ColorSource.entries)
    choice("browse_style", "浏览配色", SchemeStyle.entries)
    choice("player_style", "播放页配色", SchemeStyle.entries)
    choice("blur_mode", "模糊效果", BlurMode.entries)
    choice("cover_shape", "封面形状", CoverShapeChoice.entries)
    choice("haptic_strength", "触感强度", HapticStrength.entries)
    flag("volume_normalization", "音量均衡")
    flag("exclusive_playback", "独占播放")
    flag("auto_play_last", "启动时续播")
    flag("sleep_fade", "定时淡出")
    flag("crossfade_enabled", "切歌过渡")
    choice("crossfade_mode", "过渡方式", CrossfadeMode.entries)
    choice("crossfade_animation", "过渡动画", CrossfadeAnimation.entries)
    flag("save_while_listening", "边听边存")
    choice("library_playlist_sort", "歌单排序", LibraryPlaylistSort.entries)
    flag("library_playlist_reversed", "歌单倒序")
    choice("lyrics_background", "歌词背景", LyricsBackgroundMode.entries)
    choice("notification_lyrics_mode", "通知栏歌词", NotificationLyricsMode.entries)
    flag("third_party_lyrics", "第三方歌词")
    flag("metadata_fallback", "补全歌曲信息")
    choice("rhythm_intensity", "律动强度", RhythmIntensity.entries)
    choice("lyric_visualizer_auto", "动画切换", LyricAutoSwitch.entries)
    flag("lyric_spectrum", "歌词频谱")
    choice("lyric_spectrum_style", "频谱样式", StageSpectrumStyle.entries)
    choice("lyric_stage_backdrop", "舞台背景", StageBackdropStyle.entries)
    choice("lyric_subline", "歌词副行", LyricSubline.entries)
    flag("lyric_split_bilingual", "双语分行")
    flag("lyric_traditional", "繁体歌词")
    flag("lyric_auto_romanize", "自动生成注音")
    choice("poster_tint", "海报墙染色", PosterTint.entries)
    flag("poster_lights_out", "海报墙关灯")
    flag("poster_index", "海报墙序号")
    flag("poster_translation", "海报墙翻译")
    flag("poster_follow", "海报墙跟随播放")

    group = BackupGroup.Layout
    ids("hidden_tabs", "隐藏导航入口", tabs)
    text("layout_mode", "布局模式") { s -> s == "Auto" || DeviceKind.entries.any { it.name == s } }
    number("interface_scale", "界面比例", INTERFACE_SCALE_RANGE)
    decimal("font_scale", "字号比例") { it in 0.8f..1.5f }
    choice("collection_view", "歌单视图", CollectionView.entries)
    choice("mini_player_target", "迷你播放器入口", MiniPlayerTarget.entries)
    for (kind in DeviceKind.entries) {
        devices = setOf(kind)
        decimal("poster_zoom_${kind.name.lowercase()}", "海报墙缩放") { it in PosterZoom.STEPS }
    }
    devices = setOf(DeviceKind.Phone)
    flag("show_bottom_nav", "底部导航栏")
    devices = setOf(DeviceKind.Phone, DeviceKind.Tablet)
    choice("tabletop_top", "悬停上屏内容", TabletopTop.entries)
    flag("swipe_enabled", "滑动操作")
    val buttons = SwipeAction.entries.filter { it.button }.map { it.id }
    ids("swipe_start", "右滑按钮", buttons, SwipePrefs.MAX_BUTTONS)
    ids("swipe_end", "左滑按钮", buttons, SwipePrefs.MAX_BUTTONS)
    text("swipe_start_full", "右滑到底") { it in buttons || it == "none" }
    text("swipe_end_full", "左滑到底") { it in buttons || it == "none" }
    devices = setOf(DeviceKind.Tv)
    flag("tv_ambient_clock", "环境时钟")
    flag("tv_player_digit_shortcuts", "遥控器数字快捷键")
    choice("tv_progress_style", "进度条样式", TvProgressStyle.entries)
    choice("tv_now_playing", "正在播放面板", TvNowPlaying.entries)
    choice("tv_qr_corner", "二维码位置", TvQrCorner.entries)
    flag("tv_keep_screen_on", "保持亮屏")
    flag("tv_background_play", "后台播放")
    flag("poster_tv_drift", "海报墙漂移")
    ids("tv_dock_hidden", "隐藏控制按钮", TvDockAction.entries.map { it.id })
    ids("tv_dock_order", "控制按钮顺序", TvDockAction.entries.map { it.id })
    text("tv_dock_transport", "播放按钮位置") { s -> TvTransportAlign.entries.any { it.id == s } }
}
