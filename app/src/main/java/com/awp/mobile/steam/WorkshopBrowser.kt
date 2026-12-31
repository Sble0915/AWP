package com.awp.mobile.steam

import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Queries Wallpaper Engine (AppID 431960) Steam Workshop items directly via Steam's
 * public browse endpoint + official GetPublishedFileDetails Web API (zero API key needed).
 * Supports simultaneous filtering for Scene/Video, Age Rating, Resolution, Anime, and AI exclusion.
 */
object WorkshopBrowser {
    const val WALLPAPER_ENGINE_APP_ID = 431960
    private val PUBLISHED_ID_JSON_RE = Regex("""\\?"publishedfileid\\?"\s*:\s*\\?"(\d{5,15})\\?"""")
    private val DETAIL_LINK_RE = Regex("""sharedfiles/filedetails/\?id=(\d{5,15})""")
    private val BASE_EXCLUDED_TAGS = setOf("web", "application", "asset", "preset")
    private val AI_MARKER_RE = Regex(
        """(?i)(?:\bai[- ]?generated\b|\bai[- ]?art\b|\bmidjourney\b|\bstable\s*diffusion\b|\bnovelai\b|\bniji(?:journey)?\b|\bcomfyui\b|\bdall[- ]?e\b|\bai\s*그림|\bai\s*생성|ai绘画|ai作画|ai生成|[\[(]\s*ai\s*[\])])"""
    )

    fun isLikelyAiGenerated(item: WorkshopItem): Boolean {
        if (AI_MARKER_RE.containsMatchIn(item.title)) return true
        if (AI_MARKER_RE.containsMatchIn(item.shortDescription)) return true
        return item.tags.any { AI_MARKER_RE.containsMatchIn(it) }
    }

    internal fun buildBrowseUrl(
        sort: WorkshopSort,
        filter: WorkshopFilter,
        searchText: String,
        page: Int,
    ): String {
        val effectiveSort = if (searchText.isNotBlank() && sort == WorkshopSort.TRENDING) {
            "textsearch"
        } else {
            sort.steamSort
        }
        val sb = StringBuilder(
            "https://steamcommunity.com/workshop/browse/?appid=$WALLPAPER_ENGINE_APP_ID" +
                "&browsesort=$effectiveSort" +
                "&section=readytouseitems" +
                "&p=${page.coerceAtLeast(1)}"
        )
        if (searchText.isNotBlank() && effectiveSort != "textsearch") {
            sb.append("&days=-1")
        }

        fun addRequired(tag: String) {
            sb.append("&requiredtags%5B%5D=").append(URLEncoder.encode(tag, "UTF-8"))
        }

        fun addExcluded(tag: String) {
            sb.append("&excludedtags%5B%5D=").append(URLEncoder.encode(tag, "UTF-8"))
        }

        addRequired("Wallpaper")
        addExcluded("Web")
        addExcluded("Application")
        addExcluded("Asset")
        addExcluded("Preset")

        if (filter.includeScene && !filter.includeVideo) {
            addRequired("Scene")
            addExcluded("Video")
        } else if (!filter.includeScene && filter.includeVideo) {
            addRequired("Video")
            addExcluded("Scene")
        }

        if (!filter.includeEveryone && filter.includeQuestionable && !filter.includeMature) {
            addRequired("Questionable")
            addExcluded("Everyone")
            addExcluded("Mature")
        } else if (!filter.includeEveryone && !filter.includeQuestionable && filter.includeMature) {
            addRequired("Mature")
            addExcluded("Everyone")
            addExcluded("Questionable")
        } else {
            if (!filter.includeEveryone) addExcluded("Everyone")
            if (!filter.includeQuestionable) addExcluded("Questionable")
            if (!filter.includeMature) addExcluded("Mature")
        }

        if (filter.resolution != "전체") {
            addRequired(filter.resolution)
        }

        when (filter.animeFilter) {
            AnimeFilter.ALL -> Unit
            AnimeFilter.EXCLUDE -> addExcluded("Anime")
            AnimeFilter.ONLY -> addRequired("Anime")
        }

        if (searchText.isNotBlank()) {
            sb.append("&searchtext=").append(URLEncoder.encode(searchText.trim(), "UTF-8"))
        }

        return sb.toString()
    }

    fun applyClientFilters(
        items: List<WorkshopItem>,
        filter: WorkshopFilter,
        blockedIds: Set<String> = emptySet(),
    ): List<WorkshopItem> {
        if (!filter.hasAnyAgeRating) return emptyList()
        return items.filter { item ->
            if (item.id in blockedIds) return@filter false
            val lowerTags = item.tags.map { it.lowercase() }.toSet()
            if (lowerTags.any { it in BASE_EXCLUDED_TAGS }) return@filter false
            if (!filter.includeScene && item.fileType == "Scene") return@filter false
            if (!filter.includeVideo && item.fileType == "Video") return@filter false
            if (item.fileType == "Other" && (!filter.includeScene || !filter.includeVideo)) return@filter false
            val ageAllowed = when {
                "mature" in lowerTags -> filter.includeMature
                "questionable" in lowerTags -> filter.includeQuestionable
                "everyone" in lowerTags -> filter.includeEveryone
                else -> filter.includeEveryone
            }
            if (!ageAllowed) return@filter false
            when (filter.animeFilter) {
                AnimeFilter.ALL -> Unit
                AnimeFilter.EXCLUDE -> if ("anime" in lowerTags) return@filter false
                AnimeFilter.ONLY -> if ("anime" !in lowerTags) return@filter false
            }
            if (filter.resolution != "전체" && filter.resolution.lowercase() !in lowerTags) return@filter false
            if (filter.excludeAi && isLikelyAiGenerated(item)) return@filter false
            true
        }
    }

    internal fun extractWorkshopIdsFromHtml(
        html: String,
        blockedIds: Set<String> = emptySet(),
    ): List<String> {
        val jsonIds = LinkedHashSet<String>()
        for (match in PUBLISHED_ID_JSON_RE.findAll(html)) {
            val id = match.groupValues[1]
            if (id !in blockedIds) jsonIds.add(id)
        }
        if (jsonIds.isNotEmpty()) {
            return jsonIds.toList()
        }
        val fallbackIds = LinkedHashSet<String>()
        for (match in DETAIL_LINK_RE.findAll(html)) {
            val id = match.groupValues[1]
            if (id !in blockedIds) fallbackIds.add(id)
        }
        return fallbackIds.toList()
    }

    fun browse(
        sort: WorkshopSort = WorkshopSort.TRENDING,
        filter: WorkshopFilter = WorkshopFilter(),
        searchText: String = "",
        page: Int = 1,
        blockedIds: Set<String> = emptySet(),
    ): List<WorkshopItem> {
        if (!filter.includeScene && !filter.includeVideo) return emptyList()
        if (!filter.hasAnyAgeRating) return emptyList()

        val html = httpGet(
            url = buildBrowseUrl(sort, filter, searchText, page),
            allowMatureCookie = filter.includeMature,
        )
        val ids = extractWorkshopIdsFromHtml(html, blockedIds)
        if (ids.isEmpty()) return emptyList()

        val items = fetchDetailsBatch(ids)
        return applyClientFilters(items, filter, blockedIds)
    }

    fun fetchDetails(workshopId: String): WorkshopItem? {
        return fetchDetailsBatch(listOf(workshopId)).firstOrNull()
    }

    fun fetchDetailsBatch(ids: List<String>): List<WorkshopItem> {
        if (ids.isEmpty()) return emptyList()
        val form = StringBuilder("itemcount=${ids.size}")
        ids.forEachIndexed { idx, id ->
            form.append("&publishedfileids%5B$idx%5D=$id")
        }

        val conn = (URL("https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("User-Agent", "AWP-Android/0.2.4")
        }

        val body = try {
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use {
                it.write(form.toString())
                it.flush()
            }
            conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val root = JSONObject(body)
        val arr = root.optJSONObject("response")?.optJSONArray("publishedfiledetails") ?: return emptyList()
        val byId = LinkedHashMap<String, WorkshopItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("result", 0) != 1) continue
            val id = obj.optString("publishedfileid", "")
            if (id.isBlank()) continue
            val tagsArr = obj.optJSONArray("tags")
            val tags = ArrayList<String>()
            if (tagsArr != null) {
                for (j in 0 until tagsArr.length()) {
                    val t = tagsArr.optJSONObject(j)?.optString("tag", "") ?: ""
                    if (t.isNotBlank()) tags.add(t)
                }
            }
            val lowerTags = tags.map { it.lowercase() }.toSet()
            val fileType = when {
                "video" in lowerTags -> "Video"
                "scene" in lowerTags -> "Scene"
                else -> "Other"
            }
            val rawDesc = obj.optString("description", "")
                .replace(Regex("""\[[^\]]+]"""), "")
                .trim()
                .take(240)
            byId[id] = WorkshopItem(
                id = id,
                title = obj.optString("title", "Workshop #$id").ifBlank { "Workshop #$id" },
                previewUrl = obj.optString("preview_url", ""),
                fileSize = obj.optString("file_size", "0").toLongOrNull() ?: 0L,
                subscriptions = obj.optInt("subscriptions", 0),
                tags = tags,
                shortDescription = rawDesc,
                fileType = fileType,
                hcontentFile = obj.optString("hcontent_file", "0").toLongOrNull() ?: 0L,
                fileUrl = obj.optString("file_url", ""),
                consumerAppId = obj.optInt("consumer_app_id", WALLPAPER_ENGINE_APP_ID),
            )
        }
        return ids.mapNotNull { byId[it] }
    }

    private fun httpGet(url: String, allowMatureCookie: Boolean = false): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 15_000
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
            )
            setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8")
            if (allowMatureCookie) {
                setRequestProperty("Cookie", "wants_mature_content=1; birthtime=568022401; lastagecheckage=1-0-1988")
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            if (code !in 200..299) {
                throw IllegalStateException("Steam Workshop HTTP $code")
            }
            stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
