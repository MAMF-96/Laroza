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

    private val _syncState = MutableStateFlow(DomainSyncState())
    val syncState: StateFlow<DomainSyncState> = _syncState.asStateFlow()

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val SEED_MIRRORS = listOf(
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

        private val SEARCH_DISCOVERY_URLS = listOf(
            "https://html.duckduckgo.com/html/?q=%D9%81%D9%8A%D8%AF%D9%8A%D9%88+%D9%84%D8%A7%D8%B1%D9%88%D8%B2%D8%A7+laroza",
            "https://html.duckduckgo.com/html/?q=laroza+video+watch.php",
            "https://t.me/s/larozavideo",
            "https://t.me/s/larozatv",
            "https://t.me/s/laroza"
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
        staleDomain: String? = null
    ): Result<String> =
        withContext(Dispatchers.IO) {
            resolveMutex.withLock {
                try {
                    resolveLocked(forceRediscovery, staleDomain)
                } catch (e: IOException) {
                    _syncState.update {
                        it.copy(health = MirrorHealth.OFFLINE, discoveryMethod = "Storage error: ${e.message}")
                    }
                    Result.failure(e)
                }
            }
        }

    private suspend fun resolveLocked(forceRediscovery: Boolean, staleDomain: String?): Result<String> {
        val current = _syncState.value
        // Auto-heal callers pass staleDomain; skip a full rescan if someone already relinked or a sync just ran.
        // Explicit user-triggered rediscovery (staleDomain == null) always rescans.
        if (forceRediscovery && staleDomain != null && current.activeDomain.isNotBlank() &&
            current.health != MirrorHealth.OFFLINE
        ) {
            val alreadyRelinked = !sameHost(staleDomain, current.activeDomain)
            val recentlySynced = System.currentTimeMillis() - current.lastSyncedEpochMs < REDISCOVERY_COOLDOWN_MS
            if (alreadyRelinked || recentlySynced) return Result.success(current.activeDomain)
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

        if (!forceRediscovery && cachedDomain.isNotBlank()) {
            log("Checking active mirror: $cachedDomain")
            val probe = probeSingleMirror(cachedDomain, "Cached")
            if (probe.isReachable) {
                val finalUrl = probe.resolvedUrl
                val redirected = !sameHost(cachedDomain, finalUrl)
                val method = if (redirected) {
                    "Auto-followed domain redirect -> $finalUrl"
                } else {
                    "Verified cached mirror"
                }
                log(method)
                val merged = mergeMirrors(
                    cachedMirrors,
                    listOf(
                        MirrorCandidate(
                            baseUrl = finalUrl,
                            source = if (redirected) "Redirect" else "Cached",
                            latencyMs = probe.latencyMs,
                            isReachable = true,
                            lastCheckedEpochMs = System.currentTimeMillis()
                        )
                    )
                )
                persistAndEmit(
                    activeDomain = finalUrl,
                    health = if (redirected) MirrorHealth.REDIRECTED else MirrorHealth.LINKED,
                    latencyMs = probe.latencyMs,
                    method = method,
                    mirrors = merged,
                    logs = logs
                )
                return Result.success(finalUrl)
            } else {
                log("Cached mirror unreachable; initiating auto-link scan…")
            }
        }

        // Stage 2: Concurrent probe of cached + harvested + known seed mirrors
        val candidatesToProbe = LinkedHashSet<Pair<String, String>>()
        if (cachedDomain.isNotBlank()) candidatesToProbe.add(cachedDomain to "Cached")
        cachedMirrors.forEach { candidatesToProbe.add(it.baseUrl to it.source) }
        harvestedCandidates.toList().forEach { candidatesToProbe.add(it to "In-Page Harvest") }
        SEED_MIRRORS.forEach { candidatesToProbe.add(it to "Mirror Directory") }

        log("Probing ${candidatesToProbe.size} known & harvested Laroza mirrors…")
        val probedResults = probeAllConcurrently(candidatesToProbe.toList())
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

        // Stage 3: Live Web & Telegram channel discovery for brand new shifting domains
        log("Known mirrors offline. Scanning live search & broadcast feeds for new Laroza URL…")
        val webDiscoveredHosts = discoverUrlsFromWebFeeds()
        if (webDiscoveredHosts.isNotEmpty()) {
            log("Discovered ${webDiscoveredHosts.size} fresh candidate(s): ${webDiscoveredHosts.joinToString()}")
            val webProbes = probeAllConcurrently(webDiscoveredHosts.map { it to "Live Web Discovery" })
            val liveWeb = webProbes.filter { it.isReachable }.sortedBy { it.latencyMs }
            if (liveWeb.isNotEmpty()) {
                val best = liveWeb.first()
                val method = "Auto-discovered fresh domain via web index"
                log("Linked fresh Laroza domain: ${best.baseUrl} (${best.latencyMs}ms)")
                persistAndEmit(
                    activeDomain = best.baseUrl,
                    health = MirrorHealth.REDIRECTED,
                    latencyMs = best.latencyMs,
                    method = method,
                    mirrors = mergeMirrors(cachedMirrors, probedResults + webProbes),
                    logs = logs
                )
                return Result.success(best.baseUrl)
            }
        } else {
            log("No new candidate domains returned from web discovery feeds.")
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

                if (response.isSuccessful && isVerifiedLarozaHtml(body)) {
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

    private fun discoverUrlsFromWebFeeds(): List<String> {
        val discovered = LinkedHashSet<String>()
        for (feedUrl in SEARCH_DISCOVERY_URLS) {
            try {
                val request = Request.Builder()
                    .url(feedUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                    .build()
                probeClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val html = response.body?.string().orEmpty()
                        val matcher = URL_EXTRACT_REGEX.matcher(html)
                        while (matcher.find()) {
                            val candidate = normalizeBaseUrl(matcher.group())
                            val host = runCatching { URI(candidate).host.orEmpty().lowercase() }.getOrDefault("")
                            if (host.contains("laroza") && !host.contains("google") && !host.contains("duckduckgo")) {
                                discovered.add(candidate)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Continue to next discovery feed
            }
        }
        return discovered.toList()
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
