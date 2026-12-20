package com.tubelite.player.ui.account

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tubelite.player.account.AccountPlatform
import com.tubelite.player.account.AccountSessionManager
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald

/**
 * Optional YouTube & TikTok Account Sign-In Card displayed inside Settings / History.
 */
@Composable
fun AccountSettingsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ytSignedIn by AccountSessionManager.isYouTubeSignedIn.collectAsState()
    val ytLabel by AccountSessionManager.youTubeLabel.collectAsState()
    val ttSignedIn by AccountSessionManager.isTikTokSignedIn.collectAsState()
    val ttUsername by AccountSessionManager.tikTokUsername.collectAsState()

    var activeLoginPlatform by remember { mutableStateOf<AccountPlatform?>(null) }
    var showLinkTikTokIdDialog by remember { mutableStateOf(false) }
    var draftTikTokId by remember { mutableStateOf("") }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AccountCircle,
                    contentDescription = null,
                    tint = TubeEmerald
                )
                Column {
                    Text(
                        text = "Tài khoản YouTube & TikTok (Tùy chọn)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Không bắt buộc đăng nhập — đăng nhập để cá nhân hóa nội dung của riêng bạn",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // YouTube row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayCircle,
                        contentDescription = null,
                        tint = TubeCrimson,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "YouTube",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (ytSignedIn) {
                                "Đã đăng nhập (${ytLabel.ifBlank { "Google" }})"
                            } else {
                                "Chưa đăng nhập (Đang xem ẩn danh)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ytSignedIn) TubeEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (ytSignedIn) {
                    TextButton(
                        onClick = {
                            AccountSessionManager.signOutYouTube(context)
                            feedbackMsg = "Đã đăng xuất tài khoản YouTube."
                        }
                    ) {
                        Text("Đăng xuất", color = TubeCrimson)
                    }
                } else {
                    OutlinedButton(onClick = { activeLoginPlatform = AccountPlatform.YOUTUBE }) {
                        Text("Đăng nhập")
                    }
                }
            }

            HorizontalDivider()

            // TikTok row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "TikTok",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = when {
                                ttSignedIn && ttUsername.isNotBlank() -> "Đã liên kết @$ttUsername"
                                ttSignedIn -> "Đã đăng nhập tài khoản TikTok"
                                else -> "Chưa đăng nhập (Đang xem ẩn danh)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ttSignedIn) TubeEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (ttSignedIn) {
                        TextButton(
                            onClick = {
                                draftTikTokId = ttUsername
                                showLinkTikTokIdDialog = true
                            }
                        ) {
                            Text("@ID")
                        }
                        TextButton(
                            onClick = {
                                AccountSessionManager.signOutTikTok(context)
                                feedbackMsg = "Đã đăng xuất tài khoản TikTok."
                            }
                        ) {
                            Text("Thoát", color = TubeCrimson)
                        }
                    } else {
                        TextButton(
                            onClick = {
                                draftTikTokId = ""
                                showLinkTikTokIdDialog = true
                            }
                        ) {
                            Text("Gắn @ID")
                        }
                        Spacer(modifier = Modifier.width(2.dp))
                        OutlinedButton(onClick = { activeLoginPlatform = AccountPlatform.TIKTOK }) {
                            Text("Đăng nhập")
                        }
                    }
                }
            }

            feedbackMsg?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = TubeEmerald
                )
            }
        }
    }

    activeLoginPlatform?.let { platform ->
        AccountLoginWebDialog(
            platform = platform,
            onSuccess = { msg ->
                feedbackMsg = msg
                activeLoginPlatform = null
            },
            onDismiss = { activeLoginPlatform = null }
        )
    }

    if (showLinkTikTokIdDialog) {
        AlertDialog(
            onDismissRequest = { showLinkTikTokIdDialog = false },
            title = { Text("Liên kết TikTok @ID") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Nhập TikTok ID của bạn (vd: @tenban) để xem nhanh danh sách video / trang cá nhân trong tab TikTok:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = draftTikTokId,
                        onValueChange = { draftTikTokId = it },
                        placeholder = { Text("vd: @ten_tiktok_cua_ban") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (AccountSessionManager.linkTikTokUsername(context, draftTikTokId)) {
                            feedbackMsg = "Đã liên kết TikTok @${AccountSessionManager.tikTokUsername.value}"
                        }
                        showLinkTikTokIdDialog = false
                    },
                    enabled = draftTikTokId.isNotBlank()
                ) {
                    Text("Lưu")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLinkTikTokIdDialog = false }) { Text("Hủy") }
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AccountLoginWebDialog(
    platform: AccountPlatform,
    onSuccess: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var progress by remember { mutableIntStateOf(0) }
    var alreadyCaptured by remember { mutableStateOf(false) }

    fun captureSessionIfPresent(forceFinish: Boolean): Boolean {
        if (alreadyCaptured) return true
        val cm = CookieManager.getInstance()
        val cookies = when (platform) {
            AccountPlatform.YOUTUBE -> {
                listOf("https://www.youtube.com", "https://m.youtube.com")
                    .mapNotNull { cm.getCookie(it) }
                    .maxByOrNull { it.length }
                    .orEmpty()
            }
            AccountPlatform.TIKTOK -> {
                listOf("https://www.tiktok.com", "https://m.tiktok.com")
                    .mapNotNull { cm.getCookie(it) }
                    .maxByOrNull { it.length }
                    .orEmpty()
            }
        }

        val isAuthed = when (platform) {
            AccountPlatform.YOUTUBE -> AccountSessionManager.hasYouTubeAuthCookies(cookies)
            AccountPlatform.TIKTOK -> AccountSessionManager.hasTikTokAuthCookies(cookies)
        }

        if (isAuthed || (forceFinish && cookies.isNotBlank())) {
            alreadyCaptured = true
            when (platform) {
                AccountPlatform.YOUTUBE -> {
                    AccountSessionManager.saveYouTubeSession(context, cookies, "Google / YouTube")
                    onSuccess("Đã đăng nhập YouTube thành công!")
                }
                AccountPlatform.TIKTOK -> {
                    AccountSessionManager.saveTikTokSession(context, cookies)
                    onSuccess("Đã đăng nhập TikTok thành công!")
                }
            }
            return true
        }
        return false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, contentDescription = "Đóng")
                            }
                            Text(
                                text = platform.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        TextButton(onClick = { captureSessionIfPresent(forceFinish = true) }) {
                            Text("Xong")
                        }
                    }
                }

                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                    )
                }

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    factory = { ctx ->
                        CookieManager.getInstance().setAcceptCookie(true)
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                // Standard mobile Chrome UA without `; wv` so Google & TikTok sign-in pages allow login cleanly
                                userAgentString =
                                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val u = url?.lowercase().orEmpty()
                                    val reachedHome = when (platform) {
                                        AccountPlatform.YOUTUBE -> u.contains("youtube.com") && !u.contains("accounts.google.com")
                                        AccountPlatform.TIKTOK -> u.contains("tiktok.com") && !u.contains("/login")
                                    }
                                    if (reachedHome) {
                                        captureSessionIfPresent(forceFinish = false)
                                    }
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }
                            loadUrl(platform.loginUrl)
                        }
                    }
                )
            }
        }
    }
}
