package com.example.data

import com.example.model.CategoryTab
import com.example.model.EpisodeItem
import com.example.model.HomeFeed
import com.example.model.MediaDetail
import com.example.model.MediaItem
import com.example.model.PlayableStream
import com.example.model.WatchServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class LarozaScraper(
    private val domainResolver: LarozaDomainResolver
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    init {
        // Mirrors only count as live when they serve titles this scraper can actually parse.
        domainResolver.contentValidator = { html, baseUrl ->
            runCatching { extractMediaCards(Jsoup.parse(html, baseUrl), baseUrl).size >= MIN_CARDS_FOR_VALID_MIRROR }
                .getOrDefault(false)
        }
    }

    /** HTTP 404/410 on a specific path: the page is gone, not the domain. Never triggers rediscovery. */
    class PageNotFoundException(message: String) : IOException(message)

    companion object {
        private const val MIN_CARDS_FOR_VALID_MIRROR = 3

        /** Listing pages that hold the newest titles (PHP Melody layout used by Laroza). */
        private val LATEST_LISTING_PATHS = listOf("/newvideos.php", "/newvideos1.php")

        private const val MEDIA_LINK_SELECTOR =
            "a[href*=watch.php], a[href*=video.php], a[href*=play.php], a[href*=vid=], " +
                "a[href*=/video/], a[href*=/watch/], a[href*=/episode/], a[href*=/movie/], a[href*=/movies/]"

        private val VIDEO_STREAM_REGEX = Pattern.compile(
            """["'](https?://[^"'\s<>]+\.(?:m3u8|mp4)(?:\?[^"'\s<>]*)?)["']""",
            Pattern.CASE_INSENSITIVE
        )

        private val EPISODE_NUMBER_REGEX = Pattern.compile(
            """(?:الحلقة|حلقة|Episode|Ep\.?|E)\s*(\d+)""",
            Pattern.CASE_INSENSITIVE
        )

        private val DEFAULT_CATEGORIES = listOf(
            CategoryTab("all", "All", "/"),
            CategoryTab("latest", "أحدث الإضافات", "/newvideos1.php"),
            CategoryTab("ramadan", "مسلسلات رمضان 2026", "/category.php?cat=ramadan-2026"),
            CategoryTab("arabic_series", "مسلسلات عربية", "/category.php?cat=arabic-series46"),
            CategoryTab("turkish_series", "مسلسلات تركية", "/category.php?cat=turkish-3isk-seriess47"),
            CategoryTab("arabic_movies", "أفلام عربي", "/category.php?cat=arabic-movies33"),
            CategoryTab("all_movies", "أفلام", "/category.php?cat=all_movies_13"),
            CategoryTab("indian_movies", "أفلام هندية", "/category.php?cat=indian-movies9"),
            CategoryTab("tv_programs", "برامج تلفزيونية", "/category.php?cat=tv-programs12")
        )
    }

    suspend fun fetchHomeFeed(): Result<HomeFeed> = withContext(Dispatchers.IO) {
        val activeDomain = domainResolver.syncState.value.activeDomain.ifBlank {
            domainResolver.resolveActiveDomain().getOrElse { return@withContext Result.failure(it) }
        }

        var feed = buildHomeFeed(activeDomain)
        val failedDomain = feed.exceptionOrNull()?.let { (it as? NoTitlesException)?.domain }
        if (failedDomain != null) {
            // Site answered but has no titles (clone/placeholder/moved): find the real mirror and retry once.
            val relinked = domainResolver.resolveActiveDomain(
                forceRediscovery = true,
                staleDomain = failedDomain,
                staleIsBroken = true
            ).getOrElse { e ->
                return@withContext Result.failure(
                    IllegalStateException("No titles found on $failedDomain and no working mirror was found.", e)
                )
            }
            feed = buildHomeFeed(relinked)
        }
        feed
    }

    private class NoTitlesException(val domain: String) :
        IllegalStateException("No titles found on $domain. The site layout may have changed.")

    /**
     * Laroza's root redirects to a landing page (e.g. /gaza.18) that only has category buttons.
     * Categories come from that page; titles come from the "latest videos" listing and the movies
     * category. Cards on the root are used too if a mirror shows them there.
     */
    private suspend fun buildHomeFeed(domain: String): Result<HomeFeed> {
        val root = fetchDocumentWithAutoHeal(domain, verifyLaroza = true).getOrElse { return Result.failure(it) }
        val (resolvedDomain, rootDoc) = root
        val categories = extractCategories(rootDoc, resolvedDomain)

        val latest = LinkedHashMap<String, MediaItem>()
        extractMediaCards(rootDoc, resolvedDomain).forEach { latest.putIfAbsent(it.pageUrl, it) }
        if (latest.size < MIN_CARDS_FOR_VALID_MIRROR) {
            for (path in LATEST_LISTING_PATHS) {
                executeGet("$resolvedDomain$path").getOrNull()?.let { (finalUrl, html) ->
                    extractMediaCards(Jsoup.parse(html, finalUrl), resolvedDomain)
                        .forEach { latest.putIfAbsent(it.pageUrl, it) }
                }
                if (latest.size >= MIN_CARDS_FOR_VALID_MIRROR) break
            }
        }
        if (latest.isEmpty()) return Result.failure(NoTitlesException(resolvedDomain))

        // Movies: the latest listing is mostly episodes, so pull the movies category as well.
        val moviesCategory = categories.firstOrNull { it.label.contains("أفلام") || it.label.contains("افلام") }
        val categoryMovies = moviesCategory?.let { tab ->
            executeGet(buildCategoryUrl(resolvedDomain, tab.pathOrUrl, 1)).getOrNull()?.let { (finalUrl, html) ->
                extractMediaCards(Jsoup.parse(html, finalUrl), resolvedDomain)
            }
        }.orEmpty()

        val allItems = latest.values.toList()
        val seriesItems = allItems.filter { it.isSeries }
        val movieItems = categoryMovies.ifEmpty { allItems.filter { !it.isSeries } }

        return Result.success(
            HomeFeed(
                activeDomain = resolvedDomain,
                featured = allItems.take(8),
                latestEpisodes = if (seriesItems.isNotEmpty()) seriesItems.take(18) else allItems.take(12),
                latestMovies = if (movieItems.isNotEmpty()) movieItems.take(18) else allItems.drop(4).take(12),
                trending = allItems.drop(2).take(14),
                categories = categories
            )
        )
    }

    suspend fun fetchCategory(pathOrUrl: String, page: Int = 1): Result<List<MediaItem>> =
        withContext(Dispatchers.IO) {
            val baseDomain = ensureActiveDomain().getOrElse { return@withContext Result.failure(it) }
            val targetUrl = buildCategoryUrl(baseDomain, pathOrUrl, page)
            fetchDocumentWithAutoHeal(targetUrl, verifyLaroza = true).map { (resolvedDomain, doc) ->
                extractMediaCards(doc, resolvedDomain)
            }
        }

    suspend fun search(query: String): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())

        val baseDomain = ensureActiveDomain().getOrElse { return@withContext Result.failure(it) }
        val encoded = URLEncoder.encode(trimmed, "UTF-8")

        val primaryUrl = "$baseDomain/search.php?keywords=$encoded"
        val primaryResult = fetchDocumentWithAutoHeal(primaryUrl, verifyLaroza = false)
        val primaryItems = primaryResult.getOrNull()?.let { (domain, doc) ->
            extractMediaCards(doc, domain)
        }.orEmpty()

        if (primaryItems.isNotEmpty()) {
            return@withContext Result.success(primaryItems)
        }

        // Fallback WordPress-style search endpoint if mirror uses /?s=
        val fallbackUrl = "$baseDomain/?s=$encoded"
        val fallback = fetchDocumentWithAutoHeal(fallbackUrl, verifyLaroza = false).map { (domain, doc) ->
            extractMediaCards(doc, domain)
        }
        when {
            fallback.isSuccess -> fallback
            // Primary endpoint worked but had no matches: that's a genuine "no results".
            primaryResult.isSuccess -> Result.success(emptyList())
            else -> primaryResult.map { emptyList() }
        }
    }

    suspend fun fetchDetail(pageUrl: String): Result<MediaDetail> = withContext(Dispatchers.IO) {
        val baseDomain = ensureActiveDomain().getOrElse { return@withContext Result.failure(it) }
        val targetUrl = rebaseUrlToDomain(pageUrl, baseDomain)

        fetchDocumentWithAutoHeal(targetUrl, verifyLaroza = false).map { (resolvedDomain, doc) ->
            val title = extractDetailTitle(doc)
            val poster = extractDetailPoster(doc, resolvedDomain)
            val synopsis = extractSynopsis(doc)
            val category = doc.select("a[href*=category], .breadcrumb a, .genre a")
                .map { it.text().trim() }
                .firstOrNull { it.isNotBlank() && !it.equals("الرئيسية", true) && !it.equals("Home", true) }
                .orEmpty()
            val tags = doc.select(".tags a, .video-tags a, a[rel=tag]")
                .map { it.text().trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(8)

            val servers = expandPlayPageServers(extractWatchServers(doc, targetUrl, resolvedDomain))
            val episodes = extractRelatedEpisodes(doc, resolvedDomain, targetUrl)

            MediaDetail(
                title = title,
                posterUrl = poster,
                synopsis = synopsis,
                category = category,
                tags = tags,
                pageUrl = targetUrl,
                servers = servers,
                episodes = episodes
            )
        }
    }

    suspend fun resolvePlayableStream(server: WatchServer): Result<PlayableStream> =
        withContext(Dispatchers.IO) {
            if (server.isDirectStream) {
                return@withContext Result.success(
                    PlayableStream.DirectMedia(
                        streamUrl = server.url,
                        referer = server.referer,
                        serverName = server.name
                    )
                )
            }

            if (server.url.toHttpUrlOrNull() == null) {
                return@withContext Result.failure(IllegalArgumentException("Invalid server URL: ${server.url}"))
            }
            if (!isSafeRemoteUrl(server.url)) {
                return@withContext Result.failure(IllegalArgumentException("Blocked unsafe server URL: ${server.url}"))
            }

            try {
                val request = Request.Builder()
                    .url(server.url)
                    .header("User-Agent", LarozaDomainResolver.USER_AGENT)
                    .header("Referer", server.referer)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        // Don't scrape an error page for streams; let the embed WebView try the server directly.
                        return@withContext Result.success(
                            PlayableStream.LockedEmbed(
                                embedUrl = server.url,
                                referer = server.referer,
                                serverName = server.name
                            )
                        )
                    }
                    val finalUrl = response.request.url.toString()
                    val html = response.body?.string().orEmpty()

                    // 1. Check if HTML contains a direct mp4/m3u8 URL
                    val matcher = VIDEO_STREAM_REGEX.matcher(html)
                    if (matcher.find()) {
                        val streamUrl = matcher.group(1).orEmpty()
                        if (streamUrl.isNotBlank()) {
                            return@withContext Result.success(
                                PlayableStream.DirectMedia(
                                    streamUrl = streamUrl,
                                    referer = finalUrl,
                                    serverName = server.name
                                )
                            )
                        }
                    }

                    // 2. Check if play.php wraps an iframe embed
                    val doc = Jsoup.parse(html, finalUrl)
                    val iframeSrc = doc.select("iframe[src], iframe[data-src]")
                        .map { it.absUrl("src").ifBlank { it.absUrl("data-src") } }
                        .firstOrNull { src ->
                            src.startsWith("http") &&
                                !src.contains("googlesyndication") &&
                                !src.contains("doubleclick") &&
                                !src.contains("facebook")
                        }

                    val embedTarget = iframeSrc ?: finalUrl
                    Result.success(
                        PlayableStream.LockedEmbed(
                            embedUrl = embedTarget,
                            referer = server.referer,
                            serverName = server.name
                        )
                    )
                }
            } catch (e: IOException) {
                // Network-level failure resolving the wrapper page; the embed WebView may still load it
                // (e.g. JS challenge pages). WebView errors are surfaced by the player screen.
                Result.success(
                    PlayableStream.LockedEmbed(
                        embedUrl = server.url,
                        referer = server.referer,
                        serverName = server.name
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private suspend fun ensureActiveDomain(): Result<String> {
        val current = domainResolver.syncState.value.activeDomain
        return if (current.isNotBlank()) {
            Result.success(current)
        } else {
            domainResolver.resolveActiveDomain()
        }
    }

    private suspend fun fetchDocumentWithAutoHeal(
        url: String,
        verifyLaroza: Boolean
    ): Result<Pair<String, Document>> {
        val firstAttempt = executeGet(url)
        val firstError = firstAttempt.exceptionOrNull()
        if (firstError is PageNotFoundException) return Result.failure(firstError)
        if (firstAttempt.isSuccess) {
            val (finalUrl, html) = firstAttempt.getOrThrow()
            val valid = !verifyLaroza || domainResolver.isVerifiedLarozaHtml(html)
            if (valid) {
                val base = extractBaseUrl(finalUrl)
                domainResolver.harvestMirrorCandidatesFromHtml(html, base)
                return Result.success(base to Jsoup.parse(html, finalUrl))
            }
        }

        // Current domain appears dead or changed! Auto-discover new domain and retry once.
        val rediscovered = domainResolver.resolveActiveDomain(
            forceRediscovery = true,
            staleDomain = extractBaseUrl(url)
        ).getOrElse { e ->
            firstError?.let { e.addSuppressed(it) }
            return Result.failure(e)
        }
        val healedUrl = rebaseUrlToDomain(url, rediscovered)

        val secondAttempt = executeGet(healedUrl)
        return secondAttempt.mapCatching { (finalUrl, html) ->
            if (verifyLaroza && !domainResolver.isVerifiedLarozaHtml(html)) {
                throw IllegalStateException("Mirror $finalUrl returned non-Laroza content")
            }
            val base = extractBaseUrl(finalUrl)
            domainResolver.harvestMirrorCandidatesFromHtml(html, base)
            base to Jsoup.parse(html, finalUrl)
        }
    }

    private fun executeGet(url: String): Result<Pair<String, String>> {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", LarozaDomainResolver.USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404 || response.code == 410) {
                    // Only a real Laroza error page means "this title is gone". A dead/parked
                    // domain that 404s everything must still trigger rediscovery.
                    val errorBody = response.body?.string().orEmpty()
                    return if (domainResolver.isVerifiedLarozaHtml(errorBody)) {
                        Result.failure(PageNotFoundException("HTTP ${response.code} from $url"))
                    } else {
                        Result.failure(IllegalStateException("HTTP ${response.code} from $url"))
                    }
                }
                if (!response.isSuccessful) {
                    return Result.failure(IllegalStateException("HTTP ${response.code} from $url"))
                }
                val finalUrl = response.request.url.toString()
                val body = response.body?.string().orEmpty()
                Result.success(finalUrl to body)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractMediaCards(doc: Document, baseDomain: String): List<MediaItem> {
        val selectors = listOf(
            "ul.pm-ul-browse-videos li",
            ".pm-video-thumb",
            ".video-item",
            ".movie-item",
            ".GridItem",
            ".Block--Item",
            "article.post",
            ".thumbnail"
        )

        val cardElements = LinkedHashSet<Element>()
        for (selector in selectors) {
            cardElements.addAll(doc.select(selector))
        }

        val items = LinkedHashMap<String, MediaItem>()
        cardElements.forEach { el -> parseCard(el, baseDomain)?.let { items.putIfAbsent(it.pageUrl, it) } }

        // Generic pass: known card classes matched nothing usable (different theme). Walk every
        // media link and use its nearest ancestor that holds an image as the card.
        if (items.size < MIN_CARDS_FOR_VALID_MIRROR) {
            doc.select(MEDIA_LINK_SELECTOR).forEach { anchor ->
                val card = if (anchor.selectFirst("img") != null) {
                    anchor
                } else {
                    anchor.parents().take(3).firstOrNull { it.selectFirst("img") != null } ?: anchor
                }
                parseCard(card, baseDomain, anchor)?.let { items.putIfAbsent(it.pageUrl, it) }
            }
        }

        return items.values.toList()
    }

    private fun parseCard(el: Element, baseDomain: String, preferredAnchor: Element? = null): MediaItem? {
        val anchor = preferredAnchor
            ?: (if (el.tagName() == "a") el else el.selectFirst(MEDIA_LINK_SELECTOR) ?: el.selectFirst("a[href]"))
            ?: return null

        val rawHref = anchor.attr("href").trim()
        if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript")) return null

        val absUrl = resolveUrl(baseDomain, rawHref)
        if (!isMediaDetailLink(absUrl, baseDomain)) return null

        val img = el.selectFirst("img")
        val poster = extractImageUrl(img, el, baseDomain)

        // Try each title source in order; previously a missing heading dropped the whole card.
        val heading = el.selectFirst("h3, h2, h4, .ellipsis, .title, .pm-title-link, a[title]")
        val title = listOf(
            heading?.attr("title").orEmpty(),
            heading?.text().orEmpty(),
            anchor.attr("title"),
            img?.attr("alt").orEmpty(),
            anchor.text()
        ).map { it.trim() }.firstOrNull { it.length >= 2 } ?: return null

        val badge = el.selectFirst(".pm-label-duration, .duration, .quality, .episode, .badge")
            ?.text()?.trim().orEmpty()

        val isSeries = title.contains("حلقة") ||
            title.contains("مسلسل") ||
            badge.contains("حلقة") ||
            EPISODE_NUMBER_REGEX.matcher(title).find()

        return MediaItem(
            id = absUrl,
            title = title,
            posterUrl = poster,
            pageUrl = absUrl,
            badge = badge,
            isSeries = isSeries
        )
    }

    private fun extractCategories(doc: Document, baseDomain: String): List<CategoryTab> {
        val navLinks = doc.select(
            ".main-categories-list a[href], nav a[href*=category], .navbar a[href*=category], " +
                "ul.dropdown-menu a[href*=category], .menu a[href]"
        )
        val extracted = mutableListOf<CategoryTab>()
        extracted.add(CategoryTab("all", "الكل • All", "/"))

        val seenPaths = HashSet<String>()
        for (link in navLinks) {
            val label = link.text().trim()
            val href = link.attr("href").trim()
            // Landing-page buttons include newvideos1.php (latest). Section pages like moslslat4.php
            // list sub-categories rather than titles, so they are skipped.
            val isListing = href.contains("category") || href.contains("cat=") || href.contains("newvideos")
            if (label.length in 2..32 && isListing) {
                val full = resolveUrl(baseDomain, href)
                if (seenPaths.add(full)) {
                    extracted.add(
                        CategoryTab(
                            id = full,
                            label = label,
                            pathOrUrl = full
                        )
                    )
                }
            }
        }

        return if (extracted.size > 2) extracted.take(12) else DEFAULT_CATEGORIES
    }

    private fun extractDetailTitle(doc: Document): String {
        return doc.selectFirst("h1, .entry-title, meta[property=og:title]")
            ?.let { el ->
                if (el.tagName() == "meta") el.attr("content") else el.text()
            }
            ?.trim()
            ?.removeSuffix("- فيديو لاروزا")
            ?.removeSuffix("| لاروزا")
            ?.trim()
            .orEmpty()
            .ifBlank { doc.title() }
    }

    private fun extractDetailPoster(doc: Document, baseDomain: String): String {
        val ogImage = doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim().orEmpty()
        if (ogImage.isNotBlank()) return resolveUrl(baseDomain, ogImage)
        val posterImg = doc.selectFirst(".pm-video-thumb img, .poster img, .video-poster img, article img")
        return extractImageUrl(posterImg, doc, baseDomain)
    }

    private fun extractSynopsis(doc: Document): String {
        val desc = doc.selectFirst(".pm-video-description, .description, .story, .entry-content p, meta[property=og:description]")
            ?.let { el ->
                if (el.tagName() == "meta") el.attr("content") else el.text()
            }
            ?.trim()
            .orEmpty()
        return desc.ifBlank { "Watch directly on Laroza without external redirects or browser popups." }
    }

    /**
     * Laroza's detail page only links play.php; the real server list lives there as
     * <li data-embed-url="..."><strong>سيرفر 1</strong></li>. Replace the play.php entry with them.
     */
    private fun expandPlayPageServers(servers: List<WatchServer>): List<WatchServer> {
        val playEntry = servers.firstOrNull { it.url.contains("play.php") } ?: return servers
        val (playFinalUrl, html) = executeGet(playEntry.url).getOrNull() ?: return servers
        val playDoc = Jsoup.parse(html, playFinalUrl)
        val embeds = playDoc.select("[data-embed-url]").mapIndexedNotNull { index, el ->
            val url = el.absUrl("data-embed-url").ifBlank { el.attr("data-embed-url").trim() }
            if (!url.startsWith("http")) return@mapIndexedNotNull null
            WatchServer(
                name = el.selectFirst("strong")?.text()?.trim().orEmpty().ifBlank { "سيرفر ${index + 1}" },
                url = url,
                referer = playFinalUrl,
                isDirectStream = url.contains(".mp4") || url.contains(".m3u8")
            )
        }.distinctBy { it.url }
        if (embeds.isEmpty()) return servers
        return embeds + servers.filterNot { it.url == playEntry.url || embeds.any { e -> e.url == it.url } }
    }

    private fun extractWatchServers(
        doc: Document,
        pageUrl: String,
        baseDomain: String
    ): List<WatchServer> {
        val servers = mutableListOf<WatchServer>()
        val seen = HashSet<String>()

        // 1. Explicit server buttons / play.php links
        val serverSelectors = doc.select(
            "a[href*=play.php], .servers li, .watch-servers a, button[data-embed], button[data-url], [data-src]"
        )
        for ((index, el) in serverSelectors.withIndex()) {
            val rawUrl = el.attr("data-embed")
                .ifBlank { el.attr("data-url") }
                .ifBlank { el.attr("data-src") }
                .ifBlank { el.attr("href") }
                .trim()
            if (rawUrl.isBlank() || rawUrl.startsWith("#") || rawUrl.startsWith("javascript")) continue
            val fullUrl = resolveUrl(baseDomain, rawUrl)
            if (seen.add(fullUrl)) {
                val label = el.text().trim().ifBlank { "Server ${index + 1}" }
                servers.add(
                    WatchServer(
                        name = label,
                        url = fullUrl,
                        referer = pageUrl,
                        isDirectStream = fullUrl.contains(".mp4") || fullUrl.contains(".m3u8")
                    )
                )
            }
        }

        // 2. Direct <video><source src="..."> tags
        doc.select("video source[src], video[src]").forEachIndexed { idx, el ->
            val src = el.attr("src").trim()
            if (src.isNotBlank()) {
                val full = resolveUrl(baseDomain, src)
                if (seen.add(full)) {
                    servers.add(
                        WatchServer(
                            name = "Direct Stream ${idx + 1}",
                            url = full,
                            referer = pageUrl,
                            isDirectStream = true
                        )
                    )
                }
            }
        }

        // 3. Embedded iframes directly on the detail page
        doc.select("iframe[src], iframe[data-src]").forEachIndexed { idx, el ->
            val src = el.attr("src").ifBlank { el.attr("data-src") }.trim()
            if (src.isNotBlank() && !src.contains("googlesyndication") && !src.contains("doubleclick")) {
                val full = resolveUrl(baseDomain, src)
                if (seen.add(full)) {
                    servers.add(
                        WatchServer(
                            name = "Embed Server ${idx + 1}",
                            url = full,
                            referer = pageUrl,
                            isDirectStream = false
                        )
                    )
                }
            }
        }

        // 4. Fallback: PHP Melody often switches watch.php?vid=ID -> play.php?vid=ID
        if (servers.isEmpty() && pageUrl.contains("watch.php", ignoreCase = true)) {
            val playUrl = pageUrl.replace("watch.php", "play.php", ignoreCase = true)
            servers.add(WatchServer("Laroza Main Player", playUrl, pageUrl))
        } else if (servers.isEmpty() && pageUrl.contains("video.php", ignoreCase = true)) {
            val playUrl = pageUrl.replace("video.php", "play.php", ignoreCase = true)
            servers.add(WatchServer("Laroza Main Player", playUrl, pageUrl))
        }

        return servers
    }

    private fun extractRelatedEpisodes(
        doc: Document,
        baseDomain: String,
        currentUrl: String
    ): List<EpisodeItem> {
        val episodes = mutableListOf<EpisodeItem>()
        val seen = HashSet<String>()

        val epLinks = doc.select(
            ".episodes-list a[href], .pm-ul-sidelist-videos a[href], .related-videos a[href], a[href*=watch.php], a[href*=video.php]"
        )

        for (anchor in epLinks) {
            val href = anchor.attr("href").trim()
            if (href.isBlank()) continue
            val fullUrl = resolveUrl(baseDomain, href)
            if (fullUrl == currentUrl || !isMediaDetailLink(fullUrl)) continue
            if (!seen.add(fullUrl)) continue

            val title = anchor.attr("title").ifBlank { anchor.text() }.trim()
            if (title.length < 3) continue

            val epMatcher = EPISODE_NUMBER_REGEX.matcher(title)
            val epLabel = if (epMatcher.find()) "Ep ${epMatcher.group(1)}" else ""
            val poster = anchor.selectFirst("img")?.let { extractImageUrl(it, anchor, baseDomain) }.orEmpty()

            episodes.add(
                EpisodeItem(
                    title = title,
                    numberLabel = epLabel,
                    pageUrl = fullUrl,
                    posterUrl = poster
                )
            )
        }

        return episodes.take(30)
    }

    private fun extractImageUrl(img: Element?, parent: Element, baseDomain: String): String {
        if (img != null) {
            val raw = img.attr("data-src")
                .ifBlank { img.attr("data-lazy-src") }
                .ifBlank { img.attr("data-original") }
                .ifBlank { img.attr("src") }
                .trim()
            if (raw.isNotBlank() && !raw.startsWith("data:image")) {
                return resolveUrl(baseDomain, raw)
            }
        }
        val style = parent.attr("style")
        val bgIdx = style.indexOf("url(")
        if (bgIdx >= 0) {
            val end = style.indexOf(")", bgIdx)
            if (end > bgIdx) {
                val raw = style.substring(bgIdx + 4, end).trim('"', '\'', ' ')
                if (raw.isNotBlank()) return resolveUrl(baseDomain, raw)
            }
        }
        return ""
    }

    private fun isMediaDetailLink(url: String, baseDomain: String? = null): Boolean {
        val lower = url.lowercase()
        val sameSite = baseDomain != null && runCatching {
            URI(url).host.equals(URI(baseDomain).host, ignoreCase = true)
        }.getOrDefault(false)
        if (!sameSite && !domainResolver.isAllowedLarozaHost(url)) return false
        return lower.contains("watch.php") ||
            lower.contains("video.php") ||
            lower.contains("play.php") ||
            lower.contains("/video/") ||
            lower.contains("/watch/") ||
            lower.contains("/episode/") ||
            lower.contains("/movie/") ||
            lower.contains("/movies/") ||
            lower.contains("vid=")
    }

    private fun buildCategoryUrl(baseDomain: String, pathOrUrl: String, page: Int): String {
        val resolved = if (pathOrUrl.startsWith("http")) {
            rebaseUrlToDomain(pathOrUrl, baseDomain)
        } else {
            resolveUrl(baseDomain, pathOrUrl)
        }
        if (page <= 1) return resolved
        return if (resolved.contains("?")) "$resolved&page=$page" else "$resolved?page=$page"
    }

    private fun resolveUrl(baseDomain: String, raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "${baseDomain.trimEnd('/')}$trimmed"
            else -> "${baseDomain.trimEnd('/')}/$trimmed"
        }
    }

    private fun rebaseUrlToDomain(url: String, newBaseDomain: String): String {
        return try {
            val uri = URI(url)
            val base = URI(newBaseDomain)
            if (base.host == null) return newBaseDomain
            val path = uri.rawPath.orEmpty().ifBlank { "/" }
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            "${base.scheme}://${base.host}$path$query"
        } catch (_: Exception) {
            newBaseDomain
        }
    }

    private fun extractBaseUrl(fullUrl: String): String {
        return try {
            val uri = URI(fullUrl)
            if (uri.host == null) fullUrl else "${uri.scheme}://${uri.host}"
        } catch (_: Exception) {
            fullUrl
        }
    }

    /** Rejects non-http(s) schemes and loopback/LAN/link-local targets taken from scraped pages. */
    private fun isSafeRemoteUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase()?.trim('[', ']') ?: return false
        if (host == "localhost" || host.endsWith(".local")) return false
        val isIpLiteral = host.all { it.isDigit() || it == '.' } || host.contains(':')
        if (!isIpLiteral) return true
        val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        return !(addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress)
    }
}
