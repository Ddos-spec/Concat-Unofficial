package org.standalones.concat.spike

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** One real template card as published on capcut.com/template (no local/fake data). */
data class CapCutFeedItem(
    val id: String,
    val title: String,
    val useCount: Long,
    val likeCount: Long,
    val durationMs: Long,
    val coverUrl: String,
    val templateUrl: String,
    val videoUrl: String,
    val clips: Int,
    val ratio: String,
)

data class CapCutFeedCategory(val tagId: String, val label: String)

data class CapCutHome(
    val categories: List<CapCutFeedCategory>,
    val byTag: Map<String, List<CapCutFeedItem>>,
    val hasMore: Map<String, Boolean>,
)

/**
 * Reads the public CapCut template catalog (SSR data embedded in capcut.com/template pages).
 * Home = categories + first page of each; further pages come from /template/<tag>?page=N.
 * Signed cover/video URLs expire, so callers must re-fetch instead of persisting results.
 */
object CapCutFeedClient {
    private const val BASE = "https://www.capcut.com"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Infinix X6881) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val MAX_BYTES = 6 * 1024 * 1024
    private const val SEARCH_RESULTS = 120
    private const val SEARCH_PAGES = 30

    fun fetchHome(): CapCutHome {
        val html = httpGet("$BASE/template")
        val router = routerData(html)
        val tagList = router?.let { findTagList(it) }.orEmpty()
        val byTag = LinkedHashMap<String, List<CapCutFeedItem>>()
        val more = HashMap<String, Boolean>()

        for (args in fnArgs(html)) {
            val name = args.optString(1)
            val payload = args.optJSONObject(2) ?: continue
            when (name) {
                "editorsPickVideoTemplateList" -> {
                    byTag["editors-pick"] = parseItems(payload)
                    more["editors-pick"] = payload.optJSONObject("data")?.optBoolean("hasMore", true) ?: true
                }
                "otherVideoTemplateLists" -> {
                    for (tag in payload.keys()) {
                        val group = payload.optJSONObject(tag) ?: continue
                        byTag[tag] = parseItems(group)
                        more[tag] = group.optJSONObject("data")?.optBoolean("hasMore", true) ?: true
                    }
                }
            }
        }
        // CapCut streams each category's first page into the home HTML and sometimes leaves one
        // out (Trending most often); fetch that listing's first page directly instead of dropping it.
        for (cat in tagList) {
            if (byTag[cat.tagId].orEmpty().isNotEmpty()) continue
            val first = runCatching { fetchPath("/template/${cat.tagId}", 1).items }.getOrNull().orEmpty()
            if (first.isNotEmpty()) {
                byTag[cat.tagId] = first
                more[cat.tagId] = true
            }
        }
        val categories = tagList
            .filter { byTag[it.tagId].orEmpty().isNotEmpty() }
            .ifEmpty { byTag.keys.map { CapCutFeedCategory(it, prettify(it)) } }
        return (categories.isNotEmpty()).let {
            require(it) { "CapCut tidak mengirim daftar template." }
            CapCutHome(categories, byTag.mapValues { e -> e.value.distinctBy { it.id } }, more)
        }
    }

    class FeedPage(val items: List<CapCutFeedItem>, val children: List<String>)

    private class HttpStatusError(val code: Int) : IllegalArgumentException("CapCut mengembalikan HTTP $code.")

    /** One page of one listing path, e.g. ("/template/social/meme", 3). HTTP 404 = end of that listing. */
    fun fetchPath(path: String, page: Int): FeedPage {
        require(path.matches(Regex("/template(/[A-Za-z0-9_-]{1,60}){0,2}"))) { "Kategori tidak valid." }
        val url = if (page <= 1) "$BASE$path" else "$BASE$path?page=$page"
        val html = try {
            httpGet(url)
        } catch (e: HttpStatusError) {
            if (e.code == 404 || e.code == 410) return FeedPage(emptyList(), emptyList()) else throw e
        }
        val seen = LinkedHashMap<String, CapCutFeedItem>()
        val router = routerData(html)
        router?.let { collectTemplates(it) { list -> list.forEach { seen[it.id] = it } } }
        for (args in fnArgs(html)) collectTemplates(args) { list -> list.forEach { seen[it.id] = it } }
        return FeedPage(seen.values.toList(), router?.let { findChildPaths(it) }.orEmpty())
    }

    private fun findChildPaths(root: JSONObject): List<String> {
        val out = ArrayList<String>()
        fun walk(o: Any?) {
            when (o) {
                is JSONObject -> {
                    val arr = o.optJSONArray("childPages")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val p = arr.optJSONObject(i)?.optString("canonicalPath").orEmpty()
                            if (p.startsWith("/template/")) out.add(p)
                        }
                    } else for (k in o.keys()) walk(o.opt(k))
                }
                is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i))
            }
        }
        walk(root)
        return out.distinct()
    }

    // ---- HTTP -------------------------------------------------------------------------

    private fun httpGet(raw: String): String {
        var current = raw
        repeat(5) {
            val url = URL(current)
            val host = url.host.lowercase(Locale.ROOT).trimEnd('.')
            require(url.protocol == "https" && (host == "capcut.com" || host.endsWith(".capcut.com"))) {
                "Alamat di luar capcut.com ditolak."
            }
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12000
                readTimeout = 15000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "en-US,en;q=0.8")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect tanpa tujuan.")
                    current = URL(url, loc).toString()
                    return@repeat
                }
                if (code !in 200..299) throw HttpStatusError(code)
                val bytes = conn.inputStream.use { it.readNBytesCapped(MAX_BYTES) }
                return String(bytes, Charsets.UTF_8)
            } finally {
                conn.disconnect()
            }
        }
        error("Terlalu banyak redirect dari CapCut.")
    }

    private fun java.io.InputStream.readNBytesCapped(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            require(out.size() <= limit) { "Respons CapCut terlalu besar." }
        }
        return out.toByteArray()
    }

    // ---- Parsing ----------------------------------------------------------------------

    private fun routerData(html: String): JSONObject? {
        val m = Regex("""id="__MODERN_ROUTER_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(html)
            ?: return null
        return runCatching { JSONObject(m.groupValues[1]) }.getOrNull()
    }

    private fun fnArgs(html: String): List<JSONArray> =
        Regex("""data-fn-args='(.*?)'""", RegexOption.DOT_MATCHES_ALL).findAll(html).mapNotNull {
            runCatching { JSONArray(unescapeHtml(it.groupValues[1])) }.getOrNull()
        }.toList()

    private fun unescapeHtml(s: String): String =
        s.replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** aggregationData.videoTemplateLists = [{tagId, tagName, href}, ...] */
    private fun findTagList(root: JSONObject): List<CapCutFeedCategory> {
        var found: JSONArray? = null
        fun walk(o: Any?) {
            if (found != null) return
            when (o) {
                is JSONObject -> {
                    val arr = o.optJSONArray("videoTemplateLists")
                    if (arr != null) { found = arr; return }
                    for (k in o.keys()) walk(o.opt(k))
                }
                is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i))
            }
        }
        walk(root)
        val arr = found ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val g = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = g.optString("tagId").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CapCutFeedCategory(id, prettify(g.optString("tagName").ifBlank { id }))
        }
    }

    private fun collectTemplates(node: Any?, sink: (List<CapCutFeedItem>) -> Unit) {
        when (node) {
            is JSONObject -> for (k in node.keys()) {
                val v = node.opt(k)
                if (k == "videoTemplates" && v is JSONArray) sink(parseArray(v)) else collectTemplates(v, sink)
            }
            is JSONArray -> for (i in 0 until node.length()) collectTemplates(node.opt(i), sink)
        }
    }

    private fun parseItems(group: JSONObject): List<CapCutFeedItem> {
        val out = ArrayList<CapCutFeedItem>()
        collectTemplates(group) { out.addAll(it) }
        return out.distinctBy { it.id }
    }

    private fun parseArray(arr: JSONArray): List<CapCutFeedItem> = (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("templateId")
        val page = o.optString("templateURL")
        val cover = o.optString("coverUrl")
        if (id.isBlank() || page.isBlank() || !cover.startsWith("https://")) return@mapNotNull null
        val sd = o.optJSONObject("structuredData")
        CapCutFeedItem(
            id = id,
            title = o.optString("title").trim(),
            useCount = o.optLong("useCount"),
            likeCount = o.optLong("likeCount"),
            durationMs = o.optLong("templateDuration"),
            coverUrl = cover,
            templateUrl = page,
            videoUrl = o.optString("videoUrl"),
            clips = sd?.optInt("clipsCount") ?: 0,
            ratio = sd?.optString("aspectRatio").orEmpty(),
        )
    }

    private fun prettify(tag: String): String {
        val t = tag.replace('-', ' ').replace('_', ' ').trim()
        return t.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

    /** Case-insensitive keyword matcher over loaded template titles, URLs/slugs, and ratios. */
    fun filterItems(query: String, items: List<CapCutFeedItem>): List<CapCutFeedItem> {
        val tokens = query.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }
            .distinct()
        val unique = items.distinctBy { it.id }
        if (tokens.isEmpty()) return unique
        val exactPhrase = query.trim().lowercase(Locale.ROOT)

        fun haystack(item: CapCutFeedItem): String =
            "${item.title} ${item.templateUrl} ${item.ratio} ${item.id}".lowercase(Locale.ROOT)

        val allMatch = unique.filter { item ->
            val h = haystack(item)
            tokens.all { h.contains(it) }
        }
        val candidates = if (allMatch.isNotEmpty() || tokens.size == 1) {
            allMatch
        } else {
            unique.filter { item ->
                val h = haystack(item)
                tokens.any { h.contains(it) }
            }
        }
        return candidates.sortedByDescending { item ->
            val h = haystack(item)
            val titleLower = item.title.lowercase(Locale.ROOT)
            (if (titleLower.contains(exactPhrase)) 100 else 0) +
                tokens.count { h.contains(it) } * 10
        }
    }

    /**
     * Searches live CapCut template listings for [query]: checks already-loaded items, resolves
     * topic slugs (`/template/<slug>` and `/template/social/<slug>`), and scans matching category
     * pages + child sub-category paths on `capcut.com`.
     */
    fun searchCatalog(
        query: String,
        categories: List<CapCutFeedCategory>,
        loaded: List<CapCutFeedItem>,
    ): List<CapCutFeedItem> {
        val clean = query.trim()
        if (clean.isEmpty()) return loaded.distinctBy { it.id }

        val byId = LinkedHashMap<String, CapCutFeedItem>()
        for (item in filterItems(clean, loaded)) {
            byId[item.id] = item
        }

        val tokens = clean.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }
            .distinct()
        val slug = tokens.joinToString("-")
        val seenPaths = HashSet<String>()
        val extraChildPaths = ArrayList<String>()

        if (slug.length in 2..40) {
            for (candidate in listOf("/template/$slug", "/template/social/$slug")) {
                if (!seenPaths.add(candidate)) continue
                val res = runCatching { fetchPath(candidate, 1) }.getOrNull() ?: continue
                res.items.forEach { byId.putIfAbsent(it.id, it) }
                extraChildPaths.addAll(res.children)
                if (byId.size >= 8) break
            }
        }

        val matchingCats = categories.filter { c ->
            val hay = "${c.tagId} ${c.label}".lowercase(Locale.ROOT)
            tokens.any { hay.contains(it) }
        }
        val probePaths = ArrayList<String>()
        matchingCats.forEach { probePaths.add("/template/${it.tagId}") }
        extraChildPaths.filter { p -> tokens.any { p.lowercase(Locale.ROOT).contains(it) } }
            .forEach { probePaths.add(it) }
        listOf("/template/editors-pick", "/template/social", "/template/effects", "/template/record")
            .forEach { probePaths.add(it) }
        // Every other category too: a matching template can sit under any of them.
        categories.forEach { probePaths.add("/template/${it.tagId}") }

        var fetches = 0
        for (p in probePaths.distinct()) {
            if (byId.size >= SEARCH_RESULTS || fetches >= SEARCH_PAGES) break
            val startPage = if (matchingCats.any { "/template/${it.tagId}" == p }) 1 else 2
            for (pg in startPage..4) {
                if (byId.size >= SEARCH_RESULTS || fetches >= SEARCH_PAGES) break
                val key = "$p?page=$pg"
                if (!seenPaths.add(key)) continue
                fetches++
                val page = runCatching { fetchPath(p, pg) }.getOrNull() ?: break
                if (page.items.isEmpty()) break
                filterItems(clean, page.items).forEach { byId.putIfAbsent(it.id, it) }
                if (pg == 1 && matchingCats.any { "/template/${it.tagId}" == p }) {
                    // Topic-matching category itself is relevant even if individual titles lack keywords.
                    page.items.forEach { byId.putIfAbsent(it.id, it) }
                }
                page.children
                    .filter { child -> tokens.any { child.lowercase(Locale.ROOT).contains(it) } }
                    .forEach { child ->
                        if (byId.size < SEARCH_RESULTS && fetches < SEARCH_PAGES && seenPaths.add("$child?page=1")) {
                            fetches++
                            runCatching { fetchPath(child, 1) }.getOrNull()?.items?.forEach {
                                byId.putIfAbsent(it.id, it)
                            }
                        }
                    }
            }
        }

        return byId.values.toList()
    }
}

/**
 * Endless-feed cursor for one category tab. CapCut only serves a limited number of pages per
 * listing, so the cursor chains listings: category pages -> its sub-categories -> [extraRoots].
 * It returns only templates not seen before and is exhausted when every listing ran dry.
 */
class CapCutFeedCursor(
    private val rootPath: String,
    initialItems: List<CapCutFeedItem>,
    extraRoots: List<String> = emptyList(),
) {
    private val seen = initialItems.mapTo(HashSet()) { it.id }
    private val queue = ArrayDeque<String>().apply { addAll(extraRoots) }
    private var path = rootPath
    private var page = 1
    private var childrenScanned = false

    var exhausted = false
        private set

    /** Blocking; call from IO. Returns fresh items, or empty only when [exhausted] (or after maxFetches dry pages). */
    fun next(maxFetches: Int = 8): List<CapCutFeedItem> {
        var fetches = 0
        while (!exhausted && fetches < maxFetches) {
            fetches++
            var data = CapCutFeedClient.fetchPath(path, page + 1)
            if (data.items.isEmpty()) data = CapCutFeedClient.fetchPath(path, page + 1) // CapCut sometimes serves a degraded page once
            if (!childrenScanned && path == rootPath && data.children.isNotEmpty()) {
                childrenScanned = true
                data.children.asReversed().forEach { if (it != rootPath && it !in queue) queue.addFirst(it) }
            }
            if (data.items.isEmpty()) {
                val following = queue.removeFirstOrNull()
                if (following == null) exhausted = true else { path = following; page = 0 }
                continue
            }
            page++
            val fresh = data.items.filter { seen.add(it.id) }
            if (fresh.isNotEmpty()) return fresh
        }
        if (queue.isEmpty()) exhausted = true
        return emptyList()
    }
}

/** 1823550 -> "1.8M", 164300 -> "164.3K", 908 -> "908" (same style CapCut uses). */
internal fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
    n >= 1_000 -> String.format(Locale.US, "%.1fK", n / 1_000.0).replace(".0K", "K")
    else -> n.toString()
}
