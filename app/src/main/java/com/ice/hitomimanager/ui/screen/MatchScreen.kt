package com.ice.hitomimanager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.MatchUiState
import com.ice.hitomimanager.data.model.HitomiBookMeta

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchScreen(
    state: MatchUiState,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onIdMatch: () -> Unit,
    onOpenSearchWebView: () -> Unit,
    onToggleSearchDiagnosticRaw: () -> Unit,
    onRead: () -> Unit,
    onBind: (HitomiBookMeta) -> Unit
) {
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    val busy = state.isSearching || state.isBinding
    val media = state.book
    val ready = !busy && media != null
    val search = {
        focus.clearFocus()
        if (ready) onSearch()
    }
    LaunchedEffect(state.error) {
        if (state.error != null && list.firstVisibleItemIndex > 0) list.scrollToItem(0)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                title = { Text(when {
                    state.isBinding -> "正在绑定"
                    state.isSearching -> "正在搜索"
                    else -> "匹配元数据"
                }) },
                actions = {
                    if (busy) CircularProgressIndicator(Modifier.padding(end = 16.dp).size(22.dp), strokeWidth = 2.dp)
                }
            )
        }
    ) { padding ->
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentPadding = PaddingValues(bottom = 20.dp)
        ) {
            if (media != null) {
                item(key = "preview") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        MatchPreview(
                            media.coverFilePath, media.displayName,
                            state.localPageCount?.let { "本地 $it 页" } ?: "本地页数未知",
                            media.sourceGalleryId?.let { "已匹配 ID: $it" }
                        )
                        state.remoteProgress?.let { progress ->
                            val fraction = if (progress.totalBytes > 0L) {
                                " ${progress.bytesRead * 100L / progress.totalBytes}%"
                            } else ""
                            Text(progress.stage + fraction, Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                        }
                    }
                }
                item(key = "query") {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.query,
                            onValueChange = onQueryChange,
                            enabled = ready,
                            label = { Text("搜索标题 / ID") },
                            singleLine = true,
                            trailingIcon = if (state.query.isNotEmpty()) ({
                                IconButton(onClick = { onQueryChange("") }, enabled = ready) {
                                    Icon(Icons.Default.Close, "清除搜索")
                                }
                            }) else null,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search() }),
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MediaAction("打开阅读器", Icons.Default.PlayArrow, ready, onRead)
                            MediaAction("搜索", Icons.Default.Search, ready, search)
                            OutlinedButton(
                                onClick = { focus.clearFocus(); onIdMatch() }, enabled = ready,
                                modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)
                            ) { Text("ID 匹配", maxLines = 1) }
                            IconButton(
                                onClick = { focus.clearFocus(); onOpenSearchWebView() },
                                enabled = ready && state.query.isNotBlank()
                            ) { Icon(Icons.Default.Public, "打开网页") }
                        }
                    }
                }
            }
            if (state.error != null) {
                item(key = "error") {
                    SelectionContainer {
                        Text(state.error, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (state.searchDiagnosticSummary != null || state.candidates.isNotEmpty()) {
                item(key = "summary") {
                    SearchSummary(state, onToggleSearchDiagnosticRaw)
                }
            }
            items(state.candidates, key = { "match:${it.id}" }) { meta ->
                MatchCandidateRow(
                    id = meta.id,
                    title = meta.title,
                    japaneseTitle = meta.japaneseTitle,
                    language = meta.language,
                    type = meta.type,
                    date = meta.date,
                    localPageCount = state.localPageCount,
                    pageCount = meta.pageCount,
                    enabled = !busy,
                    onBind = { onBind(meta) }
                )
            }
        }
    }
}

@Composable
private fun SearchSummary(state: MatchUiState, onToggleRaw: () -> Unit) {
    val context = LocalContext.current
    val raw = state.searchDiagnosticRaw
    val summary = state.searchDiagnosticSummary
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (state.candidates.isEmpty() && !summary.isNullOrBlank() && summary != state.error) {
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("候选 (${state.candidates.size})", style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f))
            if (!raw.isNullOrBlank()) {
                TextButton(onClick = onToggleRaw) { Text(if (state.showSearchDiagnosticRaw) "收起详情" else "展开详情") }
                IconButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("匹配诊断", raw))
                    Toast.makeText(context, "已复制诊断", Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Default.ContentCopy, "复制诊断", Modifier.size(20.dp)) }
            }
        }
        if (state.showSearchDiagnosticRaw && !raw.isNullOrBlank()) {
            SelectionContainer {
                Text(
                    raw, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
                        .verticalScroll(rememberScrollState()).padding(12.dp)
                )
            }
        }
    }
}
