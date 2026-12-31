package com.awp.mobile.steam

import android.content.Context
import com.awp.mobile.core.SceneRepacker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class SteamManager private constructor(context: Context) {
    companion object {
        @Volatile
        private var INSTANCE: SteamManager? = null

        fun getInstance(context: Context): SteamManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SteamManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private val sessionStore = SteamSessionStore(context.applicationContext)
    private val _authState = MutableStateFlow<SteamAuthState>(
        if (sessionStore.hasSavedSession()) {
            SteamAuthState.LoggedIn(sessionStore.username, sessionStore.steamId64)
        } else {
            SteamAuthState.LoggedOut
        }
    )
    val authState: StateFlow<SteamAuthState> = _authState.asStateFlow()

    private val bridge = SteamBridge(object : SteamBridge.Listener {
        override fun onConnecting() {
            if (!sessionStore.hasSavedSession() || _authState.value !is SteamAuthState.LoggedIn) {
                _authState.value = SteamAuthState.Connecting
            }
        }

        override fun onWaitingMobileApproval(username: String, canFallbackToCode: Boolean) {
            _authState.value = SteamAuthState.WaitingMobileApproval(username, canFallbackToCode)
        }

        override fun onNeedsGuardCode(isEmail: Boolean, message: String) {
            _authState.value = SteamAuthState.NeedsGuardCode(isEmail, message)
        }

        override fun onLoggedIn(username: String, steamId64: String, refreshToken: String, cellId: Int) {
            sessionStore.saveSession(username, refreshToken, steamId64)
            sessionStore.cellId = cellId
            _authState.value = SteamAuthState.LoggedIn(username, steamId64)
        }

        override fun onSocketDisconnected() {
            // Transient CM WebSocket drop (e.g., while switching to Wallpaper Engine) does NOT log the user out.
            if (sessionStore.hasSavedSession()) {
                _authState.value = SteamAuthState.LoggedIn(sessionStore.username, sessionStore.steamId64)
            } else {
                _authState.value = SteamAuthState.LoggedOut
            }
        }

        override fun onSessionExpired(message: String) {
            sessionStore.clear()
            _authState.value = SteamAuthState.Error(message)
        }

        override fun onLoggedOut() {
            _authState.value = SteamAuthState.LoggedOut
        }

        override fun onError(message: String) {
            _authState.value = SteamAuthState.Error(message)
        }
    })

    fun hasSavedSession(): Boolean = sessionStore.hasSavedSession()

    fun savedUsername(): String = sessionStore.username

    fun isLoggedIn(): Boolean = bridge.isConnectedAndLoggedIn || sessionStore.hasSavedSession()

    fun autoLoginIfSaved() {
        if (sessionStore.hasSavedSession()) {
            if (_authState.value is SteamAuthState.LoggedOut) {
                _authState.value = SteamAuthState.LoggedIn(sessionStore.username, sessionStore.steamId64)
            }
            bridge.reconnectInBackground(sessionStore.username, sessionStore.refreshToken)
        }
    }

    fun loginWithCredentials(username: String, password: String) {
        bridge.loginWithCredentials(username.trim(), password)
    }

    fun submitGuardCode(code: String) {
        bridge.submitGuardCode(code)
    }

    fun notifyAppResumed() {
        bridge.notifyAppResumed()
        if (sessionStore.hasSavedSession()
            && !bridge.isConnectedAndLoggedIn
            && _authState.value is SteamAuthState.LoggedIn
        ) {
            bridge.reconnectInBackground(sessionStore.username, sessionStore.refreshToken)
        }
    }

    fun switchToGuardCode() {
        bridge.switchToGuardCode()
    }

    fun cancelLogin() {
        bridge.cancelLogin()
    }

    fun logout() {
        sessionStore.clear()
        bridge.logout()
    }

    fun cancelDownload() {
        bridge.cancelDownload()
    }

    suspend fun downloadWorkshopItem(
        item: WorkshopItem,
        destDir: File,
        onProgress: (downloaded: Long, total: Long, status: String) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val fresh = if (item.hcontentFile == 0L && item.fileUrl.isBlank()) {
            WorkshopBrowser.fetchDetails(item.id) ?: item
        } else {
            item
        }

        if (fresh.hcontentFile == 0L && fresh.fileUrl.isNotBlank()) {
            destDir.mkdirs()
            onProgress(0L, fresh.fileSize, "파일 다운로드 중...")
            val tmpFile = File(destDir, "legacy_download.bin")
            val conn = (URL(fresh.fileUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            try {
                val total = conn.contentLengthLong.coerceAtLeast(fresh.fileSize)
                var done = 0L
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        var r = input.read(buf)
                        while (r != -1) {
                            if (!coroutineContext.isActive) {
                                throw java.util.concurrent.CancellationException("사용자가 다운로드를 취소했습니다.")
                            }
                            output.write(buf, 0, r)
                            done += r
                            onProgress(done, total, "다운로드 중...")
                            r = input.read(buf)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            val extracted = File(destDir, "extracted")
            val header = ByteArray(4)
            tmpFile.inputStream().use { it.read(header) }
            if (header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) {
                val root = tmpFile.inputStream().use { SceneRepacker.extractZipToDir(it, extracted) }
                tmpFile.delete()
                return@withContext root
            }
            return@withContext destDir
        }

        if (fresh.hcontentFile == 0L) {
            throw IllegalStateException("워크샵 항목(${fresh.id})의 다운로드 매니페스트 정보가 없습니다.")
        }

        if (!bridge.isConnectedAndLoggedIn) {
            if (!sessionStore.hasSavedSession()) {
                throw IllegalStateException("Steam 로그인이 필요합니다.")
            }
            onProgress(0L, 0L, "Steam 세션 자동 재연결 중...")
            try {
                bridge.ensureConnectedWithToken(sessionStore.username, sessionStore.refreshToken)
            } catch (see: SteamBridge.SessionExpiredException) {
                sessionStore.clear()
                val msg = see.message ?: "Steam 로그인 토큰이 만료되었습니다. 다시 로그인해 주세요."
                _authState.value = SteamAuthState.Error(msg)
                throw IllegalStateException(msg)
            } catch (e: Exception) {
                throw IllegalStateException("Steam 재연결 실패: ${e.message ?: e.javaClass.simpleName}")
            }
        }

        val depotId = if (fresh.consumerAppId > 0) fresh.consumerAppId else SteamBridge.WALLPAPER_ENGINE_APP_ID
        bridge.downloadWorkshopDepot(depotId, fresh.hcontentFile, destDir) { d, t, s ->
            onProgress(d, t, s)
        }
        SceneRepacker.locateWorkshopRoot(destDir)
    }
}
