package com.example

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.LarozaViewModel
import com.example.ui.UiState
import com.example.ui.screens.DetailScreen
import com.example.ui.screens.DomainSyncScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlayerScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.theme.CrimsonRose
import com.example.ui.theme.LarozaTheme
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated

private object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val LIBRARY = "library"
    const val SYNC = "sync"
    const val DETAIL = "detail/{encodedUrl}"
    const val PLAYER = "player"

    fun detail(url: String): String = "detail/${Uri.encode(url)}"
}

private data class TopDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val TOP_DESTINATIONS = listOf(
    TopDestination(Routes.HOME, "Home", Icons.Rounded.Home, Icons.Outlined.Home),
    TopDestination(Routes.SEARCH, "Search", Icons.Rounded.Search, Icons.Outlined.Search),
    TopDestination(Routes.LIBRARY, "Library", Icons.Rounded.Bookmarks, Icons.Outlined.Bookmarks),
    TopDestination(Routes.SYNC, "Domain Sync", Icons.Rounded.Sync, Icons.Outlined.Sync)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LarozaTheme {
                LarozaApp()
            }
        }
    }
}

@Composable
fun LarozaApp(
    viewModel: LarozaViewModel = viewModel()
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val currentRoute = currentDestination?.route.orEmpty()

    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val homeState by viewModel.homeState.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val categoryItemsState by viewModel.categoryItemsState.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val detailState by viewModel.detailState.collectAsStateWithLifecycle()
    val savedItems by viewModel.savedItems.collectAsStateWithLifecycle()
    val watchHistory by viewModel.watchHistory.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val activeServers by viewModel.activeServers.collectAsStateWithLifecycle()
    val activePlayerTitle by viewModel.activePlayerTitle.collectAsStateWithLifecycle()
    val activeServer by viewModel.activeServer.collectAsStateWithLifecycle()

    val showTopLevelNav = currentRoute in setOf(Routes.HOME, Routes.SEARCH, Routes.LIBRARY, Routes.SYNC)

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = ObsidianBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (showTopLevelNav && !useNavRail) {
                    NavigationBar(
                        containerColor = ObsidianSurface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        TOP_DESTINATIONS.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                modifier = Modifier.testTag("nav_${dest.route}"),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    selectedTextColor = CrimsonRose,
                                    indicatorColor = CrimsonRose,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelNav && useNavRail) {
                    NavigationRail(
                        containerColor = ObsidianSurface,
                        modifier = Modifier.statusBarsPadding()
                    ) {
                        TOP_DESTINATIONS.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                modifier = Modifier.testTag("rail_${dest.route}"),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    selectedTextColor = CrimsonRose,
                                    indicatorColor = ObsidianSurfaceElevated,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = Routes.HOME,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(Routes.HOME) {
                        HomeScreen(
                            homeState = homeState,
                            selectedCategory = selectedCategory,
                            categoryItemsState = categoryItemsState,
                            syncState = syncState,
                            onSelectCategory = viewModel::selectCategory,
                            onOpenDetail = { item ->
                                navController.navigate(Routes.detail(item.pageUrl))
                            },
                            onOpenMirrorSync = { navigateTopLevel(Routes.SYNC) },
                            onRefresh = viewModel::loadHomeFeed,
                            onAutoDiscover = viewModel::forceAutoLinkDomain,
                            modifier = Modifier.statusBarsPadding()
                        )
                    }

                    composable(Routes.SEARCH) {
                        SearchScreen(
                            query = searchQuery,
                            searchState = searchState,
                            onQueryChange = viewModel::updateSearchQuery,
                            onSubmitSearch = viewModel::runSearch,
                            onOpenDetail = { item ->
                                navController.navigate(Routes.detail(item.pageUrl))
                            },
                            onAutoDiscover = viewModel::forceAutoLinkDomain,
                            modifier = Modifier.statusBarsPadding()
                        )
                    }

                    composable(Routes.LIBRARY) {
                        LibraryScreen(
                            savedItems = savedItems,
                            watchHistory = watchHistory,
                            onOpenDetail = { item ->
                                navController.navigate(Routes.detail(item.pageUrl))
                            },
                            onClearHistory = viewModel::clearHistory,
                            modifier = Modifier.statusBarsPadding()
                        )
                    }

                    composable(Routes.SYNC) {
                        DomainSyncScreen(
                            syncState = syncState,
                            onForceAutoLink = viewModel::forceAutoLinkDomain,
                            modifier = Modifier.statusBarsPadding()
                        )
                    }

                    composable(
                        route = Routes.DETAIL,
                        arguments = listOf(navArgument("encodedUrl") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val encodedUrl = backStackEntry.arguments?.getString("encodedUrl").orEmpty()
                        val pageUrl = Uri.decode(encodedUrl)

                        LaunchedEffect(pageUrl) {
                            viewModel.loadDetail(pageUrl)
                        }

                        // detailState is shared across back-stack entries; never show another title's data here.
                        val stateForThisPage = when (val st = detailState) {
                            is UiState.Success ->
                                if (viewModel.isSamePage(st.data.pageUrl, pageUrl)) st else UiState.Loading
                            else -> st
                        }
                        val currentDetailUrl = (stateForThisPage as? UiState.Success)?.data?.pageUrl ?: pageUrl
                        val isBookmarked = remember(savedItems, currentDetailUrl) {
                            val key = viewModel.bookmarkKey(currentDetailUrl)
                            savedItems.any { viewModel.bookmarkKey(it.pageUrl) == key }
                        }

                        DetailScreen(
                            detailState = stateForThisPage,
                            isBookmarked = isBookmarked,
                            onBack = { navController.popBackStack() },
                            onToggleBookmark = viewModel::toggleBookmark,
                            onPlayServer = { detail, server ->
                                viewModel.startPlayback(
                                    title = detail.title,
                                    posterUrl = detail.posterUrl,
                                    pageUrl = detail.pageUrl,
                                    servers = detail.servers,
                                    selectedServer = server
                                )
                                navController.navigate(Routes.PLAYER)
                            },
                            onOpenEpisode = { ep ->
                                navController.navigate(Routes.detail(ep.pageUrl))
                            },
                            onRetry = { viewModel.loadDetail(pageUrl, force = true) },
                            onAutoDiscover = viewModel::forceAutoLinkDomain
                        )
                    }

                    composable(Routes.PLAYER) {
                        PlayerScreen(
                            title = activePlayerTitle,
                            playerState = playerState,
                            servers = activeServers,
                            activeServer = activeServer,
                            onSelectServer = viewModel::selectPlaybackServer,
                            onRetry = viewModel::retryPlayback,
                            onPlaybackError = viewModel::reportPlaybackError,
                            onBack = { navController.popBackStack() },
                            onAutoDiscover = viewModel::forceAutoLinkDomain
                        )
                    }
                }
            }
        }
    }
}
