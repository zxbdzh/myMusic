package com.github.mytv.music.data

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.github.mytv.music.ui.components.DeviceKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.util.zip.CRC32
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], manifest = Config.NONE, application = Application::class)
class SettingsBackupTest {
    private val all = BackupGroup.entries.toSet()
    private val phone = DeviceKind.Phone
    private val empty = BackupSnapshot(mutablePreferencesOf(), emptyMap(), emptyMap())

    // Robolectric 的 DataStore 委托在用例间复用，显式隔离偏好并屏蔽旧歌词缓存。
    @Before
    fun resetTestPreferences() = runTest {
        RuntimeEnvironment.getApplication().dataStore.edit {
            it.clear()
            it[SettingsBackup.offsetsKey] = "{}"
        }
    }

    private fun fileWith(settings: String): String {
        val crc = CRC32().apply { update(("Phone" + settings).toByteArray()) }.value
        return """{"app":"myMusic","kind":"settings","version":2,"device":"Phone","settings":$settings,"crc32":$crc}"""
    }

    @Test
    fun exportsOnlySelectedPortableFieldsAndNeverCredentialsOrDevicePaths() {
        val snapshot = BackupSnapshot(
            mutablePreferencesOf(
                stringPreferencesKey("theme") to "dark",
                floatPreferencesKey("playback_speed") to 1.25f,
                booleanPreferencesKey("show_bottom_nav") to false,
                booleanPreferencesKey("tv_ambient_clock") to true,
                floatPreferencesKey("poster_zoom_tablet") to 0.75f,
                stringPreferencesKey("cookies") to "test-login",
                stringPreferencesKey("ai_settings") to "test-key",
                stringPreferencesKey("soda_signer_token") to "test-token",
                stringPreferencesKey("kugou_login_device") to "test-device",
                stringPreferencesKey("local_music") to "content://test-folder",
                stringPreferencesKey("lyric_font_primary") to "/sdcard/test.ttf",
                stringPreferencesKey("unknown_future_field") to "test-secret",
                stringPreferencesKey("audio_quality") to "file:///test-secret",
            ),
            mapOf("qq:123" to "rush", "local:/sdcard/test" to "amll", "qq:xyz" to "content://test"),
            mapOf("netease:456" to -500L, "local:test" to 500L, "qq:file:///test" to 100L),
        )
        val expected = mapOf(
            BackupGroup.Preferences to setOf("theme", "playback_speed"),
            BackupGroup.Layout to setOf("show_bottom_nav"),
            BackupGroup.Songs to setOf("pin:qq:123", "offset:netease:456"),
        )
        for ((group, keys) in expected) {
            val raw = SettingsBackup.encode(snapshot, setOf(group), phone)
            assertFalse(raw.contains("test"))
            assertEquals(keys, Json.parseToJsonElement(raw).jsonObject.getValue("settings").jsonObject.keys)
            val plan = SettingsBackup.preview(raw, empty, phone)
            assertTrue(plan.rows.all { it.group == group && it.status == BackupStatus.New })
        }
    }

    @Test
    fun compositeOnlineSongIdsRoundTripWithoutAcceptingPaths() = runTest {
        val songs = listOf(
            "qq:123", "migu:600902000006889366|2|HQ", "migu:42||PQ", "migu:43|2|",
            "yunting:rp:1234", "yunting:live:station_1",
        )
        val rejected = listOf(
            "migu:22|2|file:///private", "migu:44||", "yunting:rp:content://private",
            "qq:rp:42", "qq:22|2|HQ", "local:123",
        )
        val keys = songs + rejected
        val source = BackupSnapshot(mutablePreferencesOf(), keys.associateWith { "rush" }, keys.associateWith { -300L })
        val raw = SettingsBackup.encode(source, setOf(BackupGroup.Songs), phone)
        rejected.forEach { assertFalse(raw.contains(it)) }
        val store = SettingsStore(RuntimeEnvironment.getApplication())
        val plan = store.previewBackup(raw, DeviceKind.Tv)
        assertEquals(songs.flatMap { listOf("pin:$it", "offset:$it") }.toSet(), plan.rows.map { it.id }.toSet())
        store.restoreBackup(plan, plan.rows.map { it.id }.toSet())
        assertEquals(songs.associateWith { "rush" }, store.state.first().lyricStage.pins)
        songs.forEach { assertEquals(-300L, store.lyricMemory(it)?.offsetMs) }
        rejected.forEach { assertRejected(fileWith("""{"offset:$it":100}""")) }
    }

    @Test
    fun legacyPreferencesAreConflictsAndSurviveExportAndConcurrentChanges() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        val lyrics = booleanPreferencesKey("notification_lyrics")
        val color = booleanPreferencesKey("dynamic_color")
        context.dataStore.edit { it[lyrics] = true; it[color] = true }
        val incoming = fileWith("""{"notification_lyrics_mode":"Off","color_source":"Cover"}""")
        val plan = store.previewBackup(incoming, phone)
        val expected = mapOf("notification_lyrics_mode" to "ReplaceArtist", "color_source" to "Wallpaper")
        assertEquals(expected, plan.rows.filter { it.status == BackupStatus.Conflict }.associate { it.id to it.current })
        val exported = store.exportBackup(setOf(BackupGroup.Preferences), phone)
        assertEquals(expected, SettingsBackup.preview(exported, empty, phone).rows.associate { it.id to it.incoming })
        context.dataStore.edit { it[color] = false }
        val before = context.dataStore.data.first()
        try {
            store.restoreBackup(plan, expected.keys)
            fail("旧键在预览后发生变化也应中止恢复")
        } catch (_: SettingsBackupException) {
            assertEquals(before, context.dataStore.data.first())
        }
        store.restoreBackup(store.previewBackup(incoming, phone), setOf("notification_lyrics_mode"))
        assertTrue(store.previewBackup(incoming, phone).rows.all { it.status == BackupStatus.Same })
    }

    @Test
    fun legacyFilesRespectExplicitFalseAndPreferCurrentFieldsInEitherOrder() {
        val raw = """{"app":"myMusic","kind":"settings","version":1,"settings":{
            "notification_lyrics":{"type":"boolean","value":false},"dynamic_color":{"type":"boolean","value":true}}}"""
        fun read(text: String) = SettingsBackup.preview(text, empty, phone).rows.associate { it.id to it.incoming }
        assertEquals(mapOf("notification_lyrics_mode" to "Off", "color_source" to "Wallpaper"), read(raw))
        val mixed = """{"app":"myMusic","kind":"settings","version":1,"settings":{
            "notification_lyrics_mode":{"type":"string","value":"Bluetooth"},"notification_lyrics":{"type":"boolean","value":false},
            "dynamic_color":{"type":"boolean","value":true},"color_source":{"type":"string","value":"Cover"}}}"""
        assertEquals(mapOf("notification_lyrics_mode" to "Bluetooth", "color_source" to "Cover"), read(mixed))
        assertRejected(raw.replace("boolean", "string"))
        assertRejected(fileWith("""{"dynamic_color":true}"""))
    }

    @Test
    fun layoutStaysOnMatchingDeviceForEverySourceAndTarget() {
        for (source in DeviceKind.entries) {
            val snapshot = BackupSnapshot(mutablePreferencesOf(
                stringPreferencesKey("theme") to "dark",
                stringPreferencesKey("layout_mode") to source.name,
                intPreferencesKey("interface_scale") to 110,
                floatPreferencesKey("poster_zoom_tv") to 0.75f,
                floatPreferencesKey("poster_zoom_tablet") to 1f,
                floatPreferencesKey("poster_zoom_phone") to 1.25f,
            ), emptyMap(), mapOf("qq:789" to 450L))
            val raw = SettingsBackup.encode(snapshot, all, source)
            for (target in DeviceKind.entries) {
                val plan = SettingsBackup.preview(raw, empty, target)
                val layout = plan.rows.filter { it.group == BackupGroup.Layout }
                assertEquals(3, layout.size)
                assertTrue(layout.all { it.selectable == (source == target) })
                assertTrue(plan.rows.filter { it.group != BackupGroup.Layout }.all { it.selectable })
                val output = mutablePreferencesOf()
                SettingsBackup.apply(output, empty, plan, plan.rows.filter { it.selectable }.map { it.id }.toSet())
                assertEquals(if (source == target) source.name else null, output[stringPreferencesKey("layout_mode")])
                assertEquals("dark", output[stringPreferencesKey("theme")])
            }
        }
    }

    @Test
    fun cancelAndSelectiveRestoreKeepLocalValuesAndMergeSongs() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.theme("light")
        store.cookie("netease", "test-cookie")
        store.playerVolume(25)
        store.saveWhileListening(true)
        store.setLyricOffset("qq:1", 200L)
        store.rememberLyric("qq:1") { it.copy(mode = "amll", bpm = 120f) }
        store.lyricStage { it.copy(pins = mapOf("qq:1" to "rush", "local:only" to "amll")) }
        val before = context.dataStore.data.first()
        val raw = SettingsBackup.encode(BackupSnapshot(mutablePreferencesOf(
            stringPreferencesKey("theme") to "dark", intPreferencesKey("player_volume") to 25,
            booleanPreferencesKey("reduce_motion") to true,
        ), mapOf("qq:1" to "amll", "qq:2" to "rush"), mapOf("qq:1" to 600L, "qq:2" to 350L)), all, phone)
        val preview = store.previewBackup(raw, phone)
        val rows = preview.rows.associateBy { it.id }
        assertEquals(BackupStatus.Same, rows.getValue("player_volume").status)
        assertEquals(BackupStatus.Conflict, rows.getValue("theme").status)
        assertEquals(BackupStatus.Local, rows.getValue("save_while_listening").status)
        assertEquals(BackupStatus.New, rows.getValue("reduce_motion").status)
        // 取消时丢弃预览即可，重新打开前不应落盘。
        assertEquals(before, context.dataStore.data.first())
        val reopened = store.previewBackup(raw, phone)
        store.restoreBackup(reopened, setOf("reduce_motion", "offset:qq:1", "pin:qq:2"))
        val restored = store.state.first()
        assertEquals("light", restored.theme)
        assertEquals(25, restored.playerVolume)
        assertTrue(restored.reduceMotion && restored.saveWhileListening)
        assertEquals("test-cookie", restored.cookies["netease"])
        assertEquals(mapOf("qq:1" to "rush", "local:only" to "amll", "qq:2" to "rush"), restored.lyricStage.pins)
        assertEquals(LyricMemoryEntry("amll", 120f, 600L), store.lyricMemory("qq:1"))
        assertEquals(null, store.lyricMemory("qq:2"))
        assertFalse(store.exportBackup(all, phone).contains("test-cookie"))
    }

    @Test
    fun firstOffsetRestoreRetainsOldSongsAndResetDoesNotReviveLegacyOffset() = runTest {
        val context = RuntimeEnvironment.getApplication()
        context.dataStore.edit { it.remove(SettingsBackup.offsetsKey) }
        val store = SettingsStore(context)
        store.rememberLyric("qq:11") { it.copy(offsetMs = 350L, bpm = 105f) }
        store.rememberLyric("qq:12") { it.copy(offsetMs = -400L) }
        val songs = setOf(BackupGroup.Songs)
        val original = store.exportBackup(songs, phone)
        assertFalse(original.contains("bpm"))
        assertEquals(2, store.previewBackup(original, phone).rows.count { it.status == BackupStatus.Same })
        val raw = SettingsBackup.encode(BackupSnapshot(mutablePreferencesOf(), emptyMap(), mapOf("qq:11" to 500L)), songs, phone)
        store.restoreBackup(store.previewBackup(raw, phone), setOf("offset:qq:11"))
        assertEquals(LyricMemoryEntry(bpm = 105f, offsetMs = 500L), store.lyricMemory("qq:11"))
        assertEquals(-400L, store.lyricMemory("qq:12")?.offsetMs)
        store.setLyricOffset("qq:11", 0L)
        assertEquals(0L, store.lyricMemory("qq:11")?.offsetMs)
        assertFalse(store.exportBackup(songs, phone).contains("qq:11"))
    }

    @Test
    fun failureAfterFirstAssignmentRollsBackEntireTransaction() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.theme("dark")
        val raw = fileWith("""{"reduce_motion":true,"theme":"light"}""")
        val plan = store.previewBackup(raw, phone)
        store.theme("system")
        val before = context.dataStore.data.first()
        try {
            store.restoreBackup(plan, setOf("reduce_motion", "theme"))
            fail("旧预览不应覆盖后续改动")
        } catch (_: SettingsBackupException) {
            assertEquals(before, context.dataStore.data.first())
        }
    }

    @Test
    fun legacyBackupSkipsPrivateAndIncompatibleEntries() {
        val raw = """{"app":"myMusic","kind":"settings","version":1,"settings":{
            "cookies":{"type":"string","value":"test-login"},"local_music":{"type":"string","value":"/test"},
            "theme":{"type":"string","value":"light"},"layout_mode":{"type":"string","value":"Tv"},
            "tv_ambient_clock":{"type":"boolean","value":true}}}"""
        val plan = SettingsBackup.preview(raw, empty, phone)
        assertEquals(listOf("theme"), plan.rows.filter { it.selectable }.map { it.id })
        assertEquals(2, plan.rows.count { it.status == BackupStatus.Incompatible })
    }

    @Test
    fun brokenEntryRejectsWholeFileEvenWithValidSibling() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.playerVolume(60)
        val before = context.dataStore.data.first()
        val damaged = listOf(
            """"player_volume":110""", """"player_volume":"60"""", """"theme":false""",
            """"cookies":"test"""", """"offset:qq:1":30001""", """"pin:local:/test":"wave"""",
        )
        for (bad in damaged) {
            val raw = fileWith("""{"reduce_motion":true,$bad}""")
            try {
                store.previewBackup(raw, phone)
                fail("损坏的条目应使整份备份无效")
            } catch (_: SettingsBackupException) {
                assertEquals(before, context.dataStore.data.first())
            }
        }
        assertRejected("""{"app":"myMusic","kind":"settings","version":1,"settings":{"theme":{"type":"string","value":"dark"},"player_volume":{"type":"string","value":"20"}}}""")
    }

    @Test
    fun backupFileIoRunsOffMainThread() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val mainThread = Looper.getMainLooper().thread
        assertEquals("Robolectric 用例线程应为主线程", mainThread, Thread.currentThread())
        val raw = SettingsBackup.encode(
            BackupSnapshot(mutablePreferencesOf(stringPreferencesKey("theme") to "dark"), emptyMap(), emptyMap()), all, phone,
        )

        val uri = Uri.parse("content://com.github.mytv.music.test/settings.json")
        val writeThreads = Collections.synchronizedList(mutableListOf<Thread>())
        val written = StringBuilder()
        shadowOf(context.contentResolver).registerOutputStream(
            uri,
            object : OutputStream() {
                override fun write(b: Int) {
                    writeThreads += Thread.currentThread()
                    written.append(b.toChar())
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    writeThreads += Thread.currentThread()
                    written.append(String(b, off, len, Charsets.UTF_8))
                }
            },
        )
        SettingsBackup.writeTo(context, uri, raw)
        assertEquals(raw, written.toString())
        assertTrue("写备份没有发生", writeThreads.isNotEmpty())
        assertTrue("写备份落在主线程", writeThreads.none { it === mainThread })

        val readThreads = Collections.synchronizedList(mutableListOf<Thread>())
        val bytes = raw.toByteArray(Charsets.UTF_8)
        shadowOf(context.contentResolver).registerInputStream(
            uri,
            object : InputStream() {
                private var index = 0

                override fun read(): Int {
                    readThreads += Thread.currentThread()
                    return if (index < bytes.size) bytes[index++].toInt() and 0xFF else -1
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    readThreads += Thread.currentThread()
                    if (index >= bytes.size) return -1
                    val count = minOf(len, bytes.size - index)
                    System.arraycopy(bytes, index, b, off, count)
                    index += count
                    return count
                }
            },
        )
        assertEquals(raw, SettingsBackup.readFrom(context, uri))
        assertTrue("读备份没有发生", readThreads.isNotEmpty())
        assertTrue("读备份落在主线程", readThreads.none { it === mainThread })
    }

    @Test
    fun rejectsForeignNewerAndBrokenFiles() {
        val valid = fileWith("""{"player_volume":65}""")
        assertRejected(valid.replace("65}", "75}"))
        assertRejected(valid.replace("Phone", "Tablet"))
        assertRejected(valid.dropLast(2))
        assertRejected("not json")
        assertRejected("{}")
        assertRejected("""{"app":"myMusic","kind":"playlist","version":1,"settings":{"theme":{"type":"string","value":"dark"}}}""")
        assertRejected("""{"app":"other","kind":"settings","version":1,"settings":{"theme":{"type":"string","value":"dark"}}}""")
        assertRejected("""{"app":"myMusic","kind":"settings","version":99,"settings":{"theme":{"type":"string","value":"dark"}}}""")
        assertRejected("""{"app":"myMusic","kind":"settings","version":1,"settings":{}}""")
    }

    private fun assertRejected(raw: String) {
        try {
            SettingsBackup.preview(raw, empty, phone)
            fail("应该拒绝这个文件：$raw")
        } catch (_: SettingsBackupException) {
        }
    }
}
