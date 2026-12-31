package com.awp.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.awp.mobile.steam.*
import java.io.File
import java.text.DecimalFormat

private fun formatBytesShort(bytes: Long): String {
    if (bytes <= 0L) return "크기 미상"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) DecimalFormat("0.0").format(mb) + " MB"
    else DecimalFormat("0").format(bytes / 1024.0) + " KB"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    imageLoader: ImageLoader,
    authState: SteamAuthState,
    items: List<WorkshopItem>,
    isLoading: Boolean,
    isReplacing: Boolean = false,
    errorMessage: String?,
    selectedSort: WorkshopSort,
    filter: WorkshopFilter,
    gridColumns: Int,
    searchQuery: String,
    blockedCount: Int,
    onSearchQueryChange: (String) -> Unit,
    onSortChange: (WorkshopSort) -> Unit,
    onFilterChange: (WorkshopFilter) -> Unit,
    onGridColumnsChange: (Int) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenDirectId: (String) -> Unit,
    onSelectItem: (WorkshopItem) -> Unit,
) {
    var showResolutionDialog by remember { mutableStateOf(false) }
    var showAgeRatingDialog by remember { mutableStateOf(false) }
    var showAnimeDialog by remember { mutableStateOf(false) }
    var showColumnMenu by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    LaunchedEffect(isReplacing) {
        if (!isReplacing && items.isNotEmpty()) {
            gridState.scrollToItem(0)
        }
    }

    if (showAnimeDialog) {
        AlertDialog(
            onDismissRequest = { showAnimeDialog = false },
            title = { Text("Anime 필터 선택", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AnimeFilter.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onFilterChange(filter.copy(animeFilter = mode))
                                    showAnimeDialog = false
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    mode.label,
                                    fontWeight = if (filter.animeFilter == mode) FontWeight.Bold else FontWeight.Normal
                                )
                                Text(
                                    mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (filter.animeFilter == mode) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAnimeDialog = false }) { Text("닫기") }
            }
        )
    }

    if (showAgeRatingDialog) {
        var draftEveryone by remember(filter.includeEveryone) { mutableStateOf(filter.includeEveryone) }
        var draftQuestionable by remember(filter.includeQuestionable) { mutableStateOf(filter.includeQuestionable) }
        var draftMature by remember(filter.includeMature) { mutableStateOf(filter.includeMature) }

        AlertDialog(
            onDismissRequest = { showAgeRatingDialog = false },
            title = { Text("연령 등급 필터 선택", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "원하는 등급을 자유롭게 복수 선택할 수 있습니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    listOf(
                        Triple("전체이용가 (Everyone)", "일반 전체이용가 배경화면", draftEveryone to { v: Boolean -> draftEveryone = v }),
                        Triple("보호자 동반 (Questionable)", "경미한 노출/성인 암시 태그 항목", draftQuestionable to { v: Boolean -> draftQuestionable = v }),
                        Triple("성인 (Mature)", "성인 등급 태그 항목", draftMature to { v: Boolean -> draftMature = v }),
                    ).forEach { (label, desc, statePair) ->
                        val (checked, onToggle) = statePair
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onToggle(!checked) }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = onToggle
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(label, fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal)
                                Text(
                                    desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onFilterChange(
                            filter.copy(
                                includeEveryone = draftEveryone,
                                includeQuestionable = draftQuestionable,
                                includeMature = draftMature,
                            )
                        )
                        showAgeRatingDialog = false
                    }
                ) { Text("적용") }
            },
            dismissButton = {
                TextButton(onClick = { showAgeRatingDialog = false }) { Text("취소") }
            }
        )
    }

    if (showResolutionDialog) {
        AlertDialog(
            onDismissRequest = { showResolutionDialog = false },
            title = { Text("해상도 필터 선택", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    RESOLUTION_OPTIONS.forEach { (value, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onFilterChange(filter.copy(resolution = value))
                                    showResolutionDialog = false
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, fontWeight = if (filter.resolution == value) FontWeight.Bold else FontWeight.Normal)
                            if (filter.resolution == value) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showResolutionDialog = false }) { Text("닫기") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // Steam login status banner (compact)
        if (authState !is SteamAuthState.LoggedIn) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            when (authState) {
                                is SteamAuthState.Connecting -> "Steam 연결 중..."
                                is SteamAuthState.WaitingMobileApproval -> "모바일 앱 승인 대기 중"
                                is SteamAuthState.NeedsGuardCode -> "Guard 코드 입력 필요"
                                is SteamAuthState.Error -> "Steam 로그인 오류"
                                else -> "다운로드를 위해 Steam 로그인이 필요합니다"
                            },
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "목록·미리보기 탐색은 로그인 없이도 바로 가능합니다.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Button(onClick = onOpenLogin) {
                        Text(if (authState is SteamAuthState.NeedsGuardCode) "코드 입력" else "로그인")
                    }
                }
            }
        }

        // Search or Workshop ID input
        val triggerSearch = {
            val directId = WorkshopUrlParser.extractWorkshopId(searchQuery)
            if (directId != null) {
                onOpenDirectId(directId)
            } else {
                onRefresh()
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("검색어 또는 Workshop ID / URL") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
                modifier = Modifier.weight(1f),
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(
                            onClick = {
                                onSearchQueryChange("")
                                onRefresh()
                            }
                        ) {
                            Icon(Icons.Default.Clear, contentDescription = "지우기")
                        }
                    }
                }
            )
            FilledTonalIconButton(onClick = triggerSearch) {
                Icon(Icons.Default.Search, contentDescription = "검색")
            }
        }

        // Sort + Grid column selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WorkshopSort.entries.forEach { sort ->
                    FilterChip(
                        selected = selectedSort == sort,
                        onClick = { onSortChange(sort) },
                        label = { Text(sort.label) }
                    )
                }
            }
            Box {
                AssistChip(
                    onClick = { showColumnMenu = true },
                    leadingIcon = {
                        Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text(if (gridColumns == 0) "자동" else "${gridColumns}열") }
                )
                DropdownMenu(
                    expanded = showColumnMenu,
                    onDismissRequest = { showColumnMenu = false }
                ) {
                    listOf(0 to "자동 (화면 맞춤)", 2 to "2열", 3 to "3열", 4 to "4열", 5 to "5열").forEach { (cols, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            trailingIcon = {
                                if (gridColumns == cols) Icon(Icons.Default.Check, contentDescription = null)
                            },
                            onClick = {
                                onGridColumnsChange(cols)
                                showColumnMenu = false
                            }
                        )
                    }
                }
            }
        }

        // Simultaneous multi-filter bar: Scene, Video, Anime, Mature, Exclude AI, Resolution
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = filter.includeScene,
                onClick = { onFilterChange(filter.copy(includeScene = !filter.includeScene)) },
                label = { Text("Scene") }
            )
            FilterChip(
                selected = filter.includeVideo,
                onClick = { onFilterChange(filter.copy(includeVideo = !filter.includeVideo)) },
                label = { Text("Video") }
            )
            FilterChip(
                selected = filter.animeFilter != AnimeFilter.ALL,
                onClick = { showAnimeDialog = true },
                label = { Text(filter.animeFilter.chipLabel) },
                trailingIcon = {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            )
            FilterChip(
                selected = !filter.isDefaultAgeRating,
                onClick = { showAgeRatingDialog = true },
                label = { Text(filter.ageRatingChipLabel) },
                trailingIcon = {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            )
            FilterChip(
                selected = filter.excludeAi,
                onClick = { onFilterChange(filter.copy(excludeAi = !filter.excludeAi)) },
                label = { Text("AI 제외") }
            )
            FilterChip(
                selected = filter.resolution != "전체",
                onClick = { showResolutionDialog = true },
                label = {
                    Text(
                        if (filter.resolution == "전체") "해상도: 전체"
                        else resolutionLabel(filter.resolution)
                    )
                },
                trailingIcon = {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            )
            if (blockedCount > 0) {
                Text(
                    "숨김 ${blockedCount}건",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }

        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                errorMessage,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }

        // Responsive or user-selected column count
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val effectiveColumns = if (gridColumns > 0) {
                gridColumns
            } else {
                when {
                    maxWidth < 520.dp -> 2
                    maxWidth < 840.dp -> 3
                    maxWidth < 1160.dp -> 4
                    else -> 5
                }
            }

            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(effectiveColumns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    WorkshopCard(
                        item = item,
                        imageLoader = imageLoader,
                        onClick = { onSelectItem(item) }
                    )
                }

                if (isLoading && !isReplacing) {
                    item(span = { GridItemSpan(effectiveColumns) }) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (!isReplacing && items.isNotEmpty()) {
                    item(span = { GridItemSpan(effectiveColumns) }) {
                        OutlinedButton(
                            onClick = onLoadMore,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Text("더 불러오기")
                        }
                    }
                } else if (!isReplacing && errorMessage == null) {
                    item(span = { GridItemSpan(effectiveColumns) }) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                when {
                                    !filter.includeScene && !filter.includeVideo -> "Scene 또는 Video 필터를 하나 이상 켜 주세요."
                                    !filter.hasAnyAgeRating -> "연령 등급을 하나 이상 선택해 주세요."
                                    else -> "조건에 맞는 항목이 없습니다."
                                }
                            )
                            OutlinedButton(onClick = onRefresh) { Text("새로고침") }
                        }
                    }
                }
            }

            if (isReplacing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        tonalElevation = 6.dp,
                        shadowElevation = 4.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp
                            )
                            Text("목록 불러오는 중...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkshopCard(
    item: WorkshopItem,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f)) {
                AsyncImage(
                    model = item.previewUrl,
                    imageLoader = imageLoader,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                )
                Surface(
                    color = if (item.fileType == "Video") {
                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.9f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f)
                    },
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                ) {
                    Text(
                        if (item.fileType == "Video") "Video" else "Scene",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    formatBytesShort(item.fileSize),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkshopDetailSheet(
    item: WorkshopItem,
    imageLoader: ImageLoader,
    isLoggedIn: Boolean,
    isBusy: Boolean,
    progressText: String?,
    progressFraction: Float?,
    existingFile: File? = null,
    onDismiss: () -> Unit,
    onLoginClick: () -> Unit,
    onDownloadAndConvert: (WorkshopItem) -> Unit,
    onCancelDownload: () -> Unit = {},
) {
    val currentIsBusy by rememberUpdatedState(isBusy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !currentIsBusy || target != SheetValue.Hidden }
    )
    val scrollState = rememberScrollState()
    LaunchedEffect(isBusy, progressText) {
        if (isBusy || !progressText.isNullOrBlank()) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AsyncImage(
                model = item.previewUrl,
                imageLoader = imageLoader,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
            )
            Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = {},
                    label = {
                        Text(if (item.fileType == "Video") "Video • 100% 호환" else "Scene • 온디바이스 변환")
                    }
                )
                AssistChip(onClick = {}, label = { Text(formatBytesShort(item.fileSize)) })
            }
            if (item.tags.isNotEmpty()) {
                Text(
                    item.tags.take(6).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.shortDescription.isNotBlank()) {
                Text(
                    item.shortDescription,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!isBusy && existingFile != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            "이미 동일 배경화면을 변환한 파일이 존재합니다 (${existingFile.name})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            if (isBusy || !progressText.isNullOrBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (progressFraction != null) {
                        LinearProgressIndicator(progress = { progressFraction }, modifier = Modifier.fillMaxWidth())
                    } else if (isBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(progressText ?: "처리 중...", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (!isLoggedIn) {
                Button(onClick = onLoginClick, modifier = Modifier.fillMaxWidth()) {
                    Text("Steam 로그인 후 다운로드")
                }
            } else {
                Button(
                    onClick = { onDownloadAndConvert(item) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isBusy) "진행 중..." else "다운로드 및 변환")
                }
                if (isBusy) {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("다운로드 취소")
                    }
                }
            }
        }
    }
}
