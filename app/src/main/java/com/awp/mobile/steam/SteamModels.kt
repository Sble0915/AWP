package com.awp.mobile.steam

data class WorkshopItem(
    val id: String,
    val title: String,
    val previewUrl: String,
    val fileSize: Long,
    val subscriptions: Int,
    val tags: List<String>,
    val shortDescription: String,
    val fileType: String, // "Video" | "Scene" | "Other"
    val hcontentFile: Long = 0L,
    val fileUrl: String = "",
    val consumerAppId: Int = 431960,
)

enum class WorkshopSort(val label: String, val steamSort: String) {
    TRENDING("인기순", "trend"),
    MOST_SUBSCRIBED("구독순", "totaluniquesubscribers"),
    RECENT("최신순", "mostrecent"),
}

enum class AnimeFilter(val label: String, val chipLabel: String, val description: String) {
    ALL("포함 (전체)", "Anime: 포함", "Anime 포함 전체 표시"),
    EXCLUDE("제외", "Anime: 제외", "Anime 태그 항목 모두 숨김"),
    ONLY("Anime만", "Anime만", "Anime 태그 항목만 표시"),
}

data class WorkshopFilter(
    val includeScene: Boolean = true,
    val includeVideo: Boolean = true,
    val includeEveryone: Boolean = true,
    val includeQuestionable: Boolean = false,
    val includeMature: Boolean = false,
    val resolution: String = "전체",
    val animeFilter: AnimeFilter = AnimeFilter.ALL,
    val excludeAi: Boolean = false,
) {
    val hasAnyAgeRating: Boolean
        get() = includeEveryone || includeQuestionable || includeMature

    val isDefaultAgeRating: Boolean
        get() = includeEveryone && !includeQuestionable && !includeMature

    val ageRatingChipLabel: String
        get() = when {
            includeEveryone && !includeQuestionable && !includeMature -> "등급: 전체이용가"
            !includeEveryone && includeQuestionable && !includeMature -> "등급: 보호자 동반"
            !includeEveryone && !includeQuestionable && includeMature -> "등급: 성인"
            includeEveryone && includeQuestionable && includeMature -> "등급: 모두"
            includeEveryone && !includeQuestionable && includeMature -> "등급: 전체+성인"
            includeEveryone && includeQuestionable && !includeMature -> "등급: 전체+보호자"
            !includeEveryone && includeQuestionable && includeMature -> "등급: 보호자+성인"
            else -> "등급: 없음"
        }

    val activeExtraCount: Int
        get() = listOf(
            !isDefaultAgeRating,
            animeFilter != AnimeFilter.ALL,
            excludeAi,
            resolution != "전체",
            !includeScene || !includeVideo,
        ).count { it }
}

val RESOLUTION_OPTIONS: List<Pair<String, String>> = listOf(
    "전체" to "전체 해상도",
    "3840 x 2160" to "4K (3840×2160)",
    "2560 x 1440" to "QHD (2560×1440)",
    "1920 x 1080" to "FHD (1920×1080)",
    "Ultrawide 3440 x 1440" to "울트라와이드 (3440×1440)",
    "Ultrawide 2560 x 1080" to "울트라와이드 (2560×1080)",
    "Portrait 2160 x 3840" to "세로 4K (2160×3840)",
    "Portrait 1440 x 2560" to "세로 QHD (1440×2560)",
    "Portrait 1080 x 1920" to "세로 FHD (1080×1920)",
    "Dynamic resolution" to "가변 해상도",
)

fun resolutionLabel(value: String): String =
    RESOLUTION_OPTIONS.firstOrNull { it.first == value }?.second ?: value

sealed class SteamAuthState {
    data object LoggedOut : SteamAuthState()
    data object Connecting : SteamAuthState()
    data class WaitingMobileApproval(
        val username: String,
        val canFallbackToCode: Boolean = false,
    ) : SteamAuthState()
    data class NeedsGuardCode(val isEmail: Boolean, val message: String) : SteamAuthState()
    data class LoggedIn(val username: String, val steamId64: String) : SteamAuthState()
    data class Error(val message: String) : SteamAuthState()
}

object WorkshopUrlParser {
    private val WEB_URL_RE = Regex("""[?&]id=(\d{5,15})""")
    private val STEAM_SCHEME_RE = Regex("""CommunityFilePage/(\d{5,15})""", RegexOption.IGNORE_CASE)
    private val BARE_ID_RE = Regex("""^\s*(\d{7,15})\s*$""")

    fun extractWorkshopId(text: String?): String? {
        if (text.isNullOrBlank()) return null
        BARE_ID_RE.find(text)?.let { return it.groupValues[1] }
        STEAM_SCHEME_RE.find(text)?.let { return it.groupValues[1] }
        WEB_URL_RE.find(text)?.let { return it.groupValues[1] }
        return null
    }
}
