package com.example.data

import com.example.model.DomainSyncState
import com.example.model.MirrorCandidate
import com.example.model.MirrorHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class LarozaDomainResolver(
    private val preferences: LarozaPreferences
) {
    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val resolveMutex = Mutex()
    // Written from concurrent probes and scraper calls; must be thread-safe.
    private val harvestedCandidates: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Extra check that a mirror serves real, parseable titles (set by the scraper). A page that
     * only mentions "laroza" (clones, parked or placeholder sites) must not be linked.
     */
    @Volatile
    var contentValidator: ((html: String, baseUrl: String) -> Boolean)? = null

    private val _syncState = MutableStateFlow(DomainSyncState())
    val syncState: StateFlow<DomainSyncState> = _syncState.asStateFlow()

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        /** Current official address. Update here when it changes; the app also auto-discovers. */
        const val PRIMARY_DOMAIN = "https://laroza1.homes"

        private val SEED_MIRRORS = listOf(
            PRIMARY_DOMAIN,
            "https://larozatv.online",
            "https://laroza1.skin",
            "https://larozaa.org",
            "https://larozatv.xyz",
            "https://laroza.video",
            "https://larozavideo.com",
            "https://laroza.co",
            "https://laroza.live",
            "https://laroza.tv",
            "https://laroza.net",
            "https://larozanow.com",
            "https://larozanew.com",
            "https://laroza.skin",
            "https://laroza2.skin",
            "https://laroza3.skin",
            "https://laroza4.skin",
            "https://larozatv.com",
            "https://larozatv.net",
            "https://larozavideo.net",
            "https://laroza.fun",
            "https://laroza.site",
            "https://laroza.top",
            "https://laroza.cam",
            "https://laroza.cfd",
            "https://laroza.sbs",
            "https://laroza.icu",
            "https://laroza.club",
            "https://video.laroza.net",
            "https://laroza.org",
            "https://larozaa.com"
        )

        /** Search engines and broadcast channels scraped for the newest address when the domain moves. */
        private val SEARCH_DISCOVERY_URLS = listOf(
            "https://html.duckduckgo.com/html/?q=%D9%81%D9%8A%D8%AF%D9%8A%D9%88+%D9%84%D8%A7%D8%B1%D9%88%D8%B2%D8%A7+laroza",
            "https://html.duckduckgo.com/html/?q=laroza+video+watch.php",
            "https://html.duckduckgo.com/html/?q=%D9%84%D8%A7%D8%B1%D9%88%D8%B2%D8%A7+%D8%A7%D9%84%D8%B1%D8%A7%D8%A8%D8%B7+%D8%A7%D9%84%D8%AC%D8%AF%D9%8A%D8%AF",
            "https://lite.duckduckgo.com/lite/?q=laroza+%D9%85%D8%B3%D9%84%D8%B3%D9%84%D8%A7%D8%AA",
            "https://www.bing.com/search?q=%D9%84%D8%A7%D8%B1%D9%88%D8%B2%D8%A7+laroza&setlang=ar",
            "https://www.bing.com/search?q=laroza+video+watch.php",
            "https://t.me/s/larozavideo",
            "https://t.me/s/larozatv",
            "https://t.me/s/laroza"
        )

        /** Hosts that mention "laroza" but are never the site itself. */
        private val NON_SITE_HOST_MARKERS = listOf(
            "google", "duckduckgo", "bing.", "t.me", "telegram", "facebook", "twitter", "x.com",
            "instagram", "youtube", "tiktok", "wikipedia", "reddit"
        )

        private const val MAX_SIBLING_GUESSES = 6

        private val LISTING_PROBE_PATHS = listOf("/newvideos.php")

        /** Bare-host matches like "laroza-logo.png" are file names, not domains. */
        private val FILE_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "css", "js", "json",
            "php", "html", "htm", "xml", "mp4", "m3u8", "txt"
        )

        /** Bare host names in plain text (e.g. Telegram posts: "new link laroza2.homes"). */
        private val BARE_HOST_REGEX = Pattern.compile(
            "(?<![a-zA-Z0-9.-])[a-zA-Z0-9-]*laroza[a-zA-Z0-9-]*(?:\\.[a-zA-Z0-9-]+)*\\.[a-zA-Z]{2,10}(?![a-zA-Z0-9-])",
            Pattern.CASE_INSENSITIVE
        )

        private const val MAX_REDIRECT_DEPTH = 3
        private const val MAX_HARVESTED = 50
        private const val REDISCOVERY_COOLDOWN_MS = 30_000L

        private val META_REFRESH_REGEX = Pattern.compile(
            "<meta[^>]*http-equiv=[\"']?refresh[\"']?[^>]*content=[\"'][^\"']*url=([^\"'>\\s]+)",
            Pattern.CASE_INSENSITIVE
        )

        private val JS_REDIRECT_REGEX = Pattern.compile(
            "(?:window\\.location(?:\\.href)?|location\\.replace)\\s*=\\s*\\(?[\"'](https?://[^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE
        )

        private val URL_EXTRACT_REGEX = Pattern.compile(
            "https?://[a-zA-Z0-9.-]*laroza[a-zA-Z0-9.-]*\\.[a-zA-Z]{2,10}",
            Pattern.CASE_INSENSITIVE
        )
    }

    suspend fun initializeFromCache() {
        val cached = preferences.getActiveDomain()
        val mirrors = preferences.getVerifiedMirrors()
        if (cached.isNotBlank()) {
            _syncState.update { it.copy(
                activeDomain = cached,
                verifiedMirrors = mirrors,
                discoveryMethod = "Loaded cached Laroza mirror"
            ) }
        }
    }

    /**
     * @param staleDomain the domain a failed request used. If another caller already relinked
     * to a different domain (or a sync just finished), that result is reused instead of re-scanning.
     */
    suspend fun resolveActiveDomain(
        forceRediscovery: Boolean = false,
        staleDomain: String? = null,
        staleIsBroken: Boolean = false
    ): Result<String> =
        withContext(Dispatchers.IO) {
            resolveMutex.withLock {
                try {
                    resolveLocked(forceRediscovery, staleDomain, staleIsBroken)
                } catch (e: IOException) {
                    _syncState.update {
                        it.copy(health = MirrorHealth.OFFLINE, discoveryMethod = "Storage error: ${e.message}")
                    }
                    Result.failure(e)
                }
            }
        }

    private suspend fun resolveLocked(
        forceRediscovery: Boolean,
        staleDomain: String?,
        staleIsBroken: Boolean
    ): Result<String> {
        val current = _syncState.value
        fun brokenHost(url: String) = staleIsBroken && staleDomain != null && sameHost(url, staleDomain)
        // Auto-heal callers pass staleDomain; skip a full rescan if someone already relinked or a sync just ran.
        // Explicit user-triggered rediscovery (staleDomain == null) always rescans.
        if (forceRediscovery && staleDomain != null && current.activeDomain.isNotBlank() &&
            current.health != MirrorHealth.OFFLINE
        ) {
            val alreadyRelinked = !sameHost(staleDomain, current.activeDomain)
            val recentlySynced = System.currentTimeMillis() - current.lastSyncedEpochMs < REDISCOVERY_COOLDOWN_MS
            // A domain that answered but served no titles is broken even if it was just synced.
            if (alreadyRelinked || (recentlySynced && !staleIsBroken)) return Result.success(current.activeDomain)
        }
        val logs = mutableListOf<String>()
        fun log(msg: String) {
            logs.add(msg)
            _syncState.update {
                it.copy(health = MirrorHealth.DISCOVERING, discoveryLogs = logs.toList())
            }
        }

        val cachedDomain = preferences.getActiveDomain()
        val cachedMirrors = preferences.getVerifiedMirrors()

        // Stage 1 (normal launch): the official address wins if it serves real content,
        // otherwise keep the cached mirror if it still works.
        if (!forceRediscovery) {
            val stage1 = listOfNotNull(
                PRIMARY_DOMAIN to "Official",
                cachedDomain.takeIf { it.isNotBlank() && !sameHost(it, PRIMARY_DOMAIN) }?.let { it to "Cached" }
            )
            for ((url, source) in stage1) {
                log("Checking ${source.lowercase()} address: $url")
                val probe = probeSingleMirror(url, source)
                if (!probe.isReachable) {
                    log("$url is unreachable or has no titles.")
                    continue
                }
                val finalUrl = probe.resolvedUrl
                val redirected = !sameHost(url, finalUrl)
                val method = if (redirected) "Auto-followed domain redirect -> $finalUrl" else "Verified $source address"
                log(method)
                persistAndEmit(
                    activeDomain = finalUrl,
                    health = if (redirected) MirrorHealth.REDIRECTED else MirrorHealth.LINKED,
                    latencyMs = probe.latencyMs,
                    method = method,
                    mirrors = mergeMirrors(
                        cachedMirrors,
                        listOf(
                            MirrorCandidate(
                                baseUrl = finalUrl,
                                source = if (redirected) "Redirect" else source,
                                latencyMs = probe.latencyMs,
                                isReachable = true,
                                lastCheckedEpochMs = System.currentTimeMillis()
                            )
                        )
                    ),
                    logs = logs
                )
                return Result.success(finalUrl)
            }
            log("Saved addresses failed; starting auto-link scan…")
        }

        // Stage 2: The domain moved. Scrape the internet (search engines + Telegram) for the new
        // address, alongside links harvested from the last working site and sibling-name guesses
        // (laroza1.homes -> laroza2.homes ...). Fresh sources are preferred over the old list.
        val lastKnown = cachedDomain.ifBlank { PRIMARY_DOMAIN }
        log("Active address unreachable. Searching the web for the new Laroza address…")
        val webDiscoveredHosts = discoverUrlsFromWebFeeds()
        if (webDiscoveredHosts.isEmpty()) {
            log("Web search returned no candidate addresses.")
        } else {
            log("Web search found ${webDiscoveredHosts.size} candidate(s): ${webDiscoveredHosts.take(8).joinToString()}")
        }
        val freshCandidates = LinkedHashSet<Pair<String, String>>()
        if (forceRediscovery) freshCandidates.add(PRIMARY_DOMAIN to "Official")
        webDiscoveredHosts.forEach { freshCandidates.add(it to "Live Web Discovery") }
        harvestedCandidates.toList().forEach { freshCandidates.add(it to "In-Page Harvest") }
        (siblingDomainGuesses(lastKnown) + siblingDomainGuesses(PRIMARY_DOMAIN))
            .forEach { freshCandidates.add(it to "Sibling Guess") }
        freshCandidates.removeAll { (url, _) -> sameHost(url, lastKnown) || brokenHost(url) }

        val freshProbes = if (freshCandidates.isNotEmpty()) {
            log("Probing ${freshCandidates.size} freshly discovered address(es)…")
            probeAllConcurrently(freshCandidates.toList())
        } else {
            emptyList()
        }
        val liveFresh = freshProbes.filter { it.isReachable }.sortedBy { it.latencyMs }
        if (liveFresh.isNotEmpty()) {
            val best = liveFresh.first()
            val method = "Auto-discovered new address (${best.source})"
            log("Linked new Laroza address: ${best.baseUrl} (${best.latencyMs}ms)")
            persistAndEmit(
                activeDomain = best.baseUrl,
                health = MirrorHealth.REDIRECTED,
                latencyMs = best.latencyMs,
                method = method,
                mirrors = mergeMirrors(cachedMirrors, freshProbes),
                logs = logs
            )
            return Result.success(best.baseUrl)
        }

        // Stage 3: Fall back to previously verified mirrors and the built-in mirror directory.
        val candidatesToProbe = LinkedHashSet<Pair<String, String>>()
        cachedMirrors.forEach { candidatesToProbe.add(it.baseUrl to it.source) }
        SEED_MIRRORS.forEach { candidatesToProbe.add(it to "Mirror Directory") }
        candidatesToProbe.removeAll { (url, _) ->
            brokenHost(url) || freshCandidates.any { sameHost(it.first, url) }
        }

        log("No new address found online. Probing ${candidatesToProbe.size} known mirrors…")
        val probedResults = freshProbes + probeAllConcurrently(candidatesToProbe.toList())
        val reachable = probedResults.filter { it.isReachable }.sortedBy { it.latencyMs }

        if (reachable.isNotEmpty()) {
            val best = reachable.first()
            val redirectedFromOld = cachedDomain.isNotBlank() && !sameHost(cachedDomain, best.baseUrl)
            val method = if (redirectedFromOld) {
                "Auto-linked new domain (${best.source})"
            } else {
                "Linked fastest mirror (${best.source})"
            }
            log("Found ${reachable.size} active mirror(s). Linked: ${best.baseUrl} (${best.latencyMs}ms)")
            persistAndEmit(
                activeDomain = best.baseUrl,
                health = if (redirectedFromOld) MirrorHealth.REDIRECTED else MirrorHealth.LINKED,
                latencyMs = best.latencyMs,
                method = method,
                mirrors = mergeMirrors(cachedMirrors, probedResults),
                logs = logs
            )
            return Result.success(best.baseUrl)
        }

        _syncState.update {
            it.copy(
                health = MirrorHealth.OFFLINE,
                discoveryMethod = "Could not reach any active Laroza mirror",
                verifiedMirrors = mergeMirrors(cachedMirrors, probedResults),
                discoveryLogs = logs.toList()
            )
        }
        return Result.failure(IllegalStateException("No active Laroza mirror found. Check internet connection and retry."))
    }

    fun harvestMirrorCandidatesFromHtml(html: String, baseUrl: String) {
        val matcher = URL_EXTRACT_REGEX.matcher(html)
        while (matcher.find()) {
            val found = normalizeBaseUrl(matcher.group())
            if (found.isNotBlank() && !sameHost(found, baseUrl) && harvestedCandidates.size < MAX_HARVESTED) {
                harvestedCandidates.add(found)
            }
        }
    }

    fun isAllowedLarozaHost(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (host.isBlank()) return false
        if (host.contains("laroza")) return true
        val activeHost = runCatching { URI(_syncState.value.activeDomain).host.orEmpty().lowercase() }.getOrDefault("")
        if (activeHost.isNotBlank() && host == activeHost) return true
        return _syncState.value.verifiedMirrors.any { mirror ->
            mirror.isReachable && sameHost(mirror.baseUrl, url)
        }
    }

    private suspend fun probeAllConcurrently(
        candidates: List<Pair<String, String>>
    ): List<MirrorCandidate> = coroutineScope {
        val semaphore = Semaphore(6)
        val distinct = candidates.distinctBy { normalizeBaseUrl(it.first) }
        distinct.map { (url, source) ->
            async {
                semaphore.withPermit {
                    val result = probeSingleMirror(url, source)
                    MirrorCandidate(
                        baseUrl = result.resolvedUrl.ifBlank { normalizeBaseUrl(url) },
                        source = source,
                        latencyMs = result.latencyMs,
                        isReachable = result.isReachable,
                        lastCheckedEpochMs = System.currentTimeMillis()
                    )
                }
            }
        }.awaitAll()
    }

    private data class ProbeResult(
        val isReachable: Boolean,
        val resolvedUrl: String,
        val latencyMs: Long
    )

    private fun probeSingleMirror(rawUrl: String, source: String, depth: Int = 0): ProbeResult {
        val normalized = normalizeBaseUrl(rawUrl)
        if (normalized.isBlank()) return ProbeResult(false, "", -1L)
        val startMs = System.currentTimeMillis()
        return try {
            val request = Request.Builder()
                .url(normalized)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                .build()

            probeClient.newCall(request).execute().use { response ->
                val finalHttpUrl = normalizeBaseUrl(response.request.url.toString())
                val body = response.body?.string().orEmpty()
                val elapsed = System.currentTimeMillis() - startMs

                // Check for meta-refresh or JS redirect to another Laroza domain
                val htmlRedirect = extractHtmlOrJsRedirect(body, finalHttpUrl)
                // Depth cap prevents A -> B -> A redirect loops from overflowing the stack.
                if (htmlRedirect != null && !sameHost(htmlRedirect, finalHttpUrl) && depth < MAX_REDIRECT_DEPTH) {
                    return probeSingleMirror(htmlRedirect, "$source -> Redirect", depth + 1)
                }

                if (response.isSuccessful && isVerifiedLarozaHtml(body) && hasParseableContent(body, finalHttpUrl)) {
                    harvestMirrorCandidatesFromHtml(body, finalHttpUrl)
                    ProbeResult(true, finalHttpUrl, elapsed)
                } else {
                    ProbeResult(false, normalized, -1L)
                }
            }
        } catch (_: Exception) {
            ProbeResult(false, normalized, -1L)
        }
    }

    /**
     * The root may be a landing page with no titles (laroza1.homes -> /gaza.18), so if the root
     * has no parseable cards, check the "latest videos" listing before rejecting the mirror.
     */
    private fun hasParseableContent(rootHtml: String, baseUrl: String): Boolean {
        val validator = contentValidator ?: return true
        if (validator(rootHtml, baseUrl)) return true
        for (path in LISTING_PROBE_PATHS) {
            val ok = try {
                val request = Request.Builder()
                    .url("$baseUrl$path")
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                    .build()
                probeClient.newCall(request).execute().use { response ->
                    response.isSuccessful && validator(response.body?.string().orEmpty(), baseUrl)
                }
            } catch (e: Exception) {
                false
            }
            if (ok) return true
        }
        return false
    }

    private suspend fun discoverUrlsFromWebFeeds(): List<String> = coroutineScope {
        val perFeed = SEARCH_DISCOVERY_URLS.map { feedUrl ->
            async { scrapeFeedForHosts(feedUrl) }
        }.awaitAll()
        // Rank by how many feeds mention a host: the current address is usually the most cited.
        perFeed.flatten()
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(25)
    }

    private fun scrapeFeedForHosts(feedUrl: String): List<String> {
        return try {
            val request = Request.Builder()
                .url(feedUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                .build()
            probeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                extractCandidateHosts(response.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            emptyList() // feed unreachable or malformed; other feeds may still answer
        }
    }

    /** Pulls laroza-like hosts from search/Telegram HTML, including URL-encoded redirect links. */
    private fun extractCandidateHosts(rawHtml: String): List<String> {
        // Search engines wrap result links (e.g. duckduckgo.com/l/?uddg=https%3A%2F%2Flaroza1.homes).
        val html = rawHtml
            .replace("%3A", ":", ignoreCase = true)
            .replace("%2F", "/", ignoreCase = true)
            .replace("&#x2F;", "/")
            .replace("&#47;", "/")
            .replace("<b>", "").replace("</b>", "")
            .replace("<strong>", "").replace("</strong>", "")
        val found = LinkedHashSet<String>()
        val urlMatcher = URL_EXTRACT_REGEX.matcher(html)
        while (urlMatcher.find()) found.add(normalizeBaseUrl(urlMatcher.group()))
        val bareMatcher = BARE_HOST_REGEX.matcher(html)
        while (bareMatcher.find()) found.add(normalizeBaseUrl("https://" + bareMatcher.group()))
        return found.filter { candidate ->
            val host = runCatching { URI(candidate).host.orEmpty().lowercase() }.getOrDefault("")
            val tld = host.substringAfterLast('.')
            host.contains("laroza") &&
                NON_SITE_HOST_MARKERS.none { host.contains(it) } &&
                tld !in FILE_EXTENSIONS
        }
    }

    /**
     * Laroza usually moves by bumping a number or swapping the TLD (laroza1.homes -> laroza2.homes).
     * Guess the next few names from the last known address.
     */
    private fun siblingDomainGuesses(lastKnown: String): List<String> {
        val host = runCatching { URI(lastKnown).host.orEmpty().lowercase() }.getOrDefault("")
        val dot = host.indexOf('.')
        if (dot <= 0) return emptyList()
        val label = host.substring(0, dot)
        val tld = host.substring(dot + 1)
        val match = Regex("^(.*?)(\\d+)$").find(label) ?: return listOf("https://${label}1.$tld")
        val stem = match.groupValues[1]
        val n = match.groupValues[2].toIntOrNull() ?: return emptyList()
        return (1..MAX_SIBLING_GUESSES).map { "https://$stem${n + it}.$tld" } +
            listOfNotNull(if (n > 1) "https://$stem${n - 1}.$tld" else null, "https://$stem.$tld")
    }

    private fun extractHtmlOrJsRedirect(html: String, baseUrl: String): String? {
        if (html.length > 15_000) return null
        val metaMatcher = META_REFRESH_REGEX.matcher(html)
        if (metaMatcher.find()) {
            val target = metaMatcher.group(1)?.trim().orEmpty()
            if (target.startsWith("http")) return normalizeBaseUrl(target)
        }
        val jsMatcher = JS_REDIRECT_REGEX.matcher(html)
        if (jsMatcher.find()) {
            val target = jsMatcher.group(1)?.trim().orEmpty()
            if (target.startsWith("http")) return normalizeBaseUrl(target)
        }
        return null
    }

    fun isVerifiedLarozaHtml(html: String): Boolean {
        if (html.length < 1200) return false
        val lower = html.lowercase()
        val isParkingOrBlock = lower.contains("domain for sale") ||
            lower.contains("sedoparking") ||
            lower.contains("buy this domain") ||
            lower.contains("just a moment...") && lower.contains("cf-browser-verification")
        if (isParkingOrBlock) return false

        val hasLarozaBrand = lower.contains("laroza") || html.contains("لاروزا")
        val hasStreamingStructure = lower.contains("watch.php") ||
            lower.contains("video.php") ||
            lower.contains("play.php") ||
            lower.contains("category.php") ||
            lower.contains("pm-ul-browse") ||
            html.contains("مسلسلات") ||
            html.contains("أفلام") ||
            html.contains("فيديو")

        return hasLarozaBrand && hasStreamingStructure
    }

    private suspend fun persistAndEmit(
        activeDomain: String,
        health: MirrorHealth,
        latencyMs: Long,
        method: String,
        mirrors: List<MirrorCandidate>,
        logs: List<String>
    ) {
        val now = System.currentTimeMillis()
        preferences.saveDomainResolution(activeDomain, mirrors, now)
        _syncState.value = DomainSyncState(
            activeDomain = activeDomain,
            health = health,
            latencyMs = latencyMs,
            discoveryMethod = method,
            verifiedMirrors = mirrors,
            discoveryLogs = logs.toList(),
            lastSyncedEpochMs = now
        )
    }

    private fun mergeMirrors(
        existing: List<MirrorCandidate>,
        fresh: List<MirrorCandidate>
    ): List<MirrorCandidate> {
        val map = LinkedHashMap<String, MirrorCandidate>()
        existing.forEach { map[normalizeBaseUrl(it.baseUrl)] = it }
        fresh.forEach { item ->
            val key = normalizeBaseUrl(item.baseUrl)
            if (key.isNotBlank()) map[key] = item
        }
        return map.values.sortedWith(
            compareByDescending<MirrorCandidate> { it.isReachable }.thenBy {
                if (it.latencyMs > 0) it.latencyMs else Long.MAX_VALUE
            }
        ).take(35)
    }

    private fun normalizeBaseUrl(url: String): String {
        return try {
            val trimmed = url.trim().trimEnd('/')
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val uri = URI(withScheme)
            val host = uri.host ?: return ""
            val scheme = uri.scheme ?: "https"
            "$scheme://$host"
        } catch (_: Exception) {
            ""
        }
    }

    private fun sameHost(a: String, b: String): Boolean {
        val hostA = runCatching { URI(a).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        val hostB = runCatching { URI(b).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        return hostA.isNotBlank() && hostA == hostB
    }
}
