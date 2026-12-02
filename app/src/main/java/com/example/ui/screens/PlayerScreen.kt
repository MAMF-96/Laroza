package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.example.data.LarozaDomainResolver
import com.example.model.PlayableStream
import com.example.model.WatchServer
import com.example.ui.UiState
import com.example.ui.components.LarozaErrorState
import com.example.ui.components.LarozaLoadingState
import com.example.ui.theme.CrimsonRose
import com.example.ui.theme.EmeraldLinked
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianSurfaceElevated
import java.io.ByteArrayInputStream
import java.net.URI

private val BLOCKED_AD_DOMAINS = listOf(
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "adservice.google",
    "popads.net",
    "popcash.net",
    "propellerads",
    "adsterra",
    "onclickalgo",
    "juicyads",
    "exoclick",
    "trafficjunky",
    "mgid.com",
    "taboola.com",
    "outbrain.com",
    "acscdn.com",
    "bet365",
    "1xbet"
)

@Composable
fun PlayerScreen(
    title: String,
    playerState: UiState<PlayableStream>,
    servers: List<WatchServer>,
    activeServer: WatchServer?,
    onSelectServer: (WatchServer) -> Unit,
    onRetry: () -> Unit,
    onPlaybackError: (String) -> Unit,
    onBack: () -> Unit,
    onAutoDiscover: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Player state lives only in the ViewModel; after process death there is nothing to play.
    LaunchedEffect(servers.isEmpty()) {
        if (servers.isEmpty()) onBack()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Top minimal cinema control strip (NOT a browser URL bar)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianBackground)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = ObsidianSurfaceElevated
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("player_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Exit player",
                        tint = Color.White
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title.ifBlank { "Laroza Player" },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = EmeraldLinked,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                    Text(
                        text = "Ad & Redirect Shield Active",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldLinked
                    )
                }
            }
        }

        if (servers.size > 1) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianBackground),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(servers) { index, server ->
                    val isSelected = server.url == activeServer?.url
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectServer(server) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("player_server_chip_$index"),
                        label = { Text(server.name, style = MaterialTheme.typography.labelLarge) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CrimsonRose,
                            selectedLabelColor = Color.White,
                            containerColor = ObsidianSurfaceElevated
                        )
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black)
        ) {
            when (playerState) {
                is UiState.Loading -> {
                    LarozaLoadingState(message = "Resolving Laroza stream…")
                }

                is UiState.Error -> {
                    LarozaErrorState(
                        message = playerState.message,
                        onRetry = onRetry,
                        onAutoDiscover = onAutoDiscover
                    )
                }

                is UiState.Success -> {
                    when (val stream = playerState.data) {
                        is PlayableStream.DirectMedia -> {
                            NativeExoPlayerView(
                                streamUrl = stream.streamUrl,
                                referer = stream.referer,
                                onError = onPlaybackError,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        is PlayableStream.LockedEmbed -> {
                            LockedEmbedPlayerView(
                                embedUrl = stream.embedUrl,
                                referer = stream.referer,
                                onError = onPlaybackError,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun NativeExoPlayerView(
    streamUrl: String,
    referer: String,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnError by rememberUpdatedState(onError)
    val exoPlayer = remember(streamUrl, referer) {
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(LarozaDomainResolver.USER_AGENT)
            .setDefaultRequestProperties(mapOf("Referer" to referer))
            .setAllowCrossProtocolRedirects(true)

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                setMediaItem(ExoMediaItem.fromUri(streamUrl))
                prepare()
                playWhenReady = true
            }
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val errorListener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                currentOnError("Playback failed (${error.errorCodeName}). Try another server.")
            }
        }
        // Pause when the app goes to the background; resume on return.
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> exoPlayer.pause()
                Lifecycle.Event.ON_START -> exoPlayer.play()
                else -> Unit
            }
        }
        exoPlayer.addListener(errorListener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(errorListener)
            exoPlayer.release()
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = exoPlayer
                useController = true
                setBackgroundColor(AndroidColor.BLACK)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { view ->
            if (view.player !== exoPlayer) {
                view.player = exoPlayer
            }
        },
        modifier = modifier.testTag("native_exoplayer_view")
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LockedEmbedPlayerView(
    embedUrl: String,
    referer: String,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val embedHost = remember(embedUrl) {
        runCatching { URI(embedUrl).host.orEmpty().lowercase() }.getOrDefault("")
    }
    val currentOnError by rememberUpdatedState(onError)
    val lifecycleOwner = LocalLifecycleOwner.current
    val webViewRef = remember { arrayOfNulls<WebView>(1) }

    LaunchedEffect(embedHost) {
        if (embedHost.isBlank()) currentOnError("Invalid embed URL from server.")
    }
    if (embedHost.isBlank()) return

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> webViewRef[0]?.onPause()
                Lifecycle.Event.ON_START -> webViewRef[0]?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                webViewRef[0] = this
                setBackgroundColor(AndroidColor.BLACK)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    // Embeds never need local file/content access (defaults to true below API 30).
                    allowFileAccess = false
                    allowContentAccess = false
                    userAgentString = LarozaDomainResolver.USER_AGENT
                }

                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val host = request?.url?.host.orEmpty().lowercase()
                        // Strictly block navigation away from the embed host or Laroza
                        val isAllowed = host == embedHost || host.contains("laroza")
                        return !isAllowed
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val url = request?.url?.toString()?.lowercase().orEmpty()
                        if (BLOCKED_AD_DOMAINS.any { url.contains(it) }) {
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                ByteArrayInputStream(ByteArray(0))
                            )
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame == true) {
                            currentOnError("Embed failed to load: ${error?.description ?: "network error"}")
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        if (request?.isForMainFrame == true) {
                            currentOnError("Embed server returned HTTP ${errorResponse?.statusCode}.")
                        }
                    }
                }

                // Track the URL we requested; embed hosts redirect, so webView.url != embedUrl later.
                tag = embedUrl
                loadUrl(embedUrl, mapOf("Referer" to referer))
            }
        },
        update = { webView ->
            if (webView.tag != embedUrl) {
                webView.tag = embedUrl
                webView.loadUrl(embedUrl, mapOf("Referer" to referer))
            }
        },
        onRelease = { webView ->
            webViewRef[0] = null
            webView.stopLoading()
            webView.destroy()
        },
        modifier = modifier.testTag("locked_embed_player_view")
    )
}
