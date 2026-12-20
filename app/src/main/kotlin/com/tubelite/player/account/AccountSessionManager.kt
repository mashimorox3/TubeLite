package com.tubelite.player.account

import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class AccountPlatform(val title: String, val loginUrl: String, val cookieDomain: String) {
    YOUTUBE(
        title = "Đăng nhập YouTube",
        loginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&hl=vi&continue=https%3A%2F%2Fm.youtube.com%2F",
        cookieDomain = "https://www.youtube.com"
    ),
    TIKTOK(
        title = "Đăng nhập TikTok",
        loginUrl = "https://www.tiktok.com/login",
        cookieDomain = "https://www.tiktok.com"
    )
}

/**
 * Optional local session store for YouTube & TikTok accounts.
 * TubeLite works 100% anonymously without sign-in; signing in simply enables personalized feeds,
 * user-liked/profile TikTok videos, and authenticated YouTube sessions.
 */
object AccountSessionManager {

    private const val PREFS_NAME = "tubelite_account_sessions"
    private const val KEY_YT_COOKIE = "yt_cookie"
    private const val KEY_YT_LABEL = "yt_label"
    private const val KEY_TT_COOKIE = "tt_cookie"
    private const val KEY_TT_USERNAME = "tt_username"

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var ytCookieCache: String = ""
    @Volatile
    private var ttCookieCache: String = ""

    private val _isYouTubeSignedIn = MutableStateFlow(false)
    val isYouTubeSignedIn: StateFlow<Boolean> = _isYouTubeSignedIn.asStateFlow()

    private val _youTubeLabel = MutableStateFlow("")
    val youTubeLabel: StateFlow<String> = _youTubeLabel.asStateFlow()

    private val _isTikTokSignedIn = MutableStateFlow(false)
    val isTikTokSignedIn: StateFlow<Boolean> = _isTikTokSignedIn.asStateFlow()

    private val _tikTokUsername = MutableStateFlow("")
    val tikTokUsername: StateFlow<String> = _tikTokUsername.asStateFlow()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app

        // Clean up any legacy private vault files if upgrading from an older build
        runCatching {
            File(app.filesDir, "v_marks.dat").delete()
            app.getSharedPreferences("tubelite_v_sec", Context.MODE_PRIVATE).edit().clear().apply()
            app.getSharedPreferences("tubelite_v_net", Context.MODE_PRIVATE).edit().clear().apply()
        }

        val p = prefs(app)
        ytCookieCache = p.getString(KEY_YT_COOKIE, "").orEmpty()
        _isYouTubeSignedIn.value = hasYouTubeAuthCookies(ytCookieCache)
        _youTubeLabel.value = p.getString(KEY_YT_LABEL, "").orEmpty()

        ttCookieCache = p.getString(KEY_TT_COOKIE, "").orEmpty()
        val savedTtUser = p.getString(KEY_TT_USERNAME, "").orEmpty()
        _tikTokUsername.value = savedTtUser
        _isTikTokSignedIn.value = hasTikTokAuthCookies(ttCookieCache) || savedTtUser.isNotBlank()
    }

    fun getYouTubeCookieHeader(): String = ytCookieCache

    fun getTikTokCookieHeader(): String = ttCookieCache

    fun saveYouTubeSession(context: Context, cookieHeader: String, label: String = "Tài khoản YouTube") {
        init(context)
        val clean = cookieHeader.trim()
        ytCookieCache = clean
        _isYouTubeSignedIn.value = hasYouTubeAuthCookies(clean)
        _youTubeLabel.value = label.ifBlank { "Tài khoản YouTube" }
        prefs(context).edit()
            .putString(KEY_YT_COOKIE, clean)
            .putString(KEY_YT_LABEL, _youTubeLabel.value)
            .apply()
    }

    fun signOutYouTube(context: Context) {
        init(context)
        ytCookieCache = ""
        _isYouTubeSignedIn.value = false
        _youTubeLabel.value = ""
        prefs(context).edit()
            .remove(KEY_YT_COOKIE)
            .remove(KEY_YT_LABEL)
            .apply()
        clearWebCookiesFor("https://www.youtube.com", "https://m.youtube.com", "https://accounts.google.com")
    }

    fun saveTikTokSession(context: Context, cookieHeader: String, username: String = "") {
        init(context)
        val cleanCookie = cookieHeader.trim()
        val cleanUser = normalizeTikTokUsername(username).ifBlank { _tikTokUsername.value }
        ttCookieCache = cleanCookie
        _tikTokUsername.value = cleanUser
        _isTikTokSignedIn.value = hasTikTokAuthCookies(cleanCookie) || cleanUser.isNotBlank()
        prefs(context).edit()
            .putString(KEY_TT_COOKIE, cleanCookie)
            .putString(KEY_TT_USERNAME, cleanUser)
            .apply()
    }

    fun linkTikTokUsername(context: Context, rawUsername: String): Boolean {
        init(context)
        val clean = normalizeTikTokUsername(rawUsername)
        if (clean.isEmpty()) return false
        _tikTokUsername.value = clean
        _isTikTokSignedIn.value = true
        prefs(context).edit().putString(KEY_TT_USERNAME, clean).apply()
        return true
    }

    fun signOutTikTok(context: Context) {
        init(context)
        ttCookieCache = ""
        _tikTokUsername.value = ""
        _isTikTokSignedIn.value = false
        prefs(context).edit()
            .remove(KEY_TT_COOKIE)
            .remove(KEY_TT_USERNAME)
            .apply()
        clearWebCookiesFor("https://www.tiktok.com", "https://m.tiktok.com")
    }

    private fun clearWebCookiesFor(vararg urls: String) {
        runCatching {
            val cm = CookieManager.getInstance()
            for (u in urls) {
                val existing = cm.getCookie(u) ?: continue
                existing.split(';').forEach { pair ->
                    val name = pair.substringBefore('=').trim()
                    if (name.isNotEmpty()) {
                        cm.setCookie(u, "$name=; Max-Age=0")
                    }
                }
            }
            cm.flush()
        }
    }

    fun normalizeTikTokUsername(raw: String): String {
        return raw.trim()
            .removePrefix("https://www.tiktok.com/")
            .removePrefix("https://tiktok.com/")
            .removePrefix("@")
            .substringBefore('/')
            .substringBefore('?')
            .trim()
    }

    fun hasYouTubeAuthCookies(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        return cookieHeader.contains("SAPISID=") ||
            cookieHeader.contains("__Secure-3PSID=") ||
            cookieHeader.contains("SID=") ||
            cookieHeader.contains("LOGIN_INFO=")
    }

    fun hasTikTokAuthCookies(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        return cookieHeader.contains("sessionid=") ||
            cookieHeader.contains("sid_tt=") ||
            cookieHeader.contains("uid_tt=") ||
            cookieHeader.contains("sessionid_ss=")
    }
}
