package com.awp.mobile.data

import android.content.Context
import com.awp.mobile.steam.AnimeFilter
import com.awp.mobile.steam.WorkshopFilter

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("awp_settings", Context.MODE_PRIVATE)

    var texCodec: String
        get() = prefs.getString("tex_codec", "etc2") ?: "etc2"
        set(value) = prefs.edit().putString("tex_codec", value).apply()

    var maxTexSize: Int
        get() = prefs.getInt("max_tex_size", 4096)
        set(value) = prefs.edit().putInt("max_tex_size", value).apply()

    /** 0 = auto (responsive to screen width), 2..5 = fixed columns per row */
    var gridColumns: Int
        get() = prefs.getInt("grid_columns", 0)
        set(value) = prefs.edit().putInt("grid_columns", value).apply()

    var workshopFilter: WorkshopFilter
        get() {
            val (includeEveryone, includeQuestionable, includeMature) = if (
                prefs.contains("flt_age_everyone")
                || prefs.contains("flt_age_questionable")
                || prefs.contains("flt_age_mature")
            ) {
                Triple(
                    prefs.getBoolean("flt_age_everyone", true),
                    prefs.getBoolean("flt_age_questionable", false),
                    prefs.getBoolean("flt_age_mature", false),
                )
            } else {
                when (prefs.getString("flt_age_rating", null)) {
                    "QUESTIONABLE" -> Triple(true, true, false)
                    "MATURE" -> Triple(true, true, true)
                    "EVERYONE" -> Triple(true, false, false)
                    else -> if (prefs.getBoolean("flt_mature", false)) {
                        Triple(true, true, true)
                    } else {
                        Triple(true, false, false)
                    }
                }
            }
            val savedAnime = prefs.getString("flt_anime_mode", null)
            val animeFilter = when (savedAnime) {
                AnimeFilter.ALL.name -> AnimeFilter.ALL
                AnimeFilter.EXCLUDE.name -> AnimeFilter.EXCLUDE
                AnimeFilter.ONLY.name -> AnimeFilter.ONLY
                else -> if (prefs.getBoolean("flt_anime", false)) {
                    AnimeFilter.ONLY
                } else {
                    AnimeFilter.ALL
                }
            }
            return WorkshopFilter(
                includeScene = prefs.getBoolean("flt_scene", true),
                includeVideo = prefs.getBoolean("flt_video", true),
                includeEveryone = includeEveryone,
                includeQuestionable = includeQuestionable,
                includeMature = includeMature,
                resolution = prefs.getString("flt_resolution", "전체") ?: "전체",
                animeFilter = animeFilter,
                excludeAi = prefs.getBoolean("flt_exclude_ai", false),
            )
        }
        set(value) {
            prefs.edit()
                .putBoolean("flt_scene", value.includeScene)
                .putBoolean("flt_video", value.includeVideo)
                .putBoolean("flt_age_everyone", value.includeEveryone)
                .putBoolean("flt_age_questionable", value.includeQuestionable)
                .putBoolean("flt_age_mature", value.includeMature)
                .remove("flt_age_rating")
                .remove("flt_mature")
                .putString("flt_resolution", value.resolution)
                .putString("flt_anime_mode", value.animeFilter.name)
                .remove("flt_anime")
                .putBoolean("flt_exclude_ai", value.excludeAi)
                .apply()
        }
}
