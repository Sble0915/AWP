package com.awp.mobile.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.awp.mobile.core.Route
import com.awp.mobile.core.SceneRepacker
import com.awp.mobile.data.AndroidImageCodec
import com.awp.mobile.data.AppSettings
import com.awp.mobile.data.BlacklistDb
import com.awp.mobile.steam.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.DecimalFormat

class MainActivity : ComponentActivity() {
    private lateinit var steamManager: SteamManager
    private var incomingShareId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        steamManager = SteamManager.getInstance(applicationContext)
        steamManager.autoLoginIfSaved()
        extractShareIntent(intent)

        val settings = AppSettings(this)
        val blacklistDb = BlacklistDb(this)
        val outputDir = File(filesDir, "converted").apply { mkdirs() }
        val imageLoader = ImageLoader.Builder(this)
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .crossfade(true)
            .build()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AwpApp(
                    steamManager = steamManager,
                    imageLoader = imageLoader,
                    settings = settings,
                    blacklistDb = blacklistDb,
                    outputDir = outputDir,
                    sharedWorkshopId = incomingShareId.value,
                    onConsumeSharedId = { incomingShareId.value = null },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::steamManager.isInitialized) {
            steamManager.notifyAppResumed()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractShareIntent(intent)
    }

    private fun extractShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            val wid = WorkshopUrlParser.extractWorkshopId(text)
            if (wid != null) {
                incomingShareId.value = wid
            }
        }
    }
}

private enum class AwpTab(val label: String) {
    DISCOVER("탐색"),
    LIBRARY("보관함"),
    SETTINGS("설정"),
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return DecimalFormat("0.0").format(kb) + " KB"
    val mb = kb / 1024.0
    return DecimalFormat("0.00").format(mb) + " MB"
}

private fun copyDocumentTreeToDir(context: Context, tree: DocumentFile, destDir: File) {
    destDir.mkdirs()
    for (child in tree.listFiles()) {
        val name = child.name ?: continue
        if (child.isDirectory) {
            copyDocumentTreeToDir(context, child, File(destDir, name))
        } else if (child.isFile) {
            val outFile = File(destDir, name)
            context.contentResolver.openInputStream(child.uri)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            }
        }
    }
}

private fun shareOrOpenFile(context: Context, file: File) {
    val uri: Uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file
    )
    val mime = if (file.extension.equals("mp4", ignoreCase = true)) {
        "video/mp4"
    } else {
        "application/octet-stream"
    }
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(viewIntent, "호환 배경화면 앱으로 열기 (.mpkg)"))
    } catch (_: Exception) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, "파일 공유"))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AwpApp(
    steamManager: SteamManager,
    imageLoader: ImageLoader,
    settings: AppSettings,
    blacklistDb: BlacklistDb,
    outputDir: File,
    sharedWorkshopId: String?,
    onConsumeSharedId: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authState by steamManager.authState.collectAsState()

    var currentTab by remember { mutableStateOf(AwpTab.DISCOVER) }
    var texCodec by remember { mutableStateOf(settings.texCodec) }
    var maxTexSize by remember { mutableIntStateOf(settings.maxTexSize) }
    var gridColumns by remember { mutableIntStateOf(settings.gridColumns) }
    var workshopFilter by remember { mutableStateOf(settings.workshopFilter) }
    var blockedCount by remember { mutableIntStateOf(blacklistDb.count()) }
    var showLoginDialog by remember { mutableStateOf(false) }

    // Discover browser state
    var workshopItems by remember { mutableStateOf<List<WorkshopItem>>(emptyList()) }
    var isLoadingBrowse by remember { mutableStateOf(false) }
    var browseError by remember { mutableStateOf<String?>(null) }
    var selectedSort by remember { mutableStateOf(WorkshopSort.TRENDING) }
    var searchQuery by remember { mutableStateOf("") }
    var currentPage by remember { mutableIntStateOf(1) }
    var selectedItem by remember { mutableStateOf<WorkshopItem?>(null) }
    var sheetBusy by remember { mutableStateOf(false) }
    var sheetProgressText by remember { mutableStateOf<String?>(null) }
    var sheetProgressFraction by remember { mutableStateOf<Float?>(null) }
    var activeDownloadJob by remember { mutableStateOf<Job?>(null) }
    var activeBrowseJob by remember { mutableStateOf<Job?>(null) }
    var isAppendingBrowse by remember { mutableStateOf(false) }
    var duplicateConfirmTarget by remember { mutableStateOf<Pair<WorkshopItem, File>?>(null) }

    // Library conversion state
    var isConverting by remember { mutableStateOf(false) }
    var statusTitle by remember { mutableStateOf<String?>(null) }
    var statusDetail by remember { mutableStateOf<String?>(null) }
    var convertedFiles by remember {
        mutableStateOf(
            outputDir.listFiles()
                ?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()
        )
    }

    fun refreshLocalState() {
        convertedFiles = outputDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        blockedCount = blacklistDb.count()
    }

    fun loadWorkshopPage(
        page: Int,
        append: Boolean,
        filterOverride: WorkshopFilter = workshopFilter,
        searchOverride: String = searchQuery,
    ) {
        activeBrowseJob?.cancel()
        isAppendingBrowse = append
        val job = scope.launch {
            isLoadingBrowse = true
            browseError = null
            try {
                val fetched = withContext(Dispatchers.IO) {
                    WorkshopBrowser.browse(
                        sort = selectedSort,
                        filter = filterOverride,
                        searchText = searchOverride,
                        page = page,
                        blockedIds = blacklistDb.allIds(),
                    )
                }
                currentPage = page
                workshopItems = if (append) {
                    (workshopItems + fetched).distinctBy { it.id }
                } else {
                    fetched
                }
            } catch (_: CancellationException) {
                // Superseded by a newer search/filter request
            } catch (e: Exception) {
                browseError = "목록 불러오기 실패: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                if (activeBrowseJob == coroutineContext[Job]) {
                    isLoadingBrowse = false
                    isAppendingBrowse = false
                }
            }
        }
        activeBrowseJob = job
    }

    fun openDirectWorkshopId(wid: String) {
        scope.launch {
            isLoadingBrowse = true
            browseError = null
            try {
                val item = withContext(Dispatchers.IO) { WorkshopBrowser.fetchDetails(wid) }
                if (item != null) {
                    selectedItem = item
                    sheetProgressText = null
                    sheetProgressFraction = null
                } else {
                    browseError = "Workshop ID $wid 정보를 찾을 수 없습니다."
                }
            } catch (e: Exception) {
                browseError = "상세 조회 실패: ${e.message}"
            } finally {
                isLoadingBrowse = false
            }
        }
    }

    LaunchedEffect(Unit) {
        loadWorkshopPage(page = 1, append = false)
    }

    LaunchedEffect(authState) {
        if (authState is SteamAuthState.LoggedIn && showLoginDialog) {
            showLoginDialog = false
            Toast.makeText(context, "Steam 로그인 완료", Toast.LENGTH_SHORT).show()
        } else if (authState is SteamAuthState.NeedsGuardCode) {
            showLoginDialog = true
        }
    }

    LaunchedEffect(sharedWorkshopId) {
        if (!sharedWorkshopId.isNullOrBlank()) {
            currentTab = AwpTab.DISCOVER
            openDirectWorkshopId(sharedWorkshopId)
            onConsumeSharedId()
        }
    }

    fun runLocalConversion(
        workDir: File,
        workshopIdHint: String? = null,
        onFinished: ((Route?, String?, File?) -> Unit)? = null,
    ) {
        scope.launch {
            isConverting = true
            statusTitle = "변환 중..."
            statusDetail = "PC 원본 .pkg 분석 및 모바일 최적화 진행 중"
            try {
                val (analysis, result) = withContext(Dispatchers.IO) {
                    val codec = AndroidImageCodec()
                    try {
                        SceneRepacker.processLocalWorkshop(
                            inputDir = workDir,
                            outputDir = outputDir,
                            imageCodec = codec,
                            maxTexSize = maxTexSize,
                            texCodec = texCodec,
                            workshopIdHint = workshopIdHint,
                        )
                    } finally {
                        workDir.deleteRecursively()
                    }
                }
                if (result != null) {
                    statusTitle = "변환 완료 (${result.route})"
                    statusDetail = buildString {
                        append("${result.outputFile.name} • ${formatSize(result.outputSize)}\n")
                        if (result.route == Route.SCENE_SIMPLE) {
                            append("Magic: ${result.magic} • 코덱: ${texCodec.uppercase()}\n")
                            append("텍스처: ${result.texConverted} • 셰이더 패치: ${result.shadersPatched} • 오디오 제거: ${result.audioStripped}")
                        } else if (result.route == Route.VIDEO) {
                            append("Magic: ${result.magic} • 엔트리: ${result.entryCount} (영상 .mpkg)")
                        }
                    }
                    refreshLocalState()
                    Toast.makeText(context, "변환 완료: ${result.outputFile.name}", Toast.LENGTH_SHORT).show()
                    onFinished?.invoke(result.route, null, result.outputFile)
                } else {
                    if (!analysis.workshopId.isNullOrBlank()) {
                        blacklistDb.add(analysis.workshopId, analysis.reasonCode, analysis.title)
                        workshopItems = workshopItems.filterNot { it.id == analysis.workshopId }
                    }
                    statusTitle = "미지원 항목 (${analysis.route})"
                    statusDetail = "${analysis.reasonCode}: ${analysis.details}\n내부 DB에 자동 기록되어 탐색 목록에서 숨김 처리되었습니다."
                    refreshLocalState()
                    onFinished?.invoke(analysis.route, "${analysis.reasonCode}: ${analysis.details}", null)
                }
            } catch (e: Exception) {
                statusTitle = "변환 오류"
                statusDetail = e.message ?: e.javaClass.simpleName
                onFinished?.invoke(null, e.message, null)
            } finally {
                isConverting = false
            }
        }
    }

    fun cancelActiveDownload() {
        steamManager.cancelDownload()
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        sheetBusy = false
        sheetProgressFraction = null
        sheetProgressText = "다운로드가 취소되었습니다."
    }

    fun downloadAndConvertItem(item: WorkshopItem) {
        val dlDir = File(context.cacheDir, "ws_${item.id}_${System.currentTimeMillis()}")
        activeDownloadJob = scope.launch {
            sheetBusy = true
            sheetProgressText = "Steam CDN 연결 준비 중..."
            sheetProgressFraction = null
            try {
                val rootDir = steamManager.downloadWorkshopItem(item, dlDir) { done, total, label ->
                    if (!sheetBusy) return@downloadWorkshopItem
                    sheetProgressText = if (total > 0) {
                        "$label (${formatSize(done)} / ${formatSize(total)})"
                    } else {
                        label
                    }
                    sheetProgressFraction = if (total > 0) {
                        (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    } else null
                }
                sheetProgressText = "온디바이스 변환 중 (${texCodec.uppercase()})..."
                sheetProgressFraction = null
                runLocalConversion(rootDir, workshopIdHint = item.id) { route, err, outFile ->
                    activeDownloadJob = null
                    sheetBusy = false
                    if (outFile != null) {
                        sheetProgressText = "완료: ${outFile.name}"
                        selectedItem = null
                        currentTab = AwpTab.LIBRARY
                    } else if (route == Route.SCENE_COMPLEX || route == Route.UNSUPPORTED) {
                        blacklistDb.add(item.id, err ?: route.name, item.title)
                        workshopItems = workshopItems.filterNot { it.id == item.id }
                        refreshLocalState()
                        sheetProgressText = "미지원 PC 전용 항목 → 내부 DB 자동 숨김 처리됨 ($err)"
                        Toast.makeText(context, "미지원 항목이라 탐색 목록에서 숨겼습니다.", Toast.LENGTH_LONG).show()
                    } else {
                        sheetProgressText = "오류: $err"
                    }
                }
            } catch (_: CancellationException) {
                dlDir.deleteRecursively()
                activeDownloadJob = null
                sheetBusy = false
                sheetProgressFraction = null
                sheetProgressText = "다운로드가 취소되었습니다."
            } catch (_: java.util.concurrent.CancellationException) {
                dlDir.deleteRecursively()
                activeDownloadJob = null
                sheetBusy = false
                sheetProgressFraction = null
                sheetProgressText = "다운로드가 취소되었습니다."
            } catch (e: Exception) {
                dlDir.deleteRecursively()
                activeDownloadJob = null
                sheetBusy = false
                sheetProgressFraction = null
                sheetProgressText = "다운로드 오류: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    val zipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isConverting = true
            statusTitle = "ZIP 압축 해제 중..."
            statusDetail = null
            try {
                val tempDir = File(context.cacheDir, "import_${System.currentTimeMillis()}")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        SceneRepacker.extractZipToDir(stream, tempDir)
                    } ?: error("ZIP 파일을 열 수 없습니다.")
                }
                runLocalConversion(tempDir)
            } catch (e: Exception) {
                isConverting = false
                statusTitle = "ZIP 읽기 오류"
                statusDetail = e.message
            }
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isConverting = true
            statusTitle = "폴더 복사 중..."
            statusDetail = null
            try {
                val doc = DocumentFile.fromTreeUri(context, uri)
                    ?: error("폴더에 접근할 수 없습니다.")
                val tempDir = File(context.cacheDir, "import_${System.currentTimeMillis()}")
                withContext(Dispatchers.IO) {
                    copyDocumentTreeToDir(context, doc, tempDir)
                }
                runLocalConversion(tempDir)
            } catch (e: Exception) {
                isConverting = false
                statusTitle = "폴더 읽기 오류"
                statusDetail = e.message
            }
        }
    }

    if (showLoginDialog) {
        SteamLoginDialog(
            authState = authState,
            defaultUsername = steamManager.savedUsername(),
            onLogin = { u, p -> steamManager.loginWithCredentials(u, p) },
            onSubmitGuardCode = { steamManager.submitGuardCode(it) },
            onSwitchToGuardCode = { steamManager.switchToGuardCode() },
            onCancelLogin = { steamManager.cancelLogin() },
            onDismiss = { showLoginDialog = false }
        )
    }

    duplicateConfirmTarget?.let { (targetItem, existing) ->
        AlertDialog(
            onDismissRequest = { duplicateConfirmTarget = null },
            title = { Text("이미 변환된 파일이 존재합니다") },
            text = {
                Text(
                    "이미 동일 배경화면을 변환한 파일이 존재합니다.\n" +
                        "파일: ${existing.name} (${formatSize(existing.length())})\n\n" +
                        "다시 다운로드하여 변환하시겠습니까?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        duplicateConfirmTarget = null
                        downloadAndConvertItem(targetItem)
                    }
                ) {
                    Text("다시 다운로드")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            duplicateConfirmTarget = null
                            selectedItem = null
                            sheetProgressText = null
                            sheetProgressFraction = null
                            currentTab = AwpTab.LIBRARY
                        }
                    ) {
                        Text("보관함 이동")
                    }
                    TextButton(onClick = { duplicateConfirmTarget = null }) {
                        Text("취소")
                    }
                }
            }
        )
    }

    selectedItem?.let { item ->
        val existingFile = remember(item.id, convertedFiles) {
            SceneRepacker.findExistingOutputFile(outputDir, item.id)
        }
        WorkshopDetailSheet(
            item = item,
            imageLoader = imageLoader,
            isLoggedIn = authState is SteamAuthState.LoggedIn,
            isBusy = sheetBusy,
            progressText = sheetProgressText,
            progressFraction = sheetProgressFraction,
            existingFile = existingFile,
            onDismiss = {
                if (!sheetBusy) {
                    selectedItem = null
                    sheetProgressText = null
                    sheetProgressFraction = null
                }
            },
            onLoginClick = { showLoginDialog = true },
            onDownloadAndConvert = {
                if (existingFile != null) {
                    duplicateConfirmTarget = it to existingFile
                } else {
                    downloadAndConvertItem(it)
                }
            },
            onCancelDownload = { cancelActiveDownload() }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AWP", fontWeight = FontWeight.Bold)
                        Text(
                            "비공식 온디바이스 변환 도구 • 단독 실행",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (currentTab == AwpTab.DISCOVER) {
                        IconButton(onClick = { loadWorkshopPage(1, append = false) }) {
                            Icon(Icons.Default.Refresh, contentDescription = "새로고침")
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == AwpTab.DISCOVER,
                    onClick = { currentTab = AwpTab.DISCOVER },
                    icon = { Icon(Icons.Default.Explore, contentDescription = null) },
                    label = { Text(AwpTab.DISCOVER.label) }
                )
                NavigationBarItem(
                    selected = currentTab == AwpTab.LIBRARY,
                    onClick = { currentTab = AwpTab.LIBRARY },
                    icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                    label = { Text(AwpTab.LIBRARY.label) }
                )
                NavigationBarItem(
                    selected = currentTab == AwpTab.SETTINGS,
                    onClick = { currentTab = AwpTab.SETTINGS },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(AwpTab.SETTINGS.label) }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (currentTab) {
                AwpTab.DISCOVER -> DiscoverScreen(
                    imageLoader = imageLoader,
                    authState = authState,
                    items = workshopItems,
                    isLoading = isLoadingBrowse,
                    isReplacing = isLoadingBrowse && !isAppendingBrowse,
                    errorMessage = browseError,
                    selectedSort = selectedSort,
                    filter = workshopFilter,
                    gridColumns = gridColumns,
                    searchQuery = searchQuery,
                    blockedCount = blockedCount,
                    onSearchQueryChange = { searchQuery = it },
                    onSortChange = {
                        selectedSort = it
                        loadWorkshopPage(1, append = false)
                    },
                    onFilterChange = { newFilter ->
                        workshopFilter = newFilter
                        settings.workshopFilter = newFilter
                        loadWorkshopPage(1, append = false, filterOverride = newFilter)
                    },
                    onGridColumnsChange = { cols ->
                        gridColumns = cols
                        settings.gridColumns = cols
                    },
                    onRefresh = { loadWorkshopPage(1, append = false) },
                    onLoadMore = { loadWorkshopPage(currentPage + 1, append = true) },
                    onOpenLogin = { showLoginDialog = true },
                    onOpenDirectId = { openDirectWorkshopId(it) },
                    onSelectItem = {
                        selectedItem = it
                        sheetProgressText = null
                        sheetProgressFraction = null
                    }
                )

                AwpTab.LIBRARY -> LibraryScreen(
                    isConverting = isConverting,
                    statusTitle = statusTitle,
                    statusDetail = statusDetail,
                    files = convertedFiles,
                    onPickZip = { zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                    onPickFolder = { folderLauncher.launch(null) },
                    onApply = { shareOrOpenFile(context, it) },
                    onDelete = {
                        it.delete()
                        refreshLocalState()
                    }
                )

                AwpTab.SETTINGS -> SettingsScreen(
                    authState = authState,
                    texCodec = texCodec,
                    onTexCodecChange = {
                        texCodec = it
                        settings.texCodec = it
                    },
                    maxTexSize = maxTexSize,
                    onMaxTexSizeChange = {
                        maxTexSize = it
                        settings.maxTexSize = it
                    },
                    gridColumns = gridColumns,
                    onGridColumnsChange = {
                        gridColumns = it
                        settings.gridColumns = it
                    },
                    blockedCount = blockedCount,
                    onClearBlacklist = {
                        blacklistDb.clear()
                        refreshLocalState()
                        loadWorkshopPage(1, append = false)
                        Toast.makeText(context, "숨김 목록이 초기화되었습니다.", Toast.LENGTH_SHORT).show()
                    },
                    onOpenLogin = { showLoginDialog = true },
                    onLogout = {
                        steamManager.logout()
                        Toast.makeText(context, "로그아웃되었습니다.", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    isConverting: Boolean,
    statusTitle: String?,
    statusDetail: String?,
    files: List<File>,
    onPickZip: () -> Unit,
    onPickFolder: () -> Unit,
    onApply: (File) -> Unit,
    onDelete: (File) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("온디바이스 변환", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onPickZip,
                    enabled = !isConverting,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ZIP 변환")
                }
                OutlinedButton(
                    onClick = onPickFolder,
                    enabled = !isConverting,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("폴더 변환")
                }
            }
        }

        if (isConverting || statusTitle != null) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isConverting) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            Text(statusTitle ?: "작업 중...", fontWeight = FontWeight.SemiBold)
                        }
                        if (!statusDetail.isNullOrBlank()) {
                            Text(statusDetail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item {
            Text(
                "변환된 파일 (${files.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (files.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "아직 변환된 파일이 없습니다.\n탐색 탭에서 내려받거나 ZIP/폴더를 선택해 변환해 보세요.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(files, key = { it.absolutePath }) { file ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(file.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                formatSize(file.length()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilledTonalButton(onClick = { onApply(file) }) {
                                Text("적용")
                            }
                            IconButton(onClick = { onDelete(file) }) {
                                Icon(Icons.Default.Delete, contentDescription = "삭제")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    authState: SteamAuthState,
    texCodec: String,
    onTexCodecChange: (String) -> Unit,
    maxTexSize: Int,
    onMaxTexSizeChange: (Int) -> Unit,
    gridColumns: Int,
    onGridColumnsChange: (Int) -> Unit,
    blockedCount: Int,
    onClearBlacklist: () -> Unit,
    onOpenLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("설정 (100% 단독 실행)", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Steam 계정", fontWeight = FontWeight.SemiBold)
                    Text(
                        when (authState) {
                            is SteamAuthState.LoggedIn -> "로그인됨: ${authState.username}"
                            is SteamAuthState.Connecting -> "연결 중..."
                            is SteamAuthState.WaitingMobileApproval -> "모바일 앱 승인 대기 중"
                            is SteamAuthState.NeedsGuardCode -> "Guard 코드 입력 대기"
                            is SteamAuthState.Error -> authState.message
                            else -> "로그아웃 상태"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (authState is SteamAuthState.LoggedIn) {
                    OutlinedButton(onClick = onLogout) { Text("로그아웃") }
                } else {
                    Button(onClick = onOpenLogin) { Text("로그인") }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("탐색 미리보기 열 수", fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(0 to "자동", 2 to "2열", 3 to "3열", 4 to "4열", 5 to "5열").forEach { (cols, label) ->
                        FilterChip(
                            selected = gridColumns == cols,
                            onClick = { onGridColumnsChange(cols) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("텍스처 압축 코덱", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = texCodec == "etc2",
                        onClick = { onTexCodecChange("etc2") },
                        label = { Text("ETC2 압축 (권장)") }
                    )
                    FilterChip(
                        selected = texCodec == "rgba",
                        onClick = { onTexCodecChange("rgba") },
                        label = { Text("RGBA 무손실") }
                    )
                }
                Text(
                    "ETC2는 파일 용량을 크게 줄여줍니다. 화질 우선 시 RGBA를 선택하세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("최대 텍스처 해상도", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = maxTexSize == 4096,
                        onClick = { onMaxTexSizeChange(4096) },
                        label = { Text("4096px (원본 유지)") }
                    )
                    FilterChip(
                        selected = maxTexSize == 2048,
                        onClick = { onMaxTexSizeChange(2048) },
                        label = { Text("2048px (절약)") }
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("자동 숨김(미지원 Scene) DB", fontWeight = FontWeight.SemiBold)
                    Text(
                        "기록된 항목: ${blockedCount}건",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(onClick = onClearBlacklist) {
                    Text("초기화")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            val context = LocalContext.current
            var licenseDialogTitle by remember { mutableStateOf<String?>(null) }
            var licenseDialogBody by remember { mutableStateOf("") }

            fun openLicenseAsset(title: String, assetPath: String) {
                licenseDialogTitle = title
                licenseDialogBody = runCatching {
                    context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrElse {
                    "라이선스 문서를 불러오지 못했습니다 ($assetPath): ${it.message}"
                }
            }

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("앱 정보 및 법적 고지 (v0.2.11)", fontWeight = FontWeight.SemiBold)
                Text(
                    "• AWP는 Valve Corporation 및 Wallpaper Engine 개발사와 제휴·보증 관계가 없는 비공식 독립 프로젝트입니다.\n" +
                        "• 워크샵 콘텐츠 다운로드는 해당 앱(AppID 431960) 정품 라이선스를 보유한 본인의 Steam 계정이 필요합니다.\n" +
                        "• 변환된 파일은 개인 기기 내 호환 목적으로만 사용해야 하며, 원작자의 허락 없이 제3자에게 공유·재배포할 수 없습니다.\n" +
                        "• 오픈소스 고지: 자체 코드 MIT License / 서드파티 JavaSteam(LGPL-2.1), LZ4, Zstd-JNI, BouncyCastle, Coil, AndroidX 사용 (상세 내역은 아래 버튼 또는 저장소 THIRD_PARTY_NOTICES.md 참조).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { openLicenseAsset("오픈소스 라이선스 고지", "licenses/THIRD_PARTY_NOTICES.md") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("오픈소스 고지", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { openLicenseAsset("GNU LGPL v2.1 전문", "licenses/LGPL-2.1.txt") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("LGPL-2.1 전문", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            val currentTitle = licenseDialogTitle
            if (currentTitle != null) {
                AlertDialog(
                    onDismissRequest = { licenseDialogTitle = null },
                    title = { Text(currentTitle) },
                    text = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = licenseDialogBody,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { licenseDialogTitle = null }) {
                            Text("닫기")
                        }
                    }
                )
            }
        }
    }
}
