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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tubelite.player.ui.theme.TubeCrimson
import kotlinx.coroutines.launch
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
 * Native YouTube-style private video browser:
 * - Native search bar, category chips, and 16:9 video feed cards (zero history / zero ads)
 * - Tapping any video launches the full-screen TikTok/Shorts vertical swipe player with horizontal
 *   scrub-to-seek and live storyboard thumbnail preview
 * - Includes an optional discreet WebView fallback button if an ISP/network challenge requires it
 */
@Composable
fun PrivateVaultScreen(
    onExitAndWipe: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var selectedCategory by remember { mutableStateOf(PrivateHubExtractor.categories.first()) }
    var searchQuery by remember { mutableStateOf("") }
    var activeSearchTerm by remember { mutableStateOf<String?>(null) }
    var videos by remember { mutableStateOf<List<VaultVideoItem>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Non-null index launches the vertical TikTok/Shorts swipe player starting at that video!
    var activeSwipeIndex by remember { mutableStateOf<Int?>(null) }
    var useWebFallback by remember { mutableStateOf(false) }

    fun loadPage(page: Int, append: Boolean) {
        scope.launch {
            if (append) isLoadingMore = true else {
                isLoading = true
                errorMsg = null
            }
            val term = activeSearchTerm
            val res = if (!term.isNullOrBlank()) {
                PrivateHubExtractor.searchVideos(term, page)
            } else {
                PrivateHubExtractor.loadCategoryFeed(selectedCategory, page)
            }
            res.onSuccess { fetched ->
                currentPage = page
                if (append) {
                    val existing = videos.map { it.viewkey }.toHashSet()
                    videos = videos + fetched.filter { existing.add(it.viewkey) }
                } else {
                    videos = fetched
                    if (fetched.isEmpty()) {
                        errorMsg = "Không tải được danh sách video (nếu nhà mạng chặn DNS, hãy bật VPN trong AdShield hoặc dùng chế độ Web)."
                    }
                }
            }.onFailure { err ->
                if (!append) {
                    errorMsg = "${err.message ?: "Lỗi kết nối"} — nếu bị nhà mạng chặn DNS, hãy bật VPN trong AdShield."
                }
            }
            isLoading = false
            isLoadingMore = false
        }
    }

    LaunchedEffect(selectedCategory, activeSearchTerm) {
        loadPage(page = 1, append = false)
    }

    DisposableEffect(Unit) {
        onDispose {
            StoryboardThumbLoader.clearMemory()
        }
    }

    if (useWebFallback) {
        PrivateWebFallbackView(
            onBackToNative = { useWebFallback = false },
            onExitAndWipe = onExitAndWipe,
            modifier = modifier
        )
        return
    }

    val swipeIdx = activeSwipeIndex
    if (swipeIdx != null && videos.isNotEmpty()) {
        PrivateSwipePlayerScreen(
            videos = videos,
            initialIndex = swipeIdx,
            onRequestMore = {
                if (!isLoadingMore) {
                    loadPage(page = currentPage + 1, append = true)
                }
            },
            onBackToFeed = { activeSwipeIndex = null },
            onExitAndWipe = {
                activeSwipeIndex = null
                StoryboardThumbLoader.clearMemory()
                onExitAndWipe()
            },
            modifier = modifier
        )
        return
    }

    BackHandler {
        if (activeSearchTerm != null) {
            activeSearchTerm = null
            searchQuery = ""
        } else {
            StoryboardThumbLoader.clearMemory()
            onExitAndWipe()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E0E))
    ) {
        // Slim top search + Web fallback + Hide & Wipe bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(19.dp),
                    color = Color(0xFF1F1F1F),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Tìm kiếm ẩn danh...",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    color = Color.White
                                ),
                                cursorBrush = SolidColor(Color(0xFFFF9000)),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        if (searchQuery.isNotBlank()) {
                                            activeSearchTerm = searchQuery.trim()
                                            focusManager.clearFocus()
                                        }
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Xóa",
                                tint = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable {
                                        searchQuery = ""
                                        activeSearchTerm = null
                                        focusManager.clearFocus()
                                    }
                            )
                        }
                    }
                }

                IconButton(
                    onClick = { useWebFallback = true },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Language,
                        contentDescription = "Chế độ Web dự phòng",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(19.dp)
                    )
                }

                Surface(
                    onClick = {
                        StoryboardThumbLoader.clearMemory()
                        onExitAndWipe()
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = TubeCrimson
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VisibilityOff,
                            contentDescription = "Ẩn ngay",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Ẩn",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Compact 30dp category chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(PrivateHubExtractor.categories, key = { it.id }) { cat ->
                    val selected = activeSearchTerm == null && selectedCategory.id == cat.id
                    Surface(
                        onClick = {
                            activeSearchTerm = null
                            searchQuery = ""
                            selectedCategory = cat
                        },
                        shape = RoundedCornerShape(15.dp),
                        color = if (selected) Color(0xFFFF9000) else Color(0xFF1F1F1F),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 11.dp)
                        ) {
                            Text(
                                text = cat.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) Color.Black else Color.White.copy(alpha = 0.9f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = Color(0xFFFF9000))
                }
            }
            errorMsg != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = errorMsg ?: "Lỗi kết nối",
                            color = Color.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { loadPage(1, append = false) }) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Thử lại", color = Color.White)
                            }
                            OutlinedButton(onClick = { useWebFallback = true }) {
                                Text("Mở bản Web", color = Color(0xFFFF9000))
                            }
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(videos, key = { _, v -> v.viewkey }) { index, item ->
                        VaultVideoCard(
                            item = item,
                            onClick = { activeSwipeIndex = index }
                        )
                    }

                    item(key = "load_more_footer") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isLoadingMore) {
                                CircularProgressIndicator(
                                    color = Color(0xFFFF9000),
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                OutlinedButton(onClick = { loadPage(currentPage + 1, append = true) }) {
                                    Text("Tải thêm video", color = Color.White)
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
private fun VaultVideoCard(
    item: VaultVideoItem,
    onClick: () -> Unit
) {
    val ctx = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF191919))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black)
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(ctx)
                        .data(item.thumbnailUrl)
                        .size(640, 360)
                        .build(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (item.durationText.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.8f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = item.durationText,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = item.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOf(item.uploaderName, item.viewsText)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PrivateWebFallbackView(
    onBackToNative: () -> Unit,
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
            else -> onBackToNative()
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
        Surface(
            color = Color(0xFF141414),
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBackToNative, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Quay lại giao diện Native",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text("Chế độ Web dự phòng", color = Color.White, fontSize = 12.5.sp)
                }
                Surface(
                    onClick = {
                        PrivateVaultFilter.wipeWebViewSession(webViewRef)
                        onExitAndWipe()
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = TubeCrimson
                ) {
                    Text(
                        text = "Ẩn & Xóa",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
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
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        setSupportMultipleWindows(false)
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        @Suppress("DEPRECATION")
                        saveFormData = false
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val uri: Uri = request?.url ?: return true
                            val scheme = uri.scheme?.lowercase()
                            if (scheme != "http" && scheme != "https") return true
                            if (PrivateVaultFilter.isBlockedAdUrl(uri.toString())) return true
                            return !PrivateVaultFilter.isAllowedNavigationHost(uri.host)
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            if (PrivateVaultFilter.isBlockedAdUrl(request?.url?.toString())) {
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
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
