package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.example.R
import com.example.model.CategoryTab
import com.example.model.DomainSyncState
import com.example.model.HomeFeed
import com.example.model.MediaItem
import com.example.ui.UiState
import com.example.ui.components.DomainStatusPill
import com.example.ui.components.LarozaErrorState
import com.example.ui.components.LarozaLoadingState
import com.example.ui.components.MediaPosterCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonRose
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.SubtleBorder

@Composable
fun HomeScreen(
    homeState: UiState<HomeFeed>,
    selectedCategory: CategoryTab?,
    categoryItemsState: UiState<List<MediaItem>>,
    syncState: DomainSyncState,
    onSelectCategory: (CategoryTab) -> Unit,
    onOpenDetail: (MediaItem) -> Unit,
    onOpenMirrorSync: () -> Unit,
    onRefresh: () -> Unit,
    onAutoDiscover: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBackground)
    ) {
        HomeTopHeader(
            syncState = syncState,
            onOpenMirrorSync = onOpenMirrorSync,
            onRefresh = onRefresh
        )

        when (homeState) {
            is UiState.Loading -> {
                LarozaLoadingState(message = "Connecting to Laroza…")
            }

            is UiState.Error -> {
                LarozaErrorState(
                    message = homeState.message,
                    onRetry = onRefresh,
                    onAutoDiscover = onAutoDiscover
                )
            }

            is UiState.Success -> {
                val feed = homeState.data
                CategoryChipsBar(
                    categories = feed.categories,
                    selected = selectedCategory,
                    onSelect = onSelectCategory
                )

                val isAllTab = selectedCategory == null ||
                    selectedCategory.id == "all" ||
                    selectedCategory.pathOrUrl == "/"

                if (isAllTab) {
                    HomeFeedBody(
                        feed = feed,
                        onOpenDetail = onOpenDetail
                    )
                } else {
                    CategoryGridBody(
                        categoryLabel = selectedCategory?.label.orEmpty(),
                        state = categoryItemsState,
                        onOpenDetail = onOpenDetail,
                        onRetry = { selectedCategory?.let(onSelectCategory) },
                        onAutoDiscover = onAutoDiscover
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTopHeader(
    syncState: DomainSyncState,
    onOpenMirrorSync: () -> Unit,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_laroza_logo_1796201741413),
                contentDescription = "Laroza crest",
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop
            )
            Column {
                Text(
                    text = "LAROZA",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "STREAMING",
                    style = MaterialTheme.typography.labelSmall,
                    color = CrimsonRose
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            DomainStatusPill(
                syncState = syncState,
                onClick = onOpenMirrorSync
            )
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_refresh_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh catalog",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CategoryChipsBar(
    categories: List<CategoryTab>,
    selected: CategoryTab?,
    onSelect: (CategoryTab) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(categories, key = { it.id }) { tab ->
            val isSelected = selected?.id == tab.id
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(tab) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("category_chip_${tab.id}"),
                label = {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = CrimsonRose,
                    selectedLabelColor = Color.White,
                    containerColor = ObsidianSurfaceElevated,
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isSelected,
                    borderColor = SubtleBorder,
                    selectedBorderColor = CrimsonRose
                )
            )
        }
    }
}

@Composable
private fun HomeFeedBody(
    feed: HomeFeed,
    onOpenDetail: (MediaItem) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val gridColumns = when {
            maxWidth >= 900.dp -> 5
            maxWidth >= 600.dp -> 3
            else -> 2
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            if (feed.featured.isNotEmpty()) {
                item {
                    HeroPager(
                        items = feed.featured,
                        onOpenDetail = onOpenDetail
                    )
                }
            }

            if (feed.latestEpisodes.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Latest Series & Episodes",
                        icon = Icons.Rounded.Tv
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(feed.latestEpisodes, key = { "ep_${it.id}" }) { item ->
                            MediaPosterCard(
                                item = item,
                                onClick = { onOpenDetail(item) },
                                modifier = Modifier.width(148.dp)
                            )
                        }
                    }
                }
            }

            if (feed.latestMovies.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Featured Movies",
                        icon = Icons.Rounded.Movie
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(feed.latestMovies, key = { "mov_${it.id}" }) { item ->
                            MediaPosterCard(
                                item = item,
                                onClick = { onOpenDetail(item) },
                                modifier = Modifier.width(148.dp)
                            )
                        }
                    }
                }
            }

            if (feed.trending.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Trending on Laroza",
                        icon = Icons.Rounded.LocalFireDepartment
                    )
                }
                val rows = feed.trending.chunked(gridColumns)
                items(rows) { rowItems ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowItems.forEach { item ->
                            MediaPosterCard(
                                item = item,
                                onClick = { onOpenDetail(item) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(gridColumns - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroPager(
    items: List<MediaItem>,
    onOpenDetail: (MediaItem) -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { items.size })

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp
        ) { page ->
            val item = items[page]
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable { onOpenDetail(item) }
                    .testTag("hero_card_${item.id}"),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, SubtleBorder)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    SubcomposeAsyncImage(
                        model = item.posterUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        error = {
                            Image(
                                painter = painterResource(id = R.drawable.img_cinema_backdrop_1796201771199),
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        ObsidianBackground.copy(alpha = 0.15f),
                                        ObsidianBackground.copy(alpha = 0.45f),
                                        ObsidianBackground.copy(alpha = 0.96f)
                                    )
                                )
                            )
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = ChampagneGold.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = if (item.isSeries) "SERIES" else "FEATURED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChampagneGold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            if (item.badge.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = CrimsonRose
                                ) {
                                    Text(
                                        text = item.badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }

                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Button(
                            onClick = { onOpenDetail(item) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("hero_watch_button_${item.id}"),
                            colors = ButtonDefaults.buttonColors(containerColor = CrimsonRose),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Watch Now", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        // Pager indicator dots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(items.size) { idx ->
                val active = pagerState.currentPage == idx
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .height(6.dp)
                        .width(if (active) 20.dp else 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (active) CrimsonRose else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        )
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    icon: ImageVector
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = CrimsonRose,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun CategoryGridBody(
    categoryLabel: String,
    state: UiState<List<MediaItem>>,
    onOpenDetail: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    onAutoDiscover: () -> Unit
) {
    when (state) {
        is UiState.Loading -> LarozaLoadingState(message = "Loading $categoryLabel…")
        is UiState.Error -> LarozaErrorState(
            message = state.message,
            onRetry = onRetry,
            onAutoDiscover = onAutoDiscover
        )
        is UiState.Success -> {
            val items = state.data
            if (items.isEmpty()) {
                LarozaErrorState(
                    message = "No titles found in $categoryLabel on this mirror.",
                    onRetry = onRetry,
                    onAutoDiscover = onAutoDiscover
                )
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val cols = when {
                        maxWidth >= 900.dp -> 5
                        maxWidth >= 600.dp -> 3
                        else -> 2
                    }
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(items.chunked(cols)) { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                rowItems.forEach { item ->
                                    MediaPosterCard(
                                        item = item,
                                        onClick = { onOpenDetail(item) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(cols - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
