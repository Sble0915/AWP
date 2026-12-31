package com.awp.mobile.steam;

import com.google.protobuf.ByteString;
import in.dragonbra.javasteam.enums.EDepotFileFlag;
import in.dragonbra.javasteam.enums.EOSType;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.Enums.ESessionPersistence;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_AllowedConfirmation;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_DeviceDetails;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_GetPasswordRSAPublicKey_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_GetPasswordRSAPublicKey_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthTokenPlatformType;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesContentsystemSteamclient.CContentServerDirectory_GetManifestRequestCode_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesContentsystemSteamclient.CContentServerDirectory_GetManifestRequestCode_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesContentsystemSteamclient.CContentServerDirectory_GetServersForSteamPipe_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesContentsystemSteamclient.CContentServerDirectory_GetServersForSteamPipe_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesContentsystemSteamclient.CContentServerDirectory_ServerInfo;
import in.dragonbra.javasteam.rpc.service.ContentServerDirectory;
import in.dragonbra.javasteam.steam.authentication.AuthenticationException;
import in.dragonbra.javasteam.steam.cdn.Client;
import in.dragonbra.javasteam.steam.cdn.Server;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.DepotKeyCallback;
import in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages;
import in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.callback.ServiceMethodResponse;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.types.DepotManifest;
import in.dragonbra.javasteam.types.FileData;
import in.dragonbra.javasteam.util.Strings;
import in.dragonbra.javasteam.util.Utils;
import in.dragonbra.javasteam.util.VZipUtil;
import in.dragonbra.javasteam.util.ZipUtil;
import in.dragonbra.javasteam.util.stream.MemoryStream;
import com.github.luben.zstd.Zstd;
import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure Java bridge around JavaSteam 1.6.0 so Kotlin compilation never hits
 * Kotlin metadata version mismatches with JavaSteam internals.
 */
public final class SteamBridge {
    public static final int WALLPAPER_ENGINE_APP_ID = 431960;
    private static final String AUTH_API_BASE = "https://api.steampowered.com/IAuthenticationService/";
    private static final int VZSTD_HEADER_LEN = 8;  // "VSZa" + crc32
    private static final int VZSTD_FOOTER_LEN = 15; // crc32 + uncompressed size + unknown(4) + "zsv"
    private static final long AUTH_POLL_TIMEOUT_MS = 180_000L;

    static {
        try {
            java.security.Security.removeProvider("BC");
            java.security.Security.insertProviderAt(new org.bouncycastle.jce.provider.BouncyCastleProvider(), 1);
        } catch (Throwable ignored) {
        }
    }

    public interface Listener {
        void onConnecting();
        void onWaitingMobileApproval(String username, boolean canFallbackToCode);
        void onNeedsGuardCode(boolean isEmail, String message);
        void onLoggedIn(String username, String steamId64, String refreshToken, int cellId);
        void onSocketDisconnected();
        void onSessionExpired(String message);
        void onLoggedOut();
        void onError(String message);
    }

    public interface ProgressCallback {
        void onProgress(long downloadedBytes, long totalBytes, String status);
    }

    private final Listener listener;
    private final OkHttpClient authHttpClient = new OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build();
    private final Object pollWakeMonitor = new Object();
    private final Object cmConnectLock = new Object();
    private SteamClient steamClient;
    private CallbackManager callbackManager;
    private SteamUser steamUser;
    private SteamApps steamApps;
    private ContentServerDirectory contentService;
    private Thread pumpThread;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean authInProgress = new AtomicBoolean(false);
    private final AtomicBoolean cancelAuthRequested = new AtomicBoolean(false);
    private final AtomicBoolean switchToCodeRequested = new AtomicBoolean(false);
    private final AtomicBoolean reconnectInProgress = new AtomicBoolean(false);
    private final AtomicBoolean downloadCancelRequested = new AtomicBoolean(false);
    private volatile Call activeDownloadCall = null;
    private volatile boolean isLoggedIn = false;
    private volatile boolean userInitiatedDisconnect = false;
    private volatile int cellId = 0;
    private volatile String currentUsername = "";
    private volatile String currentRefreshToken = "";
    private volatile CompletableFuture<ConnectedCallback> connectedFuture;
    private volatile CompletableFuture<LoggedOnCallback> loggedOnFuture;
    private volatile CompletableFuture<String> pendingGuardCodeFuture;
    private final List<Closeable> subscriptions = new ArrayList<>();

    public SteamBridge(Listener listener) {
        this.listener = listener;
    }

    public static SteamConfiguration createDefaultConfig() {
        return SteamConfiguration.create(b -> b.withDirectoryFetch(true));
    }

    public boolean isLoggedIn() {
        return isLoggedIn;
    }

    public boolean isConnectedAndLoggedIn() {
        return isLoggedIn
            && steamClient != null
            && steamClient.isConnected()
            && contentService != null
            && steamApps != null;
    }

    public static boolean isPermanentTokenFailure(EResult r) {
        return r == EResult.InvalidPassword
            || r == EResult.Expired
            || r == EResult.AccessDenied
            || r == EResult.AccountLogonDenied
            || r == EResult.InvalidLoginAuthCode
            || r == EResult.Revoked
            || r == EResult.AccountDisabled
            || r == EResult.AccountLockedDown;
    }

    public void submitGuardCode(String code) {
        CompletableFuture<String> f = pendingGuardCodeFuture;
        if (f != null && !f.isDone()) {
            f.complete(code == null ? "" : code.trim());
        }
    }

    public void notifyAppResumed() {
        synchronized (pollWakeMonitor) {
            pollWakeMonitor.notifyAll();
        }
    }

    public void switchToGuardCode() {
        switchToCodeRequested.set(true);
        synchronized (pollWakeMonitor) {
            pollWakeMonitor.notifyAll();
        }
    }

    public void cancelLogin() {
        cancelAuthRequested.set(true);
        switchToCodeRequested.set(false);
        CompletableFuture<String> f = pendingGuardCodeFuture;
        if (f != null && !f.isDone()) {
            f.cancel(true);
        }
        synchronized (pollWakeMonitor) {
            pollWakeMonitor.notifyAll();
        }
    }

    private synchronized void ensureClientStarted() throws Exception {
        if (steamClient != null && running.get()) {
            return;
        }
        cleanupInternal();
        userInitiatedDisconnect = false;

        SteamConfiguration config = createDefaultConfig();
        steamClient = new SteamClient(config);
        callbackManager = new CallbackManager(steamClient);
        steamUser = steamClient.getHandler(SteamUser.class);
        steamApps = steamClient.getHandler(SteamApps.class);
        SteamUnifiedMessages unified = steamClient.getHandler(SteamUnifiedMessages.class);
        contentService = unified.createService(ContentServerDirectory.class);

        connectedFuture = new CompletableFuture<>();
        loggedOnFuture = new CompletableFuture<>();

        subscriptions.add(callbackManager.subscribe(ConnectedCallback.class, cb -> {
            CompletableFuture<ConnectedCallback> f = connectedFuture;
            if (f != null && !f.isDone()) {
                f.complete(cb);
            }
        }));
        subscriptions.add(callbackManager.subscribe(DisconnectedCallback.class, cb -> {
            isLoggedIn = false;
            CompletableFuture<ConnectedCallback> cf = connectedFuture;
            if (cf != null && !cf.isDone()) {
                cf.completeExceptionally(new IllegalStateException("Steam 서버 연결이 종료되었습니다."));
            }
            if (!userInitiatedDisconnect && !authInProgress.get()) {
                listener.onSocketDisconnected();
            }
        }));
        subscriptions.add(callbackManager.subscribe(LoggedOnCallback.class, cb -> {
            if (cb.getResult() == EResult.OK) {
                isLoggedIn = true;
                cellId = cb.getCellID();
                String sid = cb.getClientSteamID() != null ? String.valueOf(cb.getClientSteamID().convertToUInt64()) : "";
                listener.onLoggedIn(currentUsername, sid, currentRefreshToken, cellId);
            } else {
                isLoggedIn = false;
            }
            CompletableFuture<LoggedOnCallback> lf = loggedOnFuture;
            if (lf != null && !lf.isDone()) {
                lf.complete(cb);
            }
        }));

        running.set(true);
        pumpThread = new Thread(() -> {
            while (running.get()) {
                try {
                    callbackManager.runWaitCallbacks(500L);
                } catch (Exception ignored) {
                }
            }
        }, "awp-steam-pump");
        pumpThread.setDaemon(true);
        pumpThread.start();
    }

    private void connectCm() throws Exception {
        ensureClientStarted();
        connectedFuture = new CompletableFuture<>();
        steamClient.connect();
        connectedFuture.get(20, TimeUnit.SECONDS);
    }

    public static final class SessionExpiredException extends Exception {
        public SessionExpiredException(String message) {
            super(message);
        }
    }

    public void ensureConnectedWithToken(String username, String refreshToken) throws Exception {
        synchronized (cmConnectLock) {
            if (isConnectedAndLoggedIn()) {
                return;
            }
            currentUsername = username;
            currentRefreshToken = refreshToken;
            LoggedOnCallback cb = logOnWithRetry(username, refreshToken);
            if (cb.getResult() != EResult.OK) {
                if (isPermanentTokenFailure(cb.getResult())) {
                    throw new SessionExpiredException(
                        "Steam 로그인 토큰이 만료되었습니다 (" + cb.getResult() + "). 다시 로그인해 주세요."
                    );
                }
                throw new AuthenticationException("토큰 로그인 실패: " + cb.getResult(), cb.getResult());
            }
        }
    }

    public void reconnectInBackground(String username, String refreshToken) {
        if (isConnectedAndLoggedIn() || authInProgress.get()) {
            return;
        }
        if (!reconnectInProgress.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            try {
                ensureConnectedWithToken(username, refreshToken);
            } catch (SessionExpiredException see) {
                listener.onSessionExpired(see.getMessage());
            } catch (Exception ignored) {
                // Keep saved session and UI LoggedIn state on transient wakeup/network errors
            } finally {
                reconnectInProgress.set(false);
            }
        }, "awp-steam-silent-reconnect").start();
    }

    public void loginWithToken(String username, String refreshToken) {
        new Thread(() -> {
            try {
                listener.onConnecting();
                currentUsername = username;
                currentRefreshToken = refreshToken;
                connectCm();

                loggedOnFuture = new CompletableFuture<>();
                LogOnDetails details = new LogOnDetails();
                details.setUsername(username);
                details.setAccessToken(refreshToken);
                details.setShouldRememberPassword(true);
                details.setClientOSType(EOSType.AndroidUnknown);
                steamUser.logOn(details);

                LoggedOnCallback cb = loggedOnFuture.get(20, TimeUnit.SECONDS);
                if (cb.getResult() != EResult.OK) {
                    listener.onError("토큰 로그인 실패: " + cb.getResult() + " (다시 로그인해 주세요)");
                }
            } catch (Exception e) {
                listener.onError("Steam 연결 실패: " + safeMsg(e));
            }
        }, "awp-steam-token-login").start();
    }

    public static CAuthentication_GetPasswordRSAPublicKey_Response fetchRsaPublicKeyViaHttp(
        OkHttpClient http,
        String username
    ) throws Exception {
        byte[] reqBytes = CAuthentication_GetPasswordRSAPublicKey_Request.newBuilder()
            .setAccountName(username)
            .build()
            .toByteArray();
        String b64 = Base64.getEncoder().encodeToString(reqBytes);
        String encoded = URLEncoder.encode(b64, StandardCharsets.UTF_8.name());
        String url = AUTH_API_BASE + "GetPasswordRSAPublicKey/v1/?origin=https://steamcommunity.com&input_protobuf_encoded=" + encoded;
        Request req = new Request.Builder()
            .url(url)
            .header("User-Agent", "AWP-Android/0.2.3")
            .get()
            .build();
        try (Response resp = http.newCall(req).execute()) {
            byte[] bodyBytes = extractAuthResponseBytes(resp, "GetPasswordRSAPublicKey");
            return CAuthentication_GetPasswordRSAPublicKey_Response.parseFrom(bodyBytes);
        }
    }

    private static String encryptPasswordRsa(String password, String modHex, String expHex) throws Exception {
        BigInteger mod = new BigInteger(modHex, 16);
        BigInteger exp = new BigInteger(expHex, 16);
        PublicKey publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(new RSAPublicKeySpec(mod, exp));
        Cipher cipher = Cipher.getInstance("RSA/None/PKCS1Padding", "BC");
        cipher.init(Cipher.ENCRYPT_MODE, publicKey);
        return Base64.getEncoder().encodeToString(cipher.doFinal(password.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] postAuthProtobuf(OkHttpClient http, String method, byte[] payload, String label) throws Exception {
        String b64 = Base64.getEncoder().encodeToString(payload);
        FormBody form = new FormBody.Builder()
            .add("input_protobuf_encoded", b64)
            .build();
        Request req = new Request.Builder()
            .url(AUTH_API_BASE + method + "/v1/")
            .header("User-Agent", "AWP-Android/0.2.3")
            .post(form)
            .build();
        try (Response resp = http.newCall(req).execute()) {
            return extractAuthResponseBytes(resp, label);
        }
    }

    private static byte[] extractAuthResponseBytes(Response resp, String label) throws Exception {
        if (!resp.isSuccessful()) {
            throw new IOException("Steam Auth HTTP " + resp.code() + " (" + label + ")");
        }
        String eresultHeader = resp.header("X-eresult");
        if (eresultHeader != null && !eresultHeader.isEmpty()) {
            try {
                int code = Integer.parseInt(eresultHeader.trim());
                EResult res = EResult.from(code);
                if (res != EResult.OK) {
                    String errMsg = resp.header("X-error_message");
                    String detail = (errMsg != null && !errMsg.isEmpty()) ? errMsg : ("Failed to " + label);
                    throw new AuthenticationException(detail, res);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        ResponseBody body = resp.body();
        return body == null ? new byte[0] : body.bytes();
    }

    private CAuthentication_BeginAuthSessionViaCredentials_Response beginHttpAuthSession(
        String username,
        String password
    ) throws Exception {
        CAuthentication_GetPasswordRSAPublicKey_Response rsa = fetchRsaPublicKeyViaHttp(authHttpClient, username);
        String encPassword = encryptPasswordRsa(password, rsa.getPublickeyMod(), rsa.getPublickeyExp());

        CAuthentication_DeviceDetails deviceDetails = CAuthentication_DeviceDetails.newBuilder()
            .setDeviceFriendlyName("AWP Android")
            .setOsType(EOSType.AndroidUnknown.code())
            .setPlatformType(EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient)
            .build();

        byte[] reqBytes = CAuthentication_BeginAuthSessionViaCredentials_Request.newBuilder()
            .setAccountName(username)
            .setEncryptedPassword(encPassword)
            .setEncryptionTimestamp(rsa.getTimestamp())
            .setPersistence(ESessionPersistence.k_ESessionPersistence_Persistent)
            .setWebsiteId("Client")
            .setDeviceDetails(deviceDetails)
            .build()
            .toByteArray();

        byte[] respBytes = postAuthProtobuf(authHttpClient, "BeginAuthSessionViaCredentials", reqBytes, "begin auth session");
        return CAuthentication_BeginAuthSessionViaCredentials_Response.parseFrom(respBytes);
    }

    private void updateHttpAuthSessionWithGuardCode(
        long clientId,
        long steamId,
        String code,
        EAuthSessionGuardType codeType
    ) throws Exception {
        byte[] reqBytes = CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request.newBuilder()
            .setClientId(clientId)
            .setSteamid(steamId)
            .setCode(code)
            .setCodeType(codeType)
            .build()
            .toByteArray();
        postAuthProtobuf(authHttpClient, "UpdateAuthSessionWithSteamGuardCode", reqBytes, "submit guard code");
    }

    private CAuthentication_PollAuthSessionStatus_Response pollHttpAuthSessionStatusOnce(
        long clientId,
        ByteString requestId
    ) throws Exception {
        byte[] reqBytes = CAuthentication_PollAuthSessionStatus_Request.newBuilder()
            .setClientId(clientId)
            .setRequestId(requestId)
            .build()
            .toByteArray();
        byte[] respBytes = postAuthProtobuf(authHttpClient, "PollAuthSessionStatus", reqBytes, "poll status");
        return CAuthentication_PollAuthSessionStatus_Response.parseFrom(respBytes);
    }

    public void loginWithCredentials(String username, String password) {
        new Thread(() -> {
            authInProgress.set(true);
            cancelAuthRequested.set(false);
            switchToCodeRequested.set(false);
            try {
                listener.onConnecting();
                currentUsername = username;

                // Stateless HTTPS protobuf flow: switching to the Steam Mobile App on the same device
                // never drops a persistent CM WebSocket mid-approval.
                CAuthentication_BeginAuthSessionViaCredentials_Response session = beginHttpAuthSession(username, password);
                long clientId = session.getClientId();
                long steamId = session.getSteamid();
                ByteString requestId = session.getRequestId();
                float interval = session.getInterval();
                List<CAuthentication_AllowedConfirmation> confirmations = session.getAllowedConfirmationsList();

                boolean hasDeviceCode = hasConfirmationType(confirmations, EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode);
                EAuthSessionGuardType preferred = selectPreferredConfirmation(confirmations);
                String associatedMsg = findAssociatedMessage(confirmations, preferred);

                if (preferred == EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation
                    || preferred == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation) {
                    listener.onWaitingMobileApproval(username, hasDeviceCode);
                } else if (preferred == EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode
                    || preferred == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode) {
                    submitHttpGuardCodeWithRetry(clientId, steamId, preferred, associatedMsg);
                }

                CAuthentication_PollAuthSessionStatus_Response poll =
                    pollHttpAuthSession(username, clientId, steamId, requestId, interval, hasDeviceCode);
                if (cancelAuthRequested.get()) {
                    listener.onLoggedOut();
                    return;
                }

                currentUsername = (poll.getAccountName() != null && !poll.getAccountName().isEmpty())
                    ? poll.getAccountName() : username;
                currentRefreshToken = poll.getRefreshToken() != null ? poll.getRefreshToken() : "";

                // Connect to CM only after refreshToken is secured in foreground
                LoggedOnCallback cb = logOnWithRetry(currentUsername, currentRefreshToken);
                if (cb.getResult() != EResult.OK) {
                    listener.onError("Steam 로그온 실패: " + cb.getResult());
                }
            } catch (CancellationException ignored) {
                if (cancelAuthRequested.get()) {
                    listener.onLoggedOut();
                } else {
                    listener.onError("Steam 로그인 대기 중 연결이 취소되었습니다. 다시 시도해 주세요.");
                }
            } catch (AuthenticationException ae) {
                listener.onError(formatAuthError(ae));
            } catch (Exception e) {
                listener.onError("Steam 로그인 오류: " + safeMsg(e));
            } finally {
                authInProgress.set(false);
                switchToCodeRequested.set(false);
                pendingGuardCodeFuture = null;
            }
        }, "awp-steam-cred-login").start();
    }

    private LoggedOnCallback logOnWithRetry(String accountName, String refreshToken) throws Exception {
        Exception lastErr = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                connectCm();
                loggedOnFuture = new CompletableFuture<>();
                LogOnDetails logOn = new LogOnDetails();
                logOn.setUsername(accountName);
                logOn.setAccessToken(refreshToken);
                logOn.setShouldRememberPassword(true);
                logOn.setClientOSType(EOSType.AndroidUnknown);
                steamUser.logOn(logOn);
                return loggedOnFuture.get(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                lastErr = e;
                if (attempt == 0) {
                    try {
                        Thread.sleep(1000L);
                    } catch (InterruptedException ie) {
                        throw e;
                    }
                }
            }
        }
        throw lastErr;
    }

    private static String formatAuthError(AuthenticationException ae) {
        EResult r = ae.getResult();
        if (r == EResult.InvalidPassword) {
            return "Steam 아이디 또는 비밀번호가 올바르지 않습니다.";
        }
        if (r == EResult.FileNotFound || r == EResult.Expired) {
            return "Steam 로그인 승인 세션이 만료되었거나 거부되었습니다. 다시 시도해 주세요.";
        }
        if (r == EResult.AccountLoginDeniedThrottle || r == EResult.RateLimitExceeded) {
            return "로그인 시도가 너무 많습니다. 잠시 후 다시 시도해 주세요.";
        }
        return "Steam 인증 실패 (" + r + "): " + safeMsg(ae);
    }

    private static boolean hasConfirmationType(
        List<CAuthentication_AllowedConfirmation> list,
        EAuthSessionGuardType target
    ) {
        if (list == null) return false;
        for (CAuthentication_AllowedConfirmation c : list) {
            if (c.getConfirmationType() == target) return true;
        }
        return false;
    }

    private static EAuthSessionGuardType selectPreferredConfirmation(List<CAuthentication_AllowedConfirmation> list) {
        if (list == null || list.isEmpty()) {
            return EAuthSessionGuardType.k_EAuthSessionGuardType_None;
        }
        boolean hasDeviceCode = false;
        boolean hasEmailCode = false;
        boolean hasEmailConf = false;
        for (CAuthentication_AllowedConfirmation c : list) {
            EAuthSessionGuardType t = c.getConfirmationType();
            if (t == EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation) {
                return t;
            } else if (t == EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode) {
                hasDeviceCode = true;
            } else if (t == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode) {
                hasEmailCode = true;
            } else if (t == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation) {
                hasEmailConf = true;
            }
        }
        if (hasEmailConf) return EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation;
        if (hasDeviceCode) return EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode;
        if (hasEmailCode) return EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode;
        return EAuthSessionGuardType.k_EAuthSessionGuardType_None;
    }

    private static String findAssociatedMessage(
        List<CAuthentication_AllowedConfirmation> list,
        EAuthSessionGuardType target
    ) {
        if (list == null) return "";
        for (CAuthentication_AllowedConfirmation c : list) {
            if (c.getConfirmationType() == target && c.getAssociatedMessage() != null) {
                return c.getAssociatedMessage();
            }
        }
        return "";
    }

    private void submitHttpGuardCodeWithRetry(
        long clientId,
        long steamId,
        EAuthSessionGuardType type,
        String associatedMsg
    ) throws Exception {
        boolean isEmail = type == EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (cancelAuthRequested.get()) {
                throw new CancellationException("사용자 취소");
            }
            boolean prevWrong = attempt > 0;
            String prompt;
            if (isEmail) {
                prompt = prevWrong
                    ? "이메일 코드가 올바르지 않습니다. 다시 입력해 주세요."
                    : "이메일(" + associatedMsg + ")로 발송된 인증 코드를 입력해 주세요.";
            } else {
                prompt = prevWrong
                    ? "코드가 올바르지 않습니다. Steam Guard 5자리 코드를 다시 입력해 주세요."
                    : "Steam 모바일 앱의 Steam Guard 5자리 코드를 입력해 주세요.";
            }
            pendingGuardCodeFuture = new CompletableFuture<>();
            listener.onNeedsGuardCode(isEmail, prompt);
            String code = pendingGuardCodeFuture.get(180, TimeUnit.SECONDS);
            try {
                updateHttpAuthSessionWithGuardCode(clientId, steamId, code, type);
                return;
            } catch (AuthenticationException ae) {
                EResult r = ae.getResult();
                if (r == EResult.TwoFactorCodeMismatch || r == EResult.InvalidLoginAuthCode) {
                    continue;
                }
                throw ae;
            }
        }
        throw new IllegalStateException("Steam Guard 코드 입력 횟수를 초과했습니다.");
    }

    /**
     * Stateless HTTPS polling loop for Steam's authentication session.
     * Wakes immediately on notifyAppResumed() or switchToGuardCode().
     */
    private CAuthentication_PollAuthSessionStatus_Response pollHttpAuthSession(
        String username,
        long initialClientId,
        long steamId,
        ByteString requestId,
        float intervalSec,
        boolean hasDeviceCode
    ) throws Exception {
        long clientId = initialClientId;
        long deadline = System.currentTimeMillis() + AUTH_POLL_TIMEOUT_MS;
        long pollIntervalMs = Math.max(2500L, (long) (intervalSec * 1000.0f));
        long nextSleepMs = 1500L;

        while (System.currentTimeMillis() < deadline) {
            if (cancelAuthRequested.get()) {
                throw new CancellationException("사용자 취소");
            }
            if (switchToCodeRequested.getAndSet(false) && hasDeviceCode) {
                submitHttpGuardCodeWithRetry(clientId, steamId, EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode, "");
                nextSleepMs = 500L;
                continue;
            }
            synchronized (pollWakeMonitor) {
                try {
                    pollWakeMonitor.wait(nextSleepMs);
                } catch (InterruptedException ie) {
                    if (cancelAuthRequested.get()) {
                        throw new CancellationException("사용자 취소");
                    }
                }
            }
            nextSleepMs = pollIntervalMs;

            if (cancelAuthRequested.get()) {
                throw new CancellationException("사용자 취소");
            }
            if (switchToCodeRequested.getAndSet(false) && hasDeviceCode) {
                submitHttpGuardCodeWithRetry(clientId, steamId, EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode, "");
                nextSleepMs = 500L;
                continue;
            }

            try {
                CAuthentication_PollAuthSessionStatus_Response resp =
                    pollHttpAuthSessionStatusOnce(clientId, requestId);
                if (resp.getNewClientId() != 0L) {
                    clientId = resp.getNewClientId();
                }
                if (resp.getRefreshToken() != null && !resp.getRefreshToken().isEmpty()) {
                    return resp;
                }
            } catch (AuthenticationException ae) {
                EResult r = ae.getResult();
                if (r == EResult.ServiceUnavailable || r == EResult.TryAnotherCM || r == EResult.Timeout) {
                    continue;
                }
                throw ae;
            } catch (IOException ignored) {
                // Network may still be waking up after returning from Steam Mobile App
            } catch (Exception ignored) {
                // Retry until deadline or explicit cancel
            }
        }
        throw new TimeoutException("모바일 앱 승인 대기 시간이 초과되었습니다 (3분). 다시 시도해 주세요.");
    }

    public void logout() {
        userInitiatedDisconnect = true;
        cancelLogin();
        isLoggedIn = false;
        currentRefreshToken = "";
        cleanupInternal();
        listener.onLoggedOut();
    }

    private synchronized void cleanupInternal() {
        running.set(false);
        for (Closeable c : subscriptions) {
            try {
                c.close();
            } catch (Exception ignored) {
            }
        }
        subscriptions.clear();
        if (steamUser != null) {
            try {
                steamUser.logOff();
            } catch (Exception ignored) {
            }
        }
        if (steamClient != null) {
            try {
                steamClient.disconnect();
            } catch (Exception ignored) {
            }
        }
        steamClient = null;
        callbackManager = null;
        steamUser = null;
        steamApps = null;
        contentService = null;
    }

    /**
     * Decrypts a Steam depot chunk with depotKey and decompresses VSZa (Zstd),
     * VZ (LZMA/VZip), or PK (ZIP) payloads into dest.
     */
    public static int decryptAndDecompressChunk(
        byte[] encrypted,
        byte[] depotKey,
        byte[] dest,
        int expectedUncompressedLen,
        int expectedAdler32
    ) throws Exception {
        if (encrypted == null || encrypted.length < 17) {
            throw new IOException("암호화된 청크 데이터가 너무 짧습니다.");
        }
        if (dest == null || dest.length < expectedUncompressedLen) {
            throw new IllegalArgumentException("출력 버퍼 크기가 청크 크기보다 작습니다.");
        }

        SecretKeySpec keySpec = new SecretKeySpec(depotKey, "AES");
        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding", "BC");
        ecb.init(Cipher.DECRYPT_MODE, keySpec);
        byte[] iv = ecb.doFinal(encrypted, 0, 16);

        Cipher cbc = Cipher.getInstance("AES/CBC/PKCS7Padding", "BC");
        cbc.init(Cipher.DECRYPT_MODE, keySpec, new IvParameterSpec(iv));
        byte[] decrypted = cbc.doFinal(encrypted, 16, encrypted.length - 16);
        int decryptedLen = decrypted.length;

        int written;
        if (decryptedLen >= VZSTD_HEADER_LEN + VZSTD_FOOTER_LEN
            && decrypted[0] == 'V'
            && decrypted[1] == 'S'
            && decrypted[2] == 'Z'
            && decrypted[3] == 'a') {
            if (decrypted[decryptedLen - 3] != 'z'
                || decrypted[decryptedLen - 2] != 's'
                || decrypted[decryptedLen - 1] != 'v') {
                throw new IOException("VSZa 청크 푸터 시그니처가 올바르지 않습니다.");
            }
            int sizeDecompressed = ByteBuffer.wrap(decrypted, decryptedLen - 11, 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .getInt();
            if (sizeDecompressed < 0 || sizeDecompressed > dest.length) {
                throw new IOException("VSZa 압축 해제 크기가 비정상입니다: " + sizeDecompressed);
            }
            int payloadLen = decryptedLen - (VZSTD_HEADER_LEN + VZSTD_FOOTER_LEN);
            long res = Zstd.decompressByteArray(dest, 0, dest.length, decrypted, VZSTD_HEADER_LEN, payloadLen);
            if (Zstd.isError(res)) {
                throw new IOException("Zstd 압축 해제 실패: " + Zstd.getErrorName(res));
            }
            written = (int) res;
            if (written != sizeDecompressed) {
                throw new IOException("VSZa 압축 해제 크기 불일치: expected=" + sizeDecompressed + ", got=" + written);
            }
        } else if (decryptedLen >= 2 && decrypted[0] == 'V' && decrypted[1] == 'Z') {
            try (MemoryStream ms = new MemoryStream(decrypted, 0, decryptedLen)) {
                written = VZipUtil.INSTANCE.decompress(ms, dest, false);
            }
        } else if (decryptedLen >= 2 && decrypted[0] == 'P' && decrypted[1] == 'K') {
            try (MemoryStream ms = new MemoryStream(decrypted, 0, decryptedLen)) {
                written = ZipUtil.INSTANCE.decompress(ms, dest, false);
            }
        } else {
            String magic = decryptedLen >= 4
                ? String.format("%02X %02X %02X %02X", decrypted[0], decrypted[1], decrypted[2], decrypted[3])
                : ("len=" + decryptedLen);
            throw new IOException("지원하지 않는 청크 압축 포맷입니다 (" + magic + ").");
        }

        if (written != expectedUncompressedLen) {
            throw new IOException("청크 크기 불일치: expected=" + expectedUncompressedLen + ", got=" + written);
        }
        byte[] checksumBuf = (dest.length == written) ? dest : Arrays.copyOf(dest, written);
        int actualChecksum = Utils.adlerHash(checksumBuf);
        if (actualChecksum != expectedAdler32) {
            throw new IOException("청크 체크섬 불일치 (Adler32).");
        }
        return written;
    }

    public void cancelDownload() {
        downloadCancelRequested.set(true);
        Call c = activeDownloadCall;
        if (c != null) {
            c.cancel();
        }
    }

    private void checkDownloadCancelled() {
        if (downloadCancelRequested.get() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("사용자가 다운로드를 취소했습니다.");
        }
    }

    public static boolean isDirectoryEntry(FileData fd) {
        if (fd == null) {
            return false;
        }
        String rel = fd.getFileName() == null ? "" : fd.getFileName().replace('\\', '/');
        return (fd.getFlags() != null && fd.getFlags().contains(EDepotFileFlag.Directory))
            || rel.endsWith("/");
    }

    private int downloadAndDecompressChunk(
        OkHttpClient httpClient,
        int depotId,
        ChunkData chunk,
        Server server,
        byte[] dest,
        byte[] depotKey
    ) throws Exception {
        checkDownloadCancelled();
        String command = "depot/" + depotId + "/chunk/" + Strings.toHex(chunk.getChunkID());
        HttpUrl url = Client.buildCommand(server, command);
        Request req = new Request.Builder().url(url).get().build();
        byte[] encrypted;
        Call call = httpClient.newCall(req);
        activeDownloadCall = call;
        try (Response resp = call.execute()) {
            checkDownloadCancelled();
            if (!resp.isSuccessful()) {
                throw new IOException("Steam CDN HTTP " + resp.code());
            }
            ResponseBody body = resp.body();
            if (body == null) {
                throw new IOException("Steam CDN 응답 본문이 비어 있습니다.");
            }
            encrypted = body.bytes();
        } catch (Exception e) {
            checkDownloadCancelled();
            throw e;
        } finally {
            activeDownloadCall = null;
        }
        return decryptAndDecompressChunk(
            encrypted,
            depotKey,
            dest,
            chunk.getUncompressedLength(),
            chunk.getChecksum()
        );
    }

    /**
     * Filters SteamPipe CDN entries to HTTPS-capable, non-proxy, non-China-only servers
     * allowed for the target appId, sorted by weightedLoad then load ascending.
     */
    public static List<Server> selectEligibleHttpsServers(
        List<CContentServerDirectory_ServerInfo> srvInfos,
        int appId
    ) {
        List<Server> servers = new ArrayList<>();
        if (srvInfos == null) {
            return servers;
        }
        for (CContentServerDirectory_ServerInfo info : srvInfos) {
            if (info == null) {
                continue;
            }
            String type = info.getType();
            if (!"SteamCache".equalsIgnoreCase(type) && !"CDN".equalsIgnoreCase(type)) {
                continue;
            }
            if (info.getSteamChinaOnly() || info.getUseAsProxy()) {
                continue;
            }
            String httpsSupport = info.getHttpsSupport();
            if (!"mandatory".equalsIgnoreCase(httpsSupport) && !"optional".equalsIgnoreCase(httpsSupport)) {
                continue;
            }
            String host = info.getHost();
            String vhost = info.getVhost();
            if (host == null || host.isEmpty() || vhost == null || vhost.isEmpty()) {
                continue;
            }
            int allowedCount = info.getAllowedAppIdsCount();
            int[] allowedApps;
            if (allowedCount > 0) {
                List<Integer> allowedList = info.getAllowedAppIdsList();
                if (!allowedList.contains(appId)) {
                    continue;
                }
                allowedApps = new int[allowedCount];
                for (int i = 0; i < allowedCount; i++) {
                    allowedApps[i] = allowedList.get(i);
                }
            } else {
                allowedApps = new int[0];
            }
            servers.add(new Server(
                Server.ConnectionProtocol.HTTPS,
                host,
                vhost,
                443,
                type,
                info.getSourceId(),
                info.getCellId(),
                info.getLoad(),
                info.getWeightedLoad(),
                info.getNumEntriesInClientList(),
                info.getSteamChinaOnly(),
                info.getUseAsProxy(),
                info.getProxyRequestPathTemplate(),
                allowedApps
            ));
        }
        servers.sort(Comparator.comparingDouble(Server::getWeightedLoad).thenComparingInt(Server::getLoad));
        return servers;
    }

    public void downloadWorkshopDepot(
        int depotId,
        long manifestId,
        File destDir,
        ProgressCallback progress
    ) throws Exception {
        downloadCancelRequested.set(false);
        if (!isConnectedAndLoggedIn()) {
            throw new IllegalStateException("Steam 로그인이 필요합니다.");
        }
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IllegalStateException("다운로드 폴더 생성 실패: " + destDir.getAbsolutePath());
        }

        checkDownloadCancelled();
        progress.onProgress(0, 0, "디포 복호화 키 요청 중...");
        DepotKeyCallback keyCb = steamApps.getDepotDecryptionKey(depotId, WALLPAPER_ENGINE_APP_ID)
            .toFuture().get(20, TimeUnit.SECONDS);
        if (keyCb.getResult() != EResult.OK || keyCb.getDepotKey() == null) {
            throw new IllegalStateException(
                "워크샵 디포 키 획득 실패 (" + keyCb.getResult() + "). 계정에서 Wallpaper Engine(431960)을 보유 중인지 확인하세요."
            );
        }
        byte[] depotKey = keyCb.getDepotKey();

        checkDownloadCancelled();
        progress.onProgress(0, 0, "매니페스트 코드 요청 중...");
        CContentServerDirectory_GetManifestRequestCode_Request mrcReq =
            CContentServerDirectory_GetManifestRequestCode_Request.newBuilder()
                .setAppId(WALLPAPER_ENGINE_APP_ID)
                .setDepotId(depotId)
                .setManifestId(manifestId)
                .setAppBranch("public")
                .build();
        ServiceMethodResponse<CContentServerDirectory_GetManifestRequestCode_Response.Builder> mrcResp =
            contentService.getManifestRequestCode(mrcReq).toFuture().get(20, TimeUnit.SECONDS);
        if (mrcResp.getResult() != EResult.OK) {
            throw new IllegalStateException("매니페스트 코드 획득 실패 (" + mrcResp.getResult() + ")");
        }
        long requestCode = mrcResp.getBody().getManifestRequestCode();

        checkDownloadCancelled();
        progress.onProgress(0, 0, "CDN 서버 목록 조회 중...");
        CContentServerDirectory_GetServersForSteamPipe_Request srvReq =
            CContentServerDirectory_GetServersForSteamPipe_Request.newBuilder()
                .setCellId(cellId)
                .setMaxServers(25)
                .build();
        ServiceMethodResponse<CContentServerDirectory_GetServersForSteamPipe_Response.Builder> srvResp =
            contentService.getServersForSteamPipe(srvReq).toFuture().get(20, TimeUnit.SECONDS);
        List<Server> servers = selectEligibleHttpsServers(
            srvResp.getBody().getServersList(),
            WALLPAPER_ENGINE_APP_ID
        );
        if (servers.isEmpty() && cellId != 0) {
            checkDownloadCancelled();
            CContentServerDirectory_GetServersForSteamPipe_Request fallbackReq =
                CContentServerDirectory_GetServersForSteamPipe_Request.newBuilder()
                    .setCellId(0)
                    .setMaxServers(25)
                    .build();
            ServiceMethodResponse<CContentServerDirectory_GetServersForSteamPipe_Response.Builder> fallbackResp =
                contentService.getServersForSteamPipe(fallbackReq).toFuture().get(20, TimeUnit.SECONDS);
            servers = selectEligibleHttpsServers(
                fallbackResp.getBody().getServersList(),
                WALLPAPER_ENGINE_APP_ID
            );
        }
        if (servers.isEmpty()) {
            throw new IllegalStateException("사용 가능한 HTTPS Steam CDN 서버가 없습니다.");
        }

        OkHttpClient httpClient = steamClient.getConfiguration().getHttpClient().newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build();

        try (Client cdn = new Client(steamClient)) {
            DepotManifest manifest = null;
            Server activeServer = null;
            Exception lastErr = null;
            int manifestAttempts = Math.min(servers.size(), 8);
            for (int i = 0; i < manifestAttempts; i++) {
                checkDownloadCancelled();
                Server s = servers.get(i);
                try {
                    manifest = cdn.downloadManifestFuture(depotId, manifestId, requestCode, s, depotKey)
                        .get(30, TimeUnit.SECONDS);
                    activeServer = s;
                    break;
                } catch (Exception e) {
                    checkDownloadCancelled();
                    lastErr = e;
                }
            }
            if (manifest == null || activeServer == null) {
                throw new IllegalStateException("매니페스트 다운로드 실패: " + safeMsg(lastErr));
            }
            if (manifest.getFilenamesEncrypted()) {
                manifest.decryptFilenames(depotKey);
            }

            List<Server> chunkServers = new ArrayList<>(servers.size());
            chunkServers.add(activeServer);
            for (Server s : servers) {
                if (s != activeServer) {
                    chunkServers.add(s);
                }
            }
            int chunkMaxAttempts = Math.min(Math.max(3, chunkServers.size()), 5);

            List<FileData> files = manifest.getFiles();
            long totalBytes = 0L;
            for (FileData fd : files) {
                totalBytes += Math.max(0L, fd.getTotalSize());
            }
            long downloaded = 0L;
            String canonicalDest = destDir.getCanonicalPath();

            for (FileData fd : files) {
                checkDownloadCancelled();
                if (fd.getFlags() != null && fd.getFlags().contains(EDepotFileFlag.Symlink)) {
                    continue;
                }
                String relName = fd.getFileName().replace('\\', '/');
                File outFile = new File(destDir, relName);
                if (!outFile.getCanonicalPath().startsWith(canonicalDest + File.separator)) {
                    continue;
                }
                if (isDirectoryEntry(fd)) {
                    outFile.mkdirs();
                    continue;
                }
                if (fd.getChunks() == null || fd.getChunks().isEmpty()) {
                    if (!outFile.isDirectory()) {
                        File parent = outFile.getParentFile();
                        if (parent != null) parent.mkdirs();
                        new FileOutputStream(outFile).close();
                    }
                    continue;
                }
                File parent = outFile.getParentFile();
                if (parent != null) parent.mkdirs();
                if (outFile.isDirectory()) {
                    continue;
                }

                try (RandomAccessFile raf = new RandomAccessFile(outFile, "rw")) {
                    raf.setLength(fd.getTotalSize());
                    for (ChunkData chunk : fd.getChunks()) {
                        checkDownloadCancelled();
                        byte[] buf = new byte[chunk.getUncompressedLength()];
                        int written = -1;
                        Exception chunkErr = null;
                        for (int attempt = 0; attempt < chunkMaxAttempts; attempt++) {
                            checkDownloadCancelled();
                            Server srv = chunkServers.get(attempt % chunkServers.size());
                            try {
                                written = downloadAndDecompressChunk(httpClient, depotId, chunk, srv, buf, depotKey);
                                break;
                            } catch (Exception e) {
                                checkDownloadCancelled();
                                chunkErr = e;
                            }
                        }
                        if (written < 0) {
                            throw new IllegalStateException("청크 다운로드 실패 (" + relName + "): " + safeMsg(chunkErr));
                        }
                        raf.seek(chunk.getOffset());
                        raf.write(buf, 0, written);
                        downloaded += written;
                        progress.onProgress(downloaded, totalBytes, "다운로드 중: " + outFile.getName());
                    }
                }
            }
        }
    }

    private static String safeMsg(Throwable t) {
        if (t == null) return "알 수 없는 오류";
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String m = root.getMessage();
        return (m == null || m.isEmpty()) ? root.getClass().getSimpleName() : m;
    }
}
