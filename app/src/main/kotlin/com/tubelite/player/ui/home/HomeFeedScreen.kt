package com.tubelite.player.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tubelite.player.BuildConfig
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.ota.OtaUiState
import com.tubelite.player.ota.OtaUpdateManager
import com.tubelite.player.ui.components.FeedVideoCard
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
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Tìm kiếm trên TubeLite v${BuildConfig.VERSION_NAME}...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    searchQuery = ""
                                    activeSearchTerm = null
                                    suggestions = emptyList()
                                    focusManager.clearFocus()
                                }
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Xóa")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (searchQuery.isNotBlank()) {
                                activeSearchTerm = searchQuery.trim()
                                suggestions = emptyList()
                                focusManager.clearFocus()
                            }
                        }
                    )
                )

                if (suggestions.isNotEmpty()) {
                    Card(
                        shape = RoundedCornerShape(14.dp),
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
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = s,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (idx < suggestions.lastIndex) HorizontalDivider()
                            }
                        }
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(YouTubeExtractorService.categories, key = { it.id }) { cat ->
                        FilterChip(
                            selected = activeSearchTerm == null && selectedCategory.id == cat.id,
                            onClick = {
                                activeSearchTerm = null
                                searchQuery = ""
                                suggestions = emptyList()
                                selectedCategory = cat
                            },
                            label = { Text(cat.label) }
                        )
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
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val pendingUpdate = (otaState as? OtaUiState.UpdateAvailable)?.release
                        ?: (otaState as? OtaUiState.ReadyToInstall)?.release
                    if (pendingUpdate != null) {
                        item(key = "ota_banner") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenSettingsTab() },
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = TubeEmerald.copy(alpha = 0.16f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Có bản TubeLite mới v${pendingUpdate.versionName} — chạm để cập nhật OTA!",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TubeEmerald,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    if (activeSearchTerm == null && resumeCandidate != null) {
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
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        tint = TubeCrimson,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Tiếp tục xem từ ${YouTubeExtractorService.formatDuration(resumeCandidate.lastPositionMs / 1000L)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = TubeCrimson
                                        )
                                        Text(
                                            text = resumeCandidate.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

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
