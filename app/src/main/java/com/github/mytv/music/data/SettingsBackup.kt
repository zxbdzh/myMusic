package com.github.mytv.music.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.github.mytv.music.data.transfer.TransferReader
import com.github.mytv.music.ui.components.DeviceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32

class SettingsBackupException(message: String) : Exception(message)

enum class BackupStatus(val label: String) {
    New("新增"), Conflict("冲突"), Same("相同"), Local("仅本机"), Incompatible("布局不适用")
}

class BackupRow internal constructor(
    val id: String, val label: String, val group: BackupGroup, val status: BackupStatus,
    val current: Any?, val incoming: Any?,
) {
    val selectable get() = status == BackupStatus.New || status == BackupStatus.Conflict
}

class BackupPreview internal constructor(
    val source: DeviceKind?, val target: DeviceKind, val rows: List<BackupRow>,
)

// 旧键只在确实存在时补齐新键。新值始终优先，不依赖 DataStore 或旧文件的字段顺序。
private val legacyFlags = mapOf<String, (Boolean) -> Pair<String, String>>(
    "notification_lyrics" to { "notification_lyrics_mode" to resolveNotificationLyricsMode(null, it).name },
    "dynamic_color" to { "color_source" to legacyColorSource(it) },
)

private fun MutableMap<String, Any>.putLegacyFlag(name: String, enabled: Boolean) {
    val (key, value) = legacyFlags.getValue(name)(enabled)
    putIfAbsent(key, value)
}

internal class BackupSnapshot(
    preferences: Preferences,
    val pins: Map<String, String>,
    val offsets: Map<String, Long>,
) {
    val values = buildMap<String, Any> {
        preferences.asMap().forEach { (key, value) ->
            if (key.name in backupFields) put(key.name, value)
            else if (key.name in legacyFlags && value is Boolean) putLegacyFlag(key.name, value)
        }
        pins.forEach { (key, mode) -> if (songKeyPattern.matches(key)) put("pin:$key", mode) }
        offsets.forEach { (key, ms) -> if (songKeyPattern.matches(key) && ms != 0L) put("offset:$key", ms) }
    }
}

object SettingsBackup {
    private const val VERSION = 2
    const val MIME = "application/json"
    const val MAX_BYTES = 4 * 1024 * 1024
    internal val pinsKey = stringPreferencesKey("lyric_visualizer_pins")
    internal val offsetsKey = stringPreferencesKey("lyric_offsets")

    fun fileName(now: Long = System.currentTimeMillis()): String =
        "myMusic-settings-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))}.json"

    private fun compatible(name: String, value: Any, device: DeviceKind): Boolean {
        val field = backupFields[name] ?: return true
        return device in field.devices && (name != "layout_mode" || value == "Auto" || value == device.name)
    }

    // 校验设备标记和内容，避免文件损坏后仍是合法 JSON、却改变恢复结果。
    private fun checksum(device: DeviceKind, settings: JsonObject) = CRC32().apply {
        update(device.name.toByteArray())
        update(settings.toString().toByteArray())
    }.value

    internal fun encode(snapshot: BackupSnapshot, groups: Set<BackupGroup>, device: DeviceKind): String {
        val settings = buildJsonObject {
            for ((name, value) in snapshot.values) {
                val field = backupFields[name]
                if ((field?.group ?: BackupGroup.Songs) !in groups || !compatible(name, value, device)) continue
                if (field != null && !field.valid(value)) continue
                if (name.startsWith("pin:") && !portableMode(value as String)) continue
                if (name.startsWith("offset:") && (value as Long) !in -30_000L..30_000L) continue
                when (value) {
                    is String -> put(name, value)
                    is Number -> put(name, value)
                    is Boolean -> put(name, value)
                }
            }
        }
        if (settings.isEmpty()) throw SettingsBackupException("所选类别没有可备份的设置")
        val raw = buildJsonObject {
            put("app", "myMusic")
            put("kind", "settings")
            put("version", VERSION)
            put("device", device.name)
            put("exported_at", System.currentTimeMillis())
            put("settings", settings)
            put("crc32", checksum(device, settings))
        }.toString()
        if (raw.toByteArray().size > MAX_BYTES) throw SettingsBackupException("备份过大，请分开导出")
        return raw
    }

    private fun invalid(): Nothing = throw SettingsBackupException("备份文件无效或已损坏，未更改设置")

    private fun decodeValue(type: String, value: JsonPrimitive): Any {
        if (value.isString != (type == "string")) invalid()
        return when (type) {
            "boolean" -> value.booleanOrNull
            "int" -> value.intOrNull
            "float" -> value.floatOrNull
            "long" -> value.longOrNull
            "string" -> value.content
            else -> null
        } ?: invalid()
    }

    internal fun preview(raw: String, local: BackupSnapshot, target: DeviceKind): BackupPreview {
        if (raw.toByteArray().size > MAX_BYTES) invalid()
        val root = runCatching { Json.parseToJsonElement(raw.removePrefix("\uFEFF")) }.getOrNull() as? JsonObject ?: invalid()
        if (root["app"] != JsonPrimitive("myMusic") || root["kind"] != JsonPrimitive("settings")) invalid()
        val version = (root["version"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: invalid()
        if (version > VERSION) throw SettingsBackupException("备份来自更新版本的 myMusic")
        if (version < 1) invalid()
        val source = if (version == 1) null else {
            DeviceKind.entries.firstOrNull { root["device"] == JsonPrimitive(it.name) } ?: invalid()
        }
        val settings = root["settings"] as? JsonObject ?: invalid()
        if (source != null && root["crc32"] != JsonPrimitive(checksum(source, settings))) invalid()
        val incoming = mutableMapOf<String, Any>()
        for ((name, element) in settings) {
            val field = backupFields[name]
            if (version == 1) {
                // 旧文件含整份 DataStore，只提取白名单与可移植的单曲固定动画。
                val type = field?.type ?: when (name) {
                    pinsKey.name -> "string"
                    in legacyFlags -> "boolean"
                    else -> continue
                }
                val item = element as? JsonObject ?: invalid()
                if (item["type"] != JsonPrimitive(type)) invalid()
                val value = decodeValue(type, item["value"] as? JsonPrimitive ?: invalid())
                if (name in legacyFlags) {
                    incoming.putLegacyFlag(name, value as Boolean)
                } else if (field == null) {
                    val pins = runCatching { Json.decodeFromString<Map<String, String>>(value as String) }.getOrElse { invalid() }
                    pins.forEach { (key, mode) -> if (songKeyPattern.matches(key) && portableMode(mode)) incoming["pin:$key"] = mode }
                } else if (field.valid(value)) {
                    incoming[name] = value
                } else if (name != "lyric_visualizer" || '#' !in value.toString()) invalid()
            } else {
                val p = element as? JsonPrimitive ?: invalid()
                incoming[name] = when {
                    field != null -> decodeValue(field.type, p).takeIf(field.valid) ?: invalid()
                    !songKeyPattern.matches(name.substringAfter(':')) -> invalid()
                    name.startsWith("pin:") -> p.content.takeIf { p.isString && portableMode(it) } ?: invalid()
                    name.startsWith("offset:") -> (decodeValue("long", p) as Long).takeIf { it != 0L && it in -30_000L..30_000L } ?: invalid()
                    else -> invalid()
                }
            }
        }
        if (incoming.isEmpty()) throw SettingsBackupException("没有可恢复的设置")
        val rows = (incoming.keys + local.values.keys).mapNotNull { name ->
            val field = backupFields[name]
            val group = field?.group ?: BackupGroup.Songs
            val old = local.values[name]
            val new = incoming[name]
            if (new == null && old != null && !compatible(name, old, target)) return@mapNotNull null
            val status = when {
                new == null -> BackupStatus.Local
                !compatible(name, new, target) || (group == BackupGroup.Layout && source != null && source != target) -> BackupStatus.Incompatible
                old == null -> BackupStatus.New
                old == new -> BackupStatus.Same
                else -> BackupStatus.Conflict
            }
            val label = field?.label ?: name.substringAfter(':') + if (name.startsWith("pin:")) " · 动画" else " · 歌词延迟"
            BackupRow(name, label, group, status, old, new)
        }.sortedBy { it.status }
        return BackupPreview(source, target, rows)
    }

    /** 同一个 edit 内核对预览值并合并。未选中的本机项（含本地曲目）原样保留。 */
    internal fun apply(values: MutablePreferences, local: BackupSnapshot, preview: BackupPreview, selected: Set<String>) {
        val pins = mutableMapOf<String, String>()
        val offsets = mutableMapOf<String, Long>()
        val changes = preview.rows.filter { it.selectable && it.id in selected }
        if (changes.isEmpty() || changes.size != selected.size) invalid()
        for (row in changes) {
            val name = row.id
            if (local.values[name] != row.current) throw SettingsBackupException("本机设置已变化，请重新预览")
            when (val value = row.incoming) {
                is Long -> offsets[name.substringAfter(':')] = value
                is String -> if (name.startsWith("pin:")) pins[name.substringAfter(':')] = value else values[stringPreferencesKey(name)] = value
                is Boolean -> values[booleanPreferencesKey(name)] = value
                is Int -> values[intPreferencesKey(name)] = value
                is Float -> values[floatPreferencesKey(name)] = value
                else -> invalid()
            }
        }
        if (pins.isNotEmpty()) values[pinsKey] = Json.encodeToString(local.pins + pins)
        if (offsets.isNotEmpty()) values[offsetsKey] = Json.encodeToString(local.offsets + offsets)
    }

    /** 把备份写到系统文件选择器返回的地址；磁盘 I/O 固定在 IO 线程。 */
    suspend fun writeTo(context: Context, uri: Uri, text: String) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            ?: error("无法写入所选文件")
    }

    /** 从系统文件选择器返回的地址读备份文本；超过 [MAX_BYTES] 视为不是设置备份。 */
    suspend fun readFrom(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
        val bytes = input.use { TransferReader.readBounded(it, MAX_BYTES.toLong()) }
            ?: error("文件太大，不像是设置备份")
        bytes.decodeToString(throwOnInvalidSequence = true)
    }
}
