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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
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

private enum class VaultTabMode {
    CATEGORY_FEED,
    PORNSTARS,
    BOOKMARKS
}

/**
 * Passcode-protected Native Private Mode:
 * - Automatic US DNS-over-HTTPS (1.1.1.1 / 8.8.8.8) bypassing ISP DNS blocks automatically
 * - Passcode lock (create on first visit + change passcode anytime inside)
 * - Pornstars directory tab + Online-only Video & Channel Bookmarks (ZERO video cache / ZERO watch history!)
 * - Tapping any video launches the full-screen TikTok/Shorts vertical swipe ExoPlayer with horizontal thumb-scrub
 */
@Composable
fun PrivateVaultScreen(
    onExitAndWipe: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val vaultImageLoader = remember(context) { VaultNetworkClient.getNoDiskImageLoader(context) }

    var isUnlocked by remember { mutableStateOf(false) }
    var showChangePinDialog by remember { mutableStateOf(false) }
    var showDnsSettingsDialog by remember { mutableStateOf(false) }

    val selectedDnsProvider by VaultNetworkClient.selectedProvider.collectAsState()
    val antiDpiEnabled by VaultNetworkClient.antiDpiEnabled.collectAsState()
    val lastActiveDnsLabel by VaultNetworkClient.lastActiveDnsLabel.collectAsState()

    val bookmarkedVideos by PrivateVaultBookmarks.bookmarkedVideos.collectAsState()
    val bookmarkedChannels by PrivateVaultBookmarks.bookmarkedChannels.collectAsState()

    var tabMode by remember { mutableStateOf(VaultTabMode.CATEGORY_FEED) }
    var selectedCategory by remember { mutableStateOf(PrivateHubExtractor.categories.first()) }
    var activeChannel by remember { mutableStateOf<VaultChannelBookmark?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var activeSearchTerm by remember { mutableStateOf<String?>(null) }
    var videos by remember { mutableStateOf<List<VaultVideoItem>>(emptyList()) }
    var pornstars by remember { mutableStateOf<List<VaultPornstarItem>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var isLoading by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Non-null launches the TikTok/Shorts vertical swipe player on that exact video list + index!
    var activeSwipeList by remember { mutableStateOf<List<VaultVideoItem>>(emptyList()) }
    var activeSwipeIndex by remember { mutableStateOf<Int?>(null) }
    var useWebFallback by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        VaultNetworkClient.init(context)
        PrivateVaultBookmarks.init(context)
    }

    DisposableEffect(Unit) {
        onDispose {
            StoryboardThumbLoader.clearMemory()
            VaultNetworkClient.clearEphemeralMemory()
        }
    }

    if (!isUnlocked) {
        VaultPasscodeGateScreen(
            onUnlocked = { isUnlocked = true },
            onCancel = onExitAndWipe,
            modifier = modifier
        )
        return
    }

    fun loadFeedPage(page: Int, append: Boolean) {
        scope.launch {
            if (append) isLoadingMore = true else {
                isLoading = true
                errorMsg = null
            }

            if (tabMode == VaultTabMode.PORNSTARS && activeChannel == null && activeSearchTerm.isNullOrBlank()) {
                val res = PrivateHubExtractor.loadPornstars(page)
                res.onSuccess { fetched ->
                    currentPage = page
                    if (append) {
                        val existing = pornstars.map { it.profilePath }.toHashSet()
                        pornstars = pornstars + fetched.filter { existing.add(it.profilePath) }
                    } else {
                        pornstars = fetched
                        if (fetched.isEmpty()) errorMsg = "Không tải được danh sách Pornstars."
                    }
                }.onFailure { err ->
                    if (!append) errorMsg = err.message ?: "Lỗi kết nối qua US DNS 1.1.1.1."
                }
            } else {
                val term = activeSearchTerm
                val ch = activeChannel
                val res = when {
                    !term.isNullOrBlank() -> PrivateHubExtractor.searchVideos(term, page)
                    ch != null -> PrivateHubExtractor.loadChannelVideos(ch.profilePath, page)
                    else -> PrivateHubExtractor.loadCategoryFeed(selectedCategory, page)
                }
                res.onSuccess { fetched ->
                    currentPage = page
                    if (append) {
                        val existing = videos.map { it.viewkey }.toHashSet()
                        videos = videos + fetched.filter { existing.add(it.viewkey) }
                    } else {
                        videos = fetched
                        if (fetched.isEmpty()) {
                            errorMsg = "Không tải được danh sách video. Hãy thử tải lại hoặc mở chế độ Web."
                        }
                    }
                }.onFailure { err ->
                    if (!append) errorMsg = err.message ?: "Lỗi kết nối qua US DNS 1.1.1.1."
                }
            }

            isLoading = false
            isLoadingMore = false
        }
    }

    LaunchedEffect(isUnlocked, tabMode, selectedCategory, activeSearchTerm, activeChannel) {
        if (isUnlocked && tabMode != VaultTabMode.BOOKMARKS) {
            loadFeedPage(page = 1, append = false)
        }
    }

    if (useWebFallback) {
        PrivateWebFallbackView(
            onBackToNative = { useWebFallback = false },
            onExitAndWipe = {
                VaultNetworkClient.clearEphemeralMemory()
                onExitAndWipe()
            },
            modifier = modifier
        )
        return
    }

    val swipeIdx = activeSwipeIndex
    if (swipeIdx != null && activeSwipeList.isNotEmpty()) {
        PrivateSwipePlayerScreen(
            videos = activeSwipeList,
            initialIndex = swipeIdx,
            onRequestMore = {
                if (!isLoadingMore && tabMode != VaultTabMode.BOOKMARKS) {
                    loadFeedPage(page = currentPage + 1, append = true)
                }
            },
            onBackToFeed = { activeSwipeIndex = null },
            onExitAndWipe = {
                activeSwipeIndex = null
                StoryboardThumbLoader.clearMemory()
                VaultNetworkClient.clearEphemeralMemory()
                onExitAndWipe()
            },
            modifier = modifier
        )
        return
    }

    BackHandler {
        when {
            activeChannel != null -> activeChannel = null
            activeSearchTerm != null -> {
                activeSearchTerm = null
                searchQuery = ""
            }
            else -> {
                StoryboardThumbLoader.clearMemory()
                VaultNetworkClient.clearEphemeralMemory()
                onExitAndWipe()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E0E))
    ) {
        // Slim top search + US DNS badge + Change PIN + Hide bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(19.dp),
                    color = Color(0xFF1F1F1F),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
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
                            modifier = Modifier.size(17.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Tìm video / pornstar...",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 12.5.sp,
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
                                            activeChannel = null
                                            tabMode = VaultTabMode.CATEGORY_FEED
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
                    onClick = { showChangePinDialog = true },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Key,
                        contentDescription = "Đổi mã PIN",
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = { useWebFallback = true },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Language,
                        contentDescription = "Chế độ Web",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                Surface(
                    onClick = {
                        StoryboardThumbLoader.clearMemory()
                        VaultNetworkClient.clearEphemeralMemory()
                        onExitAndWipe()
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = TubeCrimson
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VisibilityOff,
                            contentDescription = "Ẩn ngay",
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Ẩn",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Interactive US DoH + Anti-DPI strip (tap to switch DNS provider or test connection live!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showDnsSettingsDialog = true }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Dns,
                        contentDescription = null,
                        tint = TubeEmerald,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "DNS: $lastActiveDnsLabel · Không lưu cache/lịch sử",
                        color = TubeEmerald,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Đổi DNS ▾",
                    color = Color(0xFFFF9000),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Category chips: Featured, Pornstars, Bookmarks, Most Viewed, Top Rated, Asian, Japanese, Vietnamese
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "tab_pornstars") {
                    val selected = activeSearchTerm == null && activeChannel == null && tabMode == VaultTabMode.PORNSTARS
                    VaultChip(
                        label = "Pornstars",
                        selected = selected,
                        onClick = {
                            activeSearchTerm = null
                            activeChannel = null
                            searchQuery = ""
                            tabMode = VaultTabMode.PORNSTARS
                        }
                    )
                }
                item(key = "tab_bookmarks") {
                    val totalSaved = bookmarkedVideos.size + bookmarkedChannels.size
                    val selected = activeSearchTerm == null && activeChannel == null && tabMode == VaultTabMode.BOOKMARKS
                    VaultChip(
                        label = if (totalSaved > 0) "Đã lưu ($totalSaved)" else "Đã lưu",
                        selected = selected,
                        onClick = {
                            activeSearchTerm = null
                            activeChannel = null
                            searchQuery = ""
                            tabMode = VaultTabMode.BOOKMARKS
                        }
                    )
                }
                items(PrivateHubExtractor.categories, key = { it.id }) { cat ->
                    val selected = activeSearchTerm == null && activeChannel == null &&
                        tabMode == VaultTabMode.CATEGORY_FEED && selectedCategory.id == cat.id
                    VaultChip(
                        label = cat.label,
                        selected = selected,
                        onClick = {
                            activeSearchTerm = null
                            activeChannel = null
                            searchQuery = ""
                            tabMode = VaultTabMode.CATEGORY_FEED
                            selectedCategory = cat
                        }
                    )
                }
            }

            // Active Channel / Pornstar header strip when browsing a specific star or channel
            activeChannel?.let { ch ->
                val isSaved = bookmarkedChannels.any { it.profilePath == ch.profilePath }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF1F1F1F),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            IconButton(
                                onClick = { activeChannel = null },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Quay lại",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Text(
                                text = ch.name,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            onClick = { PrivateVaultBookmarks.toggleChannelBookmark(ch) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSaved) TubeCrimson else Color(0xFFFF9000)
                        ) {
                            Text(
                                text = if (isSaved) "Đã lưu kênh" else "+ Lưu kênh",
                                color = if (isSaved) Color.White else Color.Black,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Body content
        when {
            tabMode == VaultTabMode.BOOKMARKS && activeChannel == null && activeSearchTerm.isNullOrBlank() -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (bookmarkedChannels.isNotEmpty()) {
                        item(key = "saved_channels_header") {
                            Text(
                                text = "Kênh & Pornstar đã lưu (${bookmarkedChannels.size})",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        item(key = "saved_channels_row") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(bookmarkedChannels, key = { it.profilePath }) { ch ->
                                    Surface(
                                        onClick = { activeChannel = ch },
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFF1C1C1C),
                                        modifier = Modifier.width(116.dp)
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier.padding(8.dp)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth()) {
                                                AsyncImage(
                                                    model = ch.avatarUrl,
                                                    imageLoader = vaultImageLoader,
                                                    contentDescription = ch.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .size(56.dp)
                                                        .clip(CircleShape)
                                                        .background(Color.DarkGray)
                                                        .align(Alignment.Center)
                                                )
                                                Icon(
                                                    imageVector = Icons.Filled.Close,
                                                    contentDescription = "Xóa kênh",
                                                    tint = Color.White.copy(alpha = 0.75f),
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .align(Alignment.TopEnd)
                                                        .clickable { PrivateVaultBookmarks.removeChannelBookmark(ch.profilePath) }
                                                )
                                            }
                                            Text(
                                                text = ch.name,
                                                color = Color.White,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "saved_videos_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Video đã đánh dấu (${bookmarkedVideos.size})",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            if (bookmarkedVideos.isNotEmpty() || bookmarkedChannels.isNotEmpty()) {
                                TextButton(onClick = { PrivateVaultBookmarks.clearAllBookmarks() }) {
                                    Text("Xóa hết", color = TubeCrimson, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (bookmarkedVideos.isEmpty() && bookmarkedChannels.isEmpty()) {
                        item(key = "empty_bookmarks") {
                            Text(
                                text = "Chưa có video hoặc kênh nào được đánh dấu.\nBấm biểu tượng Lưu trên video hoặc Pornstar để xem lại online (không lưu cache hay lịch sử).",
                                color = Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp)
                            )
                        }
                    } else {
                        itemsIndexed(bookmarkedVideos, key = { _, v -> v.viewkey }) { idx, item ->
                            VaultVideoCard(
                                item = item,
                                imageLoader = vaultImageLoader,
                                isBookmarked = true,
                                onToggleBookmark = { PrivateVaultBookmarks.removeVideoBookmark(item.viewkey) },
                                onClick = {
                                    activeSwipeList = bookmarkedVideos
                                    activeSwipeIndex = idx
                                }
                            )
                        }
                    }
                }
            }
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(color = Color(0xFFFF9000))
                        Text(
                            text = "Đang tải qua US DNS (1.1.1.1)...",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 12.sp
                        )
                    }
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
                            OutlinedButton(onClick = { loadFeedPage(1, append = false) }) {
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
            tabMode == VaultTabMode.PORNSTARS && activeChannel == null && activeSearchTerm.isNullOrBlank() -> {
                val rows = pornstars.chunked(2)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(rows, key = { pair -> pair.joinToString("|") { it.profilePath } }) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { star ->
                                val isSaved = bookmarkedChannels.any { it.profilePath == star.profilePath }
                                PornstarGridCard(
                                    star = star,
                                    imageLoader = vaultImageLoader,
                                    isSaved = isSaved,
                                    onToggleSave = {
                                        PrivateVaultBookmarks.toggleChannelBookmark(
                                            VaultChannelBookmark(
                                                profilePath = star.profilePath,
                                                name = star.name,
                                                avatarUrl = star.avatarUrl,
                                                subtitle = star.videoCountText
                                            )
                                        )
                                    },
                                    onClick = {
                                        activeChannel = VaultChannelBookmark(
                                            profilePath = star.profilePath,
                                            name = star.name,
                                            avatarUrl = star.avatarUrl,
                                            subtitle = star.videoCountText
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                    item(key = "more_stars_footer") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isLoadingMore) {
                                CircularProgressIndicator(color = Color(0xFFFF9000), modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            } else {
                                OutlinedButton(onClick = { loadFeedPage(currentPage + 1, append = true) }) {
                                    Text("Tải thêm Pornstars", color = Color.White)
                                }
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
                        val isSaved = bookmarkedVideos.any { it.viewkey == item.viewkey }
                        VaultVideoCard(
                            item = item,
                            imageLoader = vaultImageLoader,
                            isBookmarked = isSaved,
                            onToggleBookmark = { PrivateVaultBookmarks.toggleVideoBookmark(item) },
                            onClick = {
                                activeSwipeList = videos
                                activeSwipeIndex = index
                            }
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
                                OutlinedButton(onClick = { loadFeedPage(currentPage + 1, append = true) }) {
                                    Text("Tải thêm video", color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showChangePinDialog) {
        ChangePinDialog(
            onDismiss = { showChangePinDialog = false }
        )
    }

    if (showDnsSettingsDialog) {
        VaultDnsSettingsDialog(
            selectedProvider = selectedDnsProvider,
            antiDpiEnabled = antiDpiEnabled,
            onSelectProvider = { prov ->
                VaultNetworkClient.setDnsProvider(context, prov)
                loadFeedPage(1, append = false)
            },
            onToggleAntiDpi = { enabled ->
                VaultNetworkClient.setAntiDpiEnabled(context, enabled)
                loadFeedPage(1, append = false)
            },
            onDismiss = { showDnsSettingsDialog = false }
        )
    }
}

@Composable
private fun VaultChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(15.dp),
        color = if (selected) Color(0xFFFF9000) else Color(0xFF1F1F1F),
        modifier = Modifier.height(30.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 11.dp)
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Color.Black else Color.White.copy(alpha = 0.9f),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PornstarGridCard(
    star: VaultPornstarItem,
    imageLoader: ImageLoader,
    isSaved: Boolean,
    onToggleSave: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    Card(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A1A))
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(ctx)
                    .data(star.avatarUrl)
                    .size(360, 480)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = star.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))
                        )
                    )
            )
            if (star.rankText.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xFFFF9000),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = star.rankText,
                        color = Color.Black,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }
            Surface(
                onClick = onToggleSave,
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(30.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isSaved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "Lưu Pornstar",
                        tint = if (isSaved) TubeCrimson else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                Text(
                    text = star.name,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (star.videoCountText.isNotEmpty()) {
                    Text(
                        text = star.videoCountText,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun VaultVideoCard(
    item: VaultVideoItem,
    imageLoader: ImageLoader,
    isBookmarked: Boolean,
    onToggleBookmark: () -> Unit,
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
                    imageLoader = imageLoader,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    onClick = onToggleBookmark,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.6f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            contentDescription = "Đánh dấu video",
                            tint = if (isBookmarked) Color(0xFFFF9000) else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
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

@Composable
private fun VaultPasscodeGateScreen(
    onUnlocked: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val hasExistingPin = remember { VaultPasscodeManager.hasPasscode(context) }

    var firstSetupPin by remember { mutableStateOf<String?>(null) }
    var enteredPin by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    BackHandler { onCancel() }

    fun submitDigit(d: String) {
        if (enteredPin.length >= 4) return
        errorText = null
        val updated = enteredPin + d
        enteredPin = updated

        if (updated.length == 4) {
            if (hasExistingPin) {
                if (VaultPasscodeManager.verifyPasscode(context, updated)) {
                    onUnlocked()
                } else {
                    errorText = "Mã PIN không đúng, vui lòng thử lại."
                    enteredPin = ""
                }
            } else {
                val first = firstSetupPin
                if (first == null) {
                    firstSetupPin = updated
                    enteredPin = ""
                } else if (first == updated) {
                    VaultPasscodeManager.setPasscode(context, updated)
                    onUnlocked()
                } else {
                    errorText = "Mã PIN xác nhận không khớp, hãy nhập lại từ đầu."
                    firstSetupPin = null
                    enteredPin = ""
                }
            }
        }
    }

    val headline = when {
        hasExistingPin -> "Xác thực mã PIN"
        firstSetupPin == null -> "Tạo mã PIN riêng tư (4 số)"
        else -> "Nhập lại mã PIN để xác nhận"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E0E))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Filled.Lock,
            contentDescription = null,
            tint = Color(0xFFFF9000),
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = headline,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(18.dp))

        // 4 PIN dots
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(4) { idx ->
                val filled = idx < enteredPin.length
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (filled) Color(0xFFFF9000) else Color.White.copy(alpha = 0.22f))
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = errorText ?: " ",
            color = TubeCrimson,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(20.dp))

        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("Hủy", "0", "DEL")
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    row.forEach { key ->
                        Surface(
                            onClick = {
                                when (key) {
                                    "Hủy" -> onCancel()
                                    "DEL" -> if (enteredPin.isNotEmpty()) enteredPin = enteredPin.dropLast(1)
                                    else -> submitDigit(key)
                                }
                            },
                            shape = CircleShape,
                            color = Color(0xFF1F1F1F),
                            modifier = Modifier.size(66.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                when (key) {
                                    "DEL" -> Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                                        contentDescription = "Xóa",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    "Hủy" -> Text(
                                        text = "Hủy",
                                        color = Color.White.copy(alpha = 0.75f),
                                        fontSize = 13.sp
                                    )
                                    else -> Text(
                                        text = key,
                                        color = Color.White,
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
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
private fun VaultDnsSettingsDialog(
    selectedProvider: VaultDnsProvider,
    antiDpiEnabled: Boolean,
    onSelectProvider: (VaultDnsProvider) -> Unit,
    onToggleAntiDpi: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var isTesting by remember { mutableStateOf(false) }
    var diagResult by remember { mutableStateOf<VaultNetworkDiagnostic?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("US DNS & Chống chặn DPI") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Chống chặn DPI (Phân mảnh TLS SNI)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Vượt chặn nhà mạng Viettel/VNPT/FPT mà không cần bật VPN ngoài",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = antiDpiEnabled,
                        onCheckedChange = onToggleAntiDpi
                    )
                }

                HorizontalDivider()

                Text(
                    text = "Chọn máy chủ DNS-over-HTTPS (US):",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                VaultDnsProvider.entries.forEach { prov ->
                    val selected = prov == selectedProvider
                    Surface(
                        onClick = { onSelectProvider(prov) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (selected) "${prov.displayName} ✓" else prov.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isTesting = true
                            diagResult = VaultNetworkClient.runConnectionDiagnostic()
                            isTesting = false
                        }
                    },
                    enabled = !isTesting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang kiểm tra kết nối trực tiếp...")
                    } else {
                        Text("Kiểm tra kết nối ngay")
                    }
                }

                diagResult?.let { diag ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (diag.success) TubeEmerald.copy(alpha = 0.14f) else TubeCrimson.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = diag.message,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (diag.success) TubeEmerald else TubeCrimson
                            )
                            Text(
                                text = "DNS: ${diag.providerUsed} · IP: ${diag.resolvedIp} · ${diag.latencyMs}ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}

@Composable
private fun ChangePinDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Đổi mã PIN riêng tư") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = currentPin,
                    onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) currentPin = it },
                    label = { Text("Mã PIN hiện tại (4 số)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) newPin = it },
                    label = { Text("Mã PIN mới (4 số)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) confirmPin = it },
                    label = { Text("Xác nhận mã PIN mới") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                statusMsg?.let {
                    Text(it, color = TubeCrimson, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        newPin.length != 4 -> statusMsg = "Mã PIN mới phải gồm đúng 4 chữ số."
                        newPin != confirmPin -> statusMsg = "Mã PIN xác nhận không khớp."
                        !VaultPasscodeManager.changePasscode(context, currentPin, newPin) ->
                            statusMsg = "Mã PIN hiện tại không đúng."
                        else -> onDismiss()
                    }
                }
            ) {
                Text("Lưu PIN mới")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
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
