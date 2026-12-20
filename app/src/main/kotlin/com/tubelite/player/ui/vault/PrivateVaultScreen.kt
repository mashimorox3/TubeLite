package com.tubelite.player.ui.vault

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.tubelite.player.ui.theme.TubeCrimson
import java.io.ByteArrayInputStream

/**
 * URL / ad-request filter and secret unlock trigger matcher for the hidden private mode.
 */
object PrivateVaultFilter {
    const val HOME_URL = "https://www.pornhub.com/"

    private val secretTriggers = setOf("#ph", "ph:open", "#vault")

    private val allowedNavigationDomains = listOf(
        "pornhub.com",
        "pornhubpremium.com",
        "phncdn.com",
        "phprcdn.com"
    )

    private val blockedAdKeywords = listOf(
        "trafficjunky",
        "exoclick",
        "juicyads",
        "popads",
        "popcash",
        "propellerads",
        "clickadu",
        "adsterra",
        "doubleclick",
        "googlesyndication",
        "googleadservices",
        "adnxs.com",
        "adserver",
        "livejasmin",
        "chaturbate",
        "stripchat",
        "bongacams",
        "jerkmate",
        "camsoda",
        "tsyndicate",
        "realsrv",
        "mc.yandex",
        "histats"
    )

    fun isSecretTrigger(input: String): Boolean {
        return input.trim().lowercase() in secretTriggers
    }

    fun isAllowedNavigationHost(host: String?): Boolean {
        val h = host?.trim()?.lowercase()?.removePrefix("www.") ?: return false
        return allowedNavigationDomains.any { domain ->
            h == domain || h.endsWith(".$domain")
        }
    }

    fun isBlockedAdUrl(url: String?): Boolean {
        val lower = url?.lowercase() ?: return false
        return blockedAdKeywords.any { lower.contains(it) }
    }

    fun wipeWebViewSession(webView: WebView?) {
        runCatching {
            webView?.apply {
                stopLoading()
                loadUrl("about:blank")
                clearHistory()
                clearCache(true)
                clearFormData()
            }
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            WebStorage.getInstance().deleteAllData()
        }
    }
}

private tailrec fun Context.findVaultActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findVaultActivity()
    else -> null
}

/**
 * Isolated incognito video browser for the hidden private mode:
 * - Zero watch history, zero cache persistence, auto-wiped on exit or app backgrounding
 * - Blocks popups, external ad redirects, and major adult ad/tracker networks
 * - Supports native HTML5 fullscreen video playback with screen keep-awake
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PrivateVaultScreen(
    onExitAndWipe: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findVaultActivity() }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var customFullscreenView by remember { mutableStateOf<View?>(null) }
    var customFullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    fun applyFullscreenUi(enter: Boolean) {
        val act = activity ?: return
        val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
        if (enter) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    fun exitFullscreenIfActive(): Boolean {
        val cb = customFullscreenCallback ?: return false
        customFullscreenView = null
        customFullscreenCallback = null
        runCatching { cb.onCustomViewHidden() }
        applyFullscreenUi(false)
        return true
    }

    fun closeAndWipeAll() {
        exitFullscreenIfActive()
        PrivateVaultFilter.wipeWebViewSession(webViewRef)
        onExitAndWipe()
    }

    // Keep screen awake while viewing videos in Private Mode and always wipe on dispose
    DisposableEffect(activity) {
        val win = activity?.window
        win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            exitFullscreenIfActive()
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            PrivateVaultFilter.wipeWebViewSession(webViewRef)
            runCatching { webViewRef?.destroy() }
            webViewRef = null
        }
    }

    BackHandler {
        when {
            exitFullscreenIfActive() -> Unit
            webViewRef?.canGoBack() == true -> webViewRef?.goBack()
            else -> closeAndWipeAll()
        }
    }

    val fsView = customFullscreenView
    if (fsView != null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        (fsView.parent as? ViewGroup)?.removeView(fsView)
                        addView(
                            fsView,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                }
            )
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Slim 42dp private control bar with instant 1-tap Hide & Wipe button
        Surface(
            color = Color(0xFF141414),
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (webViewRef?.canGoBack() == true) webViewRef?.goBack()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Quay lại",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            if (webViewRef?.canGoForward() == true) webViewRef?.goForward()
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Tiến tới",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { webViewRef?.loadUrl(PrivateVaultFilter.HOME_URL) },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Home,
                            contentDescription = "Trang chủ",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { webViewRef?.reload() },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Tải lại",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Surface(
                    onClick = { closeAndWipeAll() },
                    shape = RoundedCornerShape(14.dp),
                    color = TubeCrimson,
                    modifier = Modifier.padding(end = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VisibilityOff,
                            contentDescription = "Ẩn ngay",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Ẩn & Xóa",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = Color(0xFFFF9000),
                trackColor = Color.Black
            )
        }

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        setSupportZoom(true)
                        builtInZoomControls = true
                        displayZoomControls = false
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        setSupportMultipleWindows(false)
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        @Suppress("DEPRECATION")
                        saveFormData = false
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val uri: Uri = request?.url ?: return true
                            val scheme = uri.scheme?.lowercase()
                            if (scheme != "http" && scheme != "https") return true
                            val urlStr = uri.toString()
                            if (PrivateVaultFilter.isBlockedAdUrl(urlStr)) return true
                            // Block external popup/redirect domains cleanly; stay on allowed hosts
                            return !PrivateVaultFilter.isAllowedNavigationHost(uri.host)
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val urlStr = request?.url?.toString()
                            if (PrivateVaultFilter.isBlockedAdUrl(urlStr)) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    ByteArrayInputStream(ByteArray(0))
                                )
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                        }

                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null || callback == null) return
                            customFullscreenView = view
                            customFullscreenCallback = callback
                            applyFullscreenUi(true)
                        }

                        override fun onHideCustomView() {
                            exitFullscreenIfActive()
                        }
                    }

                    webViewRef = this
                    loadUrl(PrivateVaultFilter.HOME_URL)
                }
            }
        )
    }
}
