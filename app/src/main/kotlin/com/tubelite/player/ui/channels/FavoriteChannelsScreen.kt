package com.tubelite.player.ui.channels

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtChannelSearchResult
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.ui.components.FeedVideoCard
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.launch

@Composable
fun FavoriteChannelsScreen(
    onOpenVideo: (YtVideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val favorites by TubeStorageRepository.favoriteChannels.collectAsState()

    var channelSearchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<YtChannelSearchResult>>(emptyList()) }
    var isSearchingChannels by remember { mutableStateOf(false) }

    var selectedChannelUrl by remember { mutableStateOf<String?>(null) }
    var feedVideos by remember { mutableStateOf<List<YtVideoItem>>(emptyList()) }
    var isLoadingFeed by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf<String?>(null) }

    fun reloadFeed() {
        if (favorites.isEmpty()) {
            feedVideos = emptyList()
            feedError = null
            return
        }
        scope.launch {
            isLoadingFeed = true
            feedError = null
            val targetUrl = selectedChannelUrl
            val res = if (targetUrl != null) {
                YouTubeExtractorService.loadChannelVideos(targetUrl)
            } else {
                YouTubeExtractorService.loadFavoritesCombinedFeed(favorites)
            }
            res.onSuccess { feedVideos = it }
                .onFailure { feedError = it.message ?: "Không thể tải video của kênh" }
            isLoadingFeed = false
        }
    }

    LaunchedEffect(favorites.size, selectedChannelUrl) {
        if (selectedChannelUrl != null && favorites.none { it.channelUrl == selectedChannelUrl }) {
            selectedChannelUrl = null
        }
        reloadFeed()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Kênh yêu thích (${favorites.size})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Lưu cục bộ không cần đăng nhập Google",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (favorites.isNotEmpty()) {
                IconButton(onClick = { reloadFeed() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Tải lại video mới")
                }
            }
        }

        // Channel search input to find & add favorite channels easily
        OutlinedTextField(
            value = channelSearchQuery,
            onValueChange = { channelSearchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Tìm tên kênh YouTube để thêm vào yêu thích...") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (channelSearchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            channelSearchQuery = ""
                            searchResults = emptyList()
                            focusManager.clearFocus()
                        }
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Xóa")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    val q = channelSearchQuery.trim()
                    if (q.isNotEmpty()) {
                        focusManager.clearFocus()
                        scope.launch {
                            isSearchingChannels = true
                            searchResults = YouTubeExtractorService.searchChannels(q).getOrDefault(emptyList())
                            isSearchingChannels = false
                        }
                    }
                }
            )
        )

        if (isSearchingChannels) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
            }
        } else if (searchResults.isNotEmpty()) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Kết quả tìm kênh",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        IconButton(onClick = { searchResults = emptyList() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Đóng", modifier = Modifier.size(18.dp))
                        }
                    }
                    searchResults.take(5).forEach { ch ->
                        val isFav = favorites.any { it.channelUrl == ch.channelUrl }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AsyncImage(
                                model = ch.avatarUrl,
                                contentDescription = ch.channelName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ch.channelName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (ch.subscriberText.isNotBlank()) {
                                    Text(
                                        text = ch.subscriberText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (isFav) {
                                OutlinedButton(
                                    onClick = { TubeStorageRepository.removeFavoriteChannel(ch.channelUrl) }
                                ) {
                                    Icon(
                                        Icons.Filled.Favorite,
                                        contentDescription = null,
                                        tint = TubeCrimson,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Đã lưu")
                                }
                            } else {
                                Button(
                                    onClick = {
                                        TubeStorageRepository.toggleFavoriteChannel(
                                            ch.channelUrl,
                                            ch.channelName,
                                            ch.avatarUrl,
                                            ch.subscriberText
                                        )
                                    }
                                ) {
                                    Icon(
                                        Icons.Filled.FavoriteBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Theo dõi")
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }

        // Favorite channel chips filter
        if (favorites.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "all_channels") {
                    FilterChip(
                        selected = selectedChannelUrl == null,
                        onClick = { selectedChannelUrl = null },
                        label = { Text("Tất cả kênh") }
                    )
                }
                items(favorites, key = { it.channelUrl }) { ch ->
                    FilterChip(
                        selected = selectedChannelUrl == ch.channelUrl,
                        onClick = {
                            selectedChannelUrl = if (selectedChannelUrl == ch.channelUrl) null else ch.channelUrl
                        },
                        label = { Text(ch.channelName, maxLines = 1) },
                        trailingIcon = if (selectedChannelUrl == ch.channelUrl) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Bỏ theo dõi",
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { TubeStorageRepository.removeFavoriteChannel(ch.channelUrl) }
                                )
                            }
                        } else null
                    )
                }
            }
        }

        // Feed from favorite channels
        when {
            favorites.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Chưa có kênh yêu thích nào.\nHãy tìm tên kênh ở ô trên hoặc bấm nút \"Theo dõi\" ngay khi đang xem video!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
            isLoadingFeed -> {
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
                        CircularProgressIndicator()
                        Text(
                            text = "Đang tải video mới từ kênh yêu thích...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            feedError != null -> {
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
                        Text(feedError ?: "Lỗi tải kênh", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = { reloadFeed() }) { Text("Thử lại") }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(feedVideos, key = { it.url }) { video ->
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
