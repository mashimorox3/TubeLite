package com.tubelite.player.ui.vault

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

data class VaultChannelBookmark(
    val profilePath: String,
    val name: String,
    val avatarUrl: String,
    val subtitle: String = ""
)

/**
 * Lightweight online-only bookmark storage for Private Mode (videos & channels/pornstars):
 * - Stores ONLY online IDs/metadata (obfuscated internally), NEVER caches video files,
 *   NEVER records watch history or playback timestamps!
 */
object PrivateVaultBookmarks {

    private const val BOOKMARKS_FILE = "v_marks.dat"
    private val obfuscationKey = "TL18VaultKey!".toByteArray(Charsets.UTF_8)

    private val diskExecutor = Executors.newSingleThreadExecutor()
    private var appContext: Context? = null

    private val _bookmarkedVideos = MutableStateFlow<List<VaultVideoItem>>(emptyList())
    val bookmarkedVideos: StateFlow<List<VaultVideoItem>> = _bookmarkedVideos.asStateFlow()

    private val _bookmarkedChannels = MutableStateFlow<List<VaultChannelBookmark>>(emptyList())
    val bookmarkedChannels: StateFlow<List<VaultChannelBookmark>> = _bookmarkedChannels.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        loadFromDisk()
    }

    fun isVideoBookmarked(viewkey: String): Boolean =
        _bookmarkedVideos.value.any { it.viewkey == viewkey }

    fun toggleVideoBookmark(item: VaultVideoItem): Boolean {
        var added = false
        val updated = _bookmarkedVideos.updateAndGet { list ->
            if (list.any { it.viewkey == item.viewkey }) {
                added = false
                list.filterNot { it.viewkey == item.viewkey }
            } else {
                added = true
                listOf(item) + list
            }
        }
        saveToDiskAsync(updated, _bookmarkedChannels.value)
        return added
    }

    fun removeVideoBookmark(viewkey: String) {
        val updated = _bookmarkedVideos.updateAndGet { list -> list.filterNot { it.viewkey == viewkey } }
        saveToDiskAsync(updated, _bookmarkedChannels.value)
    }

    fun isChannelBookmarked(profilePath: String): Boolean =
        _bookmarkedChannels.value.any { it.profilePath == profilePath }

    fun toggleChannelBookmark(channel: VaultChannelBookmark): Boolean {
        if (channel.profilePath.isBlank()) return false
        var added = false
        val updated = _bookmarkedChannels.updateAndGet { list ->
            if (list.any { it.profilePath == channel.profilePath }) {
                added = false
                list.filterNot { it.profilePath == channel.profilePath }
            } else {
                added = true
                listOf(channel) + list
            }
        }
        saveToDiskAsync(_bookmarkedVideos.value, updated)
        return added
    }

    fun removeChannelBookmark(profilePath: String) {
        val updated = _bookmarkedChannels.updateAndGet { list -> list.filterNot { it.profilePath == profilePath } }
        saveToDiskAsync(_bookmarkedVideos.value, updated)
    }

    fun clearAllBookmarks() {
        _bookmarkedVideos.value = emptyList()
        _bookmarkedChannels.value = emptyList()
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching { File(ctx.filesDir, BOOKMARKS_FILE).delete() }
        }
    }

    private fun loadFromDisk() {
        val ctx = appContext ?: return
        val file = File(ctx.filesDir, BOOKMARKS_FILE)
        if (!file.exists()) return
        runCatching {
            val plain = decodeObfuscated(file.readText())
            val root = JSONObject(plain)
            val vArr = root.optJSONArray("v") ?: JSONArray()
            val vids = ArrayList<VaultVideoItem>(vArr.length())
            for (i in 0 until vArr.length()) {
                val o = vArr.getJSONObject(i)
                vids.add(
                    VaultVideoItem(
                        viewkey = o.getString("k"),
                        title = o.optString("t", ""),
                        thumbnailUrl = o.optString("th", ""),
                        durationText = o.optString("d", ""),
                        viewsText = o.optString("vw", ""),
                        uploaderName = o.optString("u", "")
                    )
                )
            }
            val cArr = root.optJSONArray("c") ?: JSONArray()
            val chs = ArrayList<VaultChannelBookmark>(cArr.length())
            for (i in 0 until cArr.length()) {
                val o = cArr.getJSONObject(i)
                chs.add(
                    VaultChannelBookmark(
                        profilePath = o.getString("p"),
                        name = o.optString("n", ""),
                        avatarUrl = o.optString("a", ""),
                        subtitle = o.optString("s", "")
                    )
                )
            }
            _bookmarkedVideos.value = vids
            _bookmarkedChannels.value = chs
        }
    }

    private fun saveToDiskAsync(
        videos: List<VaultVideoItem>,
        channels: List<VaultChannelBookmark>
    ) {
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching {
                val root = JSONObject()
                val vArr = JSONArray()
                for (v in videos) {
                    vArr.put(
                        JSONObject().apply {
                            put("k", v.viewkey)
                            put("t", v.title)
                            put("th", v.thumbnailUrl)
                            put("d", v.durationText)
                            put("vw", v.viewsText)
                            put("u", v.uploaderName)
                        }
                    )
                }
                val cArr = JSONArray()
                for (c in channels) {
                    cArr.put(
                        JSONObject().apply {
                            put("p", c.profilePath)
                            put("n", c.name)
                            put("a", c.avatarUrl)
                            put("s", c.subtitle)
                        }
                    )
                }
                root.put("v", vArr)
                root.put("c", cArr)
                File(ctx.filesDir, BOOKMARKS_FILE).writeText(encodeObfuscated(root.toString()))
            }
        }
    }

    internal fun encodeObfuscated(plain: String): String {
        val bytes = plain.toByteArray(Charsets.UTF_8)
        val out = ByteArray(bytes.size)
        for (i in bytes.indices) {
            out[i] = (bytes[i].toInt() xor obfuscationKey[i % obfuscationKey.size].toInt()).toByte()
        }
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    internal fun decodeObfuscated(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        val out = ByteArray(bytes.size)
        for (i in bytes.indices) {
            out[i] = (bytes[i].toInt() xor obfuscationKey[i % obfuscationKey.size].toInt()).toByte()
        }
        return String(out, Charsets.UTF_8)
    }
}
