package com.tubelite.player.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tubelite.player.BuildConfig
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.ota.OtaUiState
import com.tubelite.player.ota.OtaUpdateManager
import com.tubelite.player.ui.components.FeedVideoCard
import com.tubelite.player.ui.components.ShortVerticalCard
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeFeedScreen(
    barsVisible: Boolean,
    onBarsVisibleChange: (Boolean) -> Unit,
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenSettingsTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val history by TubeStorageRepository.watchHistory.collectAsState()
    val otaState by OtaUpdateManager.uiState.collectAsState()

    var selectedCategory by remember { mutableStateOf(YouTubeExtractorService.categories.first()) }
    var searchQuery by remember { mutableStateOf("") }
    var activeSearchTerm by remember { mutableStateOf<String?>(null) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var videos by remember { mutableStateOf<List<YtVideoItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val resumeCandidate = remember(history) {
        history.firstOrNull { entry ->
            entry.lastPositionMs >= 5_000L &&
                (entry.durationSeconds <= 0L || entry.progressFraction < 0.96f)
        }
    }

    LaunchedEffect(selectedCategory, activeSearchTerm) {
        isLoading = true
        errorMsg = null
        val term = activeSearchTerm
        val res = if (!term.isNullOrBlank()) {
            YouTubeExtractorService.searchVideos(term)
        } else {
            YouTubeExtractorService.loadCategoryFeed(selectedCategory)
        }
        res.onSuccess { list ->
            videos = list
            if (list.isEmpty()) errorMsg = "Không tìm thấy video phù hợp."
        }.onFailure { err ->
            errorMsg = err.message ?: "Không thể tải danh sách video."
        }
        isLoading = false
    }

    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.length < 2 || q == activeSearchTerm) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(350)
        suggestions = YouTubeExtractorService.getSearchSuggestions(q)
    }

    BackHandler(enabled = activeSearchTerm != null) {
        activeSearchTerm = null
        searchQuery = ""
    }

    val nestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -48f) onBarsVisibleChange(false)
                else if (available.y > 48f) onBarsVisibleChange(true)
                return Offset.Zero
            }
        }
    }

    val isShortsGridMode = activeSearchTerm == null && selectedCategory.id == "shorts"

    Column(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedScroll)
    ) {
        AnimatedVisibility(
            visible = barsVisible,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Sleek, slim 38dp search pill to maximize video viewing area
                Surface(
                    shape = RoundedCornerShape(19.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Tìm kiếm trên TubeLite v${BuildConfig.VERSION_NAME}...",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.5.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        if (searchQuery.isNotBlank()) {
                                            activeSearchTerm = searchQuery.trim()
                                            suggestions = emptyList()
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
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable {
                                        searchQuery = ""
                                        activeSearchTerm = null
                                        suggestions = emptyList()
                                        focusManager.clearFocus()
                                    }
                            )
                        }
                    }
                }

                if (suggestions.isNotEmpty()) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            suggestions.forEachIndexed { idx, s ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            searchQuery = s
                                            activeSearchTerm = s
                                            suggestions = emptyList()
                                            focusManager.clearFocus()
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = s,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (idx < suggestions.lastIndex) HorizontalDivider()
                            }
                        }
                    }
                }

                // Compact 30dp category pill tabs (including Shorts, Phim mới, Xuyên không)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(YouTubeExtractorService.categories, key = { it.id }) { cat ->
                        val selected = activeSearchTerm == null && selectedCategory.id == cat.id
                        val isShortsChip = cat.id == "shorts"
                        Surface(
                            onClick = {
                                activeSearchTerm = null
                                searchQuery = ""
                                suggestions = emptyList()
                                selectedCategory = cat
                            },
                            shape = RoundedCornerShape(15.dp),
                            color = when {
                                selected && isShortsChip -> TubeCrimson
                                selected -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            border = if (selected) null else BorderStroke(
                                0.8.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 11.dp)
                            ) {
                                Text(
                                    text = cat.label,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = when {
                                        selected && isShortsChip -> MaterialTheme.colorScheme.onPrimary
                                        selected -> MaterialTheme.colorScheme.onPrimaryContainer
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1
                                )
                            }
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
                    CircularProgressIndicator()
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
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isLoading = true
                                    errorMsg = null
                                    val term = activeSearchTerm
                                    val res = if (!term.isNullOrBlank()) {
                                        YouTubeExtractorService.searchVideos(term)
                                    } else {
                                        YouTubeExtractorService.loadCategoryFeed(selectedCategory)
                                    }
                                    res.onSuccess { videos = it }
                                        .onFailure { errorMsg = it.message ?: "Lỗi kết nối" }
                                    isLoading = false
                                }
                            }
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Thử lại")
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
                    verticalArrangement = Arrangement.spacedBy(if (isShortsGridMode) 8.dp else 10.dp)
                ) {
                    val pendingUpdate = (otaState as? OtaUiState.UpdateAvailable)?.release
                        ?: (otaState as? OtaUiState.ReadyToInstall)?.release
                    if (pendingUpdate != null) {
                        item(key = "ota_banner") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenSettingsTab() },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = TubeEmerald.copy(alpha = 0.16f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Có bản TubeLite mới v${pendingUpdate.versionName} — chạm để cập nhật OTA!",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TubeEmerald,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    if (activeSearchTerm == null && !isShortsGridMode && resumeCandidate != null) {
                        item(key = "resume_banner") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onOpenVideo(
                                            YtVideoItem(
                                                url = resumeCandidate.url,
                                                title = resumeCandidate.title,
                                                channelName = resumeCandidate.channelName,
                                                channelUrl = resumeCandidate.channelUrl,
                                                thumbnailUrl = resumeCandidate.thumbnailUrl,
                                                durationSeconds = resumeCandidate.durationSeconds,
                                                viewCount = -1L,
                                                uploadDateText = "",
                                                isLive = false
                                            )
                                        )
                                    },
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        tint = TubeCrimson,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Tiếp tục xem từ ${YouTubeExtractorService.formatDuration(resumeCandidate.lastPositionMs / 1000L)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = TubeCrimson
                                        )
                                        Text(
                                            text = resumeCandidate.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isShortsGridMode) {
                        val rows = videos.chunked(2)
                        items(rows, key = { pair -> pair.joinToString("|") { it.url } }) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ShortVerticalCard(
                                    item = pair[0],
                                    onClick = { onOpenVideo(pair[0]) },
                                    modifier = Modifier.weight(1f)
                                )
                                if (pair.size > 1) {
                                    ShortVerticalCard(
                                        item = pair[1],
                                        onClick = { onOpenVideo(pair[1]) },
                                        modifier = Modifier.weight(1f)
                                    )
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        items(videos, key = { it.url }) { video ->
                            FeedVideoCard(
                                item = video,
                                progressFraction = TubeStorageRepository.getProgressFraction(video.url),
                                onClick = { onOpenVideo(video) }
                            )
                        }
                    }
                }
            }
        }
    }
}
