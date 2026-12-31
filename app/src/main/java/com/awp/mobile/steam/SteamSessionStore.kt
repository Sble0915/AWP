package com.awp.mobile.steam

import android.content.Context

class SteamSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("awp_steam_session", Context.MODE_PRIVATE)

    var username: String
        get() = prefs.getString("username", "") ?: ""
        set(value) = prefs.edit().putString("username", value).apply()

    var refreshToken: String
        get() = prefs.getString("refresh_token", "") ?: ""
        set(value) = prefs.edit().putString("refresh_token", value).apply()

    var steamId64: String
        get() = prefs.getString("steam_id_64", "") ?: ""
        set(value) = prefs.edit().putString("steam_id_64", value).apply()

    var cellId: Int
        get() = prefs.getInt("cell_id", 0)
        set(value) = prefs.edit().putInt("cell_id", value).apply()

    fun hasSavedSession(): Boolean = username.isNotBlank() && refreshToken.isNotBlank()

    fun saveSession(username: String, refreshToken: String, steamId64: String) {
        prefs.edit()
            .putString("username", username)
            .putString("refresh_token", refreshToken)
            .putString("steam_id_64", steamId64)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
