package com.ice.hitomimanager.ui.screen

import com.ice.hitomimanager.domain.scanner.ScanProgress
import com.ice.hitomimanager.data.model.toNetworkForm
import androidx.compose.runtime.mutableLongStateOf
import com.ice.hitomimanager.ThemeMode
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.SettingsUiState
import com.ice.hitomimanager.data.model.LibraryLayoutMode
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.data.model.RemoteArchiveReadMode
import com.ice.hitomimanager.data.model.RemoteCachePolicy
import com.ice.hitomimanager.data.model.SettingsTab
import com.ice.hitomimanager.data.model.WebDavSourceForm
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.FilterChip

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    scopeLabel: String,
    onThemeChange: (ThemeMode) -> Unit,
    onMessageShown: () -> Unit,
    addSourceOnEntry: Boolean,
    onAddSourceShown: () -> Unit,
    scanProgress: ScanProgress?,
    libraryError: String?,
    onCancelScan: () -> Unit,
    onDismissError: () -> Unit,
    onRescan: () -> Unit,
    isBatchMatching: Boolean,
    onBack: () -> Unit,
    onFolderPicked: (Uri) -> Unit,
    onRenameSource: (String, String) -> Unit,
    onDeleteSource: (String) -> Unit,
    onScanSource: (String) -> Unit,
    onSaveWebDavSource: (WebDavSourceForm) -> Unit,
    onTestWebDavSource: (WebDavSourceForm) -> Unit,
    onShowTagNamespacePrefixChange: (Boolean) -> Unit,
    onDistinguishGenderTagsChange: (Boolean) -> Unit,
    onRemoveUnderscoreInMatchTitleChange: (Boolean) -> Unit,
    onRemoveTrailingNumberSuffixInMatchTitleChange: (Boolean) -> Unit,
    onAutoMatchExactTitleChange: (Boolean) -> Unit,
    onAutoMatchUniqueSamePageChange: (Boolean) -> Unit,
    onAutoMatchSingleResultChange: (Boolean) -> Unit,
    onAutoMatchSamePageFirstChange: (Boolean) -> Unit,
    onAutoOpenNextReviewTaskChange: (Boolean) -> Unit,
    onStartBatchMatch: () -> Unit,
    onClearDatabase: () -> Unit,
    onExportDatabasePicked: (Uri) -> Unit,
    onImportDatabasePicked: (Uri) -> Unit,
    onCleanupMissingRecords: () -> Unit,
    onOpenTasks: () -> Unit,
    onShowRematchButtonInLibraryChange: (Boolean) -> Unit,
    onOpenBookDirectlyInReaderChange: (Boolean) -> Unit,
    onShowGridCoverPlayButtonChange: (Boolean) -> Unit,
    onLibraryLayoutModeChange: (LibraryLayoutMode) -> Unit,
    onLibraryGridColumnsChange: (Int) -> Unit,
    onFilteredMatchLanguagesChange: (String) -> Unit,
    onMatchSearchTimeoutSecondsChange: (Int) -> Unit,
    onBatchMatchThreadsChange: (Int) -> Unit,
    onRemoteArchiveReadModeChange: (RemoteArchiveReadMode) -> Unit,
    onRemoteCachePolicyChange: (RemoteCachePolicy) -> Unit,
    onRemoteCacheLimitMbChange: (Int) -> Unit,
    onRemoteRangeBlockSizeKbChange: (Int) -> Unit,
    onAllowBatchRemoteFullDownloadChange: (Boolean) -> Unit,
    onClearRemoteArchiveCache: () -> Unit,
) {
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                onFolderPicked(uri)
            }
        }
    )

    var selectedTab by rememberSaveable { mutableStateOf(SettingsTab.Directory) }
    var showAddSource by rememberSaveable { mutableStateOf(false) }
    var networkForm by remember { mutableStateOf<WebDavSourceForm?>(null) }
    var submitted by remember { mutableStateOf(false) }

    LaunchedEffect(addSourceOnEntry) {
        if (addSourceOnEntry) {
            selectedTab = SettingsTab.Directory
            showAddSource = true
            onAddSourceShown()
        }
    }
    if (showAddSource) {
        SourceTypeDialog(
            onDismiss = { showAddSource = false },
            onPick = { type ->
                showAddSource = false
                if (type == LibrarySourceType.LocalSaf) folderPicker.launch(null)
                else {
                    submitted = false
                    networkForm = WebDavSourceForm(type = type)
                }
            }
        )
    }
    var saveRevision by rememberSaveable { mutableLongStateOf(state.networkSourceSaveRevision) }
    LaunchedEffect(state.networkSourceSaveRevision) {
        if (saveRevision != state.networkSourceSaveRevision) {
            saveRevision = state.networkSourceSaveRevision
            networkForm = null
        }
    }
    networkForm?.let { form ->
        NetworkSourceDialog(
            form = form,
            busy = state.isTestingWebDav,
            previous = state.librarySources.find { it.id == form.editingSourceId },
            failed = state.networkRequestFailed,
            message = if (submitted) state.webDavMessage else null,
            onChange = { submitted = false; networkForm = it },
            onTest = { submitted = true; onTestWebDavSource(form) },
            onSave = { submitted = true; onSaveWebDavSource(form) },
            onDismiss = { networkForm = null }
        )
    }

    SettingsFrame(
        selectedTab = selectedTab,
        onTabChange = { selectedTab = it },
        onBack = onBack,
        message = state.error ?: state.message,
        onMessageShown = onMessageShown
    ) {
        when (selectedTab) {
            SettingsTab.Directory -> SourceSettings(
                sources = state.librarySources,
                progress = scanProgress,
                error = libraryError,
                onCancel = onCancelScan,
                onDismissError = onDismissError,
                busy = state.databaseBusy || state.isTestingWebDav || isBatchMatching,
                scopeLabel = scopeLabel,
                onAdd = { showAddSource = true },
                onRescan = onRescan,
                onScan = onScanSource,
                onRename = onRenameSource,
                onEditRemote = { source ->
                    submitted = false
                    networkForm = source.toNetworkForm()
                },
                onUnlink = onDeleteSource
            )
            SettingsTab.Display -> {
                DisplaySettings(
                    theme = state.themeMode,
                    onThemeChange = onThemeChange,
                    layout = state.libraryLayoutMode,
                    columns = state.libraryGridColumns,
                    onLayoutChange = onLibraryLayoutModeChange,
                    onColumnsChange = onLibraryGridColumnsChange,
                    showRematch = state.showRematchButtonInLibrary,
                    onShowRematchChange = onShowRematchButtonInLibraryChange,
                    directOpen = state.openBookDirectlyInReader,
                    onDirectOpenChange = onOpenBookDirectlyInReaderChange,
                    showShortcut = state.showGridCoverPlayButton,
                    onShowShortcutChange = onShowGridCoverPlayButtonChange
                )
                SectionTitle("标签显示")
                SwitchItem("显示标签命名空间", "显示 [artist]、[series] 等前缀。",
                    state.showTagNamespacePrefix, onShowTagNamespacePrefixChange)
                SwitchItem("区分性别标签", "分开统计 male 和 female 标签并显示对应符号。",
                    state.distinguishGenderTags, onDistinguishGenderTagsChange)
            }
            SettingsTab.Database -> DatabaseSettings(
                scopeLabel = scopeLabel,
                busy = scanProgress != null || isBatchMatching,
                working = state.databaseBusy,
                onExport = onExportDatabasePicked,
                onImport = onImportDatabasePicked,
                onCleanup = onCleanupMissingRecords,
                onClear = onClearDatabase
            )
            SettingsTab.Reading -> ReadingSettingsContent(
                state = state,
                onReadModeChange = onRemoteArchiveReadModeChange,
                onCachePolicyChange = onRemoteCachePolicyChange,
                onCacheLimitChange = onRemoteCacheLimitMbChange,
                onBlockSizeChange = onRemoteRangeBlockSizeKbChange,
                onAllowBatchFullDownloadChange = onAllowBatchRemoteFullDownloadChange,
                onClearCache = onClearRemoteArchiveCache
            )
            SettingsTab.Match -> {
                MatchSettingsContent(
                    state = state,
                    isBatchMatching = isBatchMatching,
                    onRemoveUnderscoreInMatchTitleChange = onRemoveUnderscoreInMatchTitleChange,
                    onRemoveTrailingNumberSuffixInMatchTitleChange = onRemoveTrailingNumberSuffixInMatchTitleChange,
                    onAutoMatchExactTitleChange = onAutoMatchExactTitleChange,
                    onAutoMatchUniqueSamePageChange = onAutoMatchUniqueSamePageChange,
                    onAutoMatchSingleResultChange = onAutoMatchSingleResultChange,
                    onAutoMatchSamePageFirstChange = onAutoMatchSamePageFirstChange,
                    onAutoOpenNextReviewTaskChange = onAutoOpenNextReviewTaskChange,
                    onFilteredMatchLanguagesChange = onFilteredMatchLanguagesChange,
                    onMatchSearchTimeoutSecondsChange = onMatchSearchTimeoutSecondsChange,
                    onBatchMatchThreadsChange = onBatchMatchThreadsChange,
                    onStartBatchMatch = onStartBatchMatch,
                    onOpenTasks = onOpenTasks
                )
            }
        }
    }
}

@Composable
private fun MatchSettingsContent(
    state: SettingsUiState,
    isBatchMatching: Boolean,
    onRemoveUnderscoreInMatchTitleChange: (Boolean) -> Unit,
    onRemoveTrailingNumberSuffixInMatchTitleChange: (Boolean) -> Unit,
    onAutoMatchExactTitleChange: (Boolean) -> Unit,
    onAutoMatchUniqueSamePageChange: (Boolean) -> Unit,
    onAutoMatchSingleResultChange: (Boolean) -> Unit,
    onAutoMatchSamePageFirstChange: (Boolean) -> Unit,
    onAutoOpenNextReviewTaskChange: (Boolean) -> Unit,
    onFilteredMatchLanguagesChange: (String) -> Unit,
    onMatchSearchTimeoutSecondsChange: (Int) -> Unit,
    onBatchMatchThreadsChange: (Int) -> Unit,
    onStartBatchMatch: () -> Unit,
    onOpenTasks: () -> Unit
) {
    SectionTitle("标题处理")

    SwitchItem("匹配时删除标题中的下划线", "默认开启。hitomi 下载文件名时，?、| 等特殊字符有时会变成 _，开启后会从搜索词中删除这些下划线。",
        state.removeUnderscoreInMatchTitle, onRemoveUnderscoreInMatchTitleChange)

    SwitchItem("匹配时删除末尾的 (数字)", "默认开启。用于去掉文件名末尾的 (1)、(2)、(123) 等重复编号。",
        state.removeTrailingNumberSuffixInMatchTitle, onRemoveTrailingNumberSuffixInMatchTitleChange)

    HorizontalDivider(
        modifier = Modifier.padding(vertical = 8.dp)
    )

    SectionTitle("自动匹配规则")

    SwitchItem("自动匹配名称完全相同的", "默认开启。若候选标题或日文标题与搜索词完全一致，且完全匹配项唯一，则自动绑定。",
        state.autoMatchExactTitle, onAutoMatchExactTitleChange)

    SwitchItem("自动匹配搜索结果仅一个的", "默认关闭。若只搜到一个候选，可参与自动匹配。",
        state.autoMatchSingleResult, onAutoMatchSingleResultChange)

    SwitchItem("自动匹配唯一页数相同的", "默认开启。若候选中只有一个条目的页数与本地页数相同，则自动绑定。",
        state.autoMatchUniqueSamePage, onAutoMatchUniqueSamePageChange)

    SwitchItem("自动匹配页数相同的第一个", "默认开启。若同时开启“搜索结果仅一个”，则必须“仅一个候选且页数相同”才会自动匹配。",
        state.autoMatchSamePageFirst, onAutoMatchSamePageFirstChange)

    SwitchItem("复核绑定后自动打开下一个", "开启后，在任务详情中绑定候选成功后，会自动切换到下一个需要复核的任务。",
        state.autoOpenNextReviewTask, onAutoOpenNextReviewTaskChange)

    HorizontalDivider(
        modifier = Modifier.padding(vertical = 8.dp)
    )

    SectionTitle("搜索与批量匹配")
    SettingsNumberField("批量匹配线程数", state.batchMatchThreads, onBatchMatchThreadsChange, 1..6)
    SettingsNumberField("匹配搜索超时", state.matchSearchTimeoutSeconds, onMatchSearchTimeoutSecondsChange, 10..360, " 秒")

    ListItem(
        headlineContent = {
            Text("过滤候选语言")
        },
        supportingContent = {
            OutlinedTextField(
                value = state.filteredMatchLanguagesText,
                onValueChange = onFilteredMatchLanguagesChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text("spanish, korean")
                }
            )
        }
    )

    HorizontalDivider(
        modifier = Modifier.padding(vertical = 8.dp)
    )

    SectionTitle("批量匹配")

    ListItem(
        headlineContent = {
            Text("批量匹配未匹配作品")
        },
        supportingContent = {
            Text("会为所有未匹配作品创建匹配任务。无法自动匹配的项目会进入“需要复核”。")
        },
        trailingContent = {
            Button(
                onClick = onStartBatchMatch,
                enabled = !isBatchMatching
            ) {
                Text(if (isBatchMatching) "运行中" else "开始")
            }
        }
    )

    ListItem(
        headlineContent = {
            Text("查看匹配任务")
        },
        supportingContent = {
            Text("查看进行中、成功、失败、跳过和需要复核的任务。")
        },
        trailingContent = {
            TextButton(
                onClick = onOpenTasks
            ) {
                Text("打开")
            }
        }
    )
}

@Composable
private fun ReadingSettingsContent(
    state: SettingsUiState,
    onReadModeChange: (RemoteArchiveReadMode) -> Unit,
    onCachePolicyChange: (RemoteCachePolicy) -> Unit,
    onCacheLimitChange: (Int) -> Unit,
    onBlockSizeChange: (Int) -> Unit,
    onAllowBatchFullDownloadChange: (Boolean) -> Unit,
    onClearCache: () -> Unit
) {
    SectionTitle("远程压缩包读取")
    ListItem(
        headlineContent = { Text("读取策略") },
        supportingContent = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                RemoteArchiveReadMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.remoteArchiveReadMode == mode,
                        onClick = { onReadModeChange(mode) },
                        label = {
                            Text(
                                when (mode) {
                                    RemoteArchiveReadMode.RangeWithDownloadFallback -> "Range 优先，失败时下载"
                                    RemoteArchiveReadMode.RangeOnly -> "仅 Range"
                                    RemoteArchiveReadMode.DownloadOnly -> "总是完整下载"
                                }
                            )
                        }
                    )
                }
            }
        }
    )
    SwitchItem("批量匹配允许完整下载", "关闭时，批量任务不会为了读取页数而下载整个远程压缩包。",
        state.allowBatchRemoteFullDownload, onAllowBatchFullDownloadChange)
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    SectionTitle("远程缓存")
    ListItem(
        headlineContent = { Text("缓存策略") },
        supportingContent = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                RemoteCachePolicy.entries.forEach { policy ->
                    FilterChip(
                        selected = state.remoteCachePolicy == policy,
                        onClick = { onCachePolicyChange(policy) },
                        label = {
                            Text(
                                when (policy) {
                                    RemoteCachePolicy.Lru -> "LRU"
                                    RemoteCachePolicy.Session -> "仅本次"
                                    RemoteCachePolicy.Persistent -> "永久"
                                }
                            )
                        }
                    )
                }
            }
        }
    )
    SettingsNumberField("缓存上限", state.remoteCacheLimitMb, onCacheLimitChange, 128..32768, " MiB")
    SettingsNumberField("Range 分块大小", state.remoteRangeBlockSizeKb, onBlockSizeChange, 64..4096, " KiB")
    ListItem(
        headlineContent = { Text("已用 ${formatBytes(state.remoteCacheUsageBytes)}") },
        supportingContent = { Text("清理远程 Range 块与完整压缩包，不删除封面和数据库。") },
        trailingContent = {
            Button(onClick = onClearCache) { Text("清理") }
        }
    )
}
