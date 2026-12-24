package com.ice.hitomimanager.ui.screen

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.MatchTaskDetailUiState
import com.ice.hitomimanager.data.local.entity.MatchCandidateEntity
import com.ice.hitomimanager.data.local.entity.MatchTaskEntity
import com.ice.hitomimanager.data.model.MatchTaskStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchTaskDetailScreen(
    state: MatchTaskDetailUiState,
    onBack: () -> Unit,
    onBindCandidate: (MatchCandidateEntity) -> Unit,
    onOpenMatchPage: (MatchTaskEntity) -> Unit,
    onPreviewTask: (MatchTaskEntity) -> Unit,
    onToggleTaskSkip: (MatchTaskEntity) -> Unit,
    onAdjacent: (Boolean) -> Unit
) {
    val saving = state.isBinding || state.isRefreshing
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                title = { Text(if (saving) "正在处理" else "匹配任务") },
                actions = {
                    if (saving) CircularProgressIndicator(Modifier.padding(end = 16.dp).size(22.dp), strokeWidth = 2.dp)
                }
            )
        }
    ) { padding ->
        val task = state.task
        if (task == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("任务不存在")
            }
            return@Scaffold
        }
        val busy = saving || task.status == MatchTaskStatus.Pending || task.status == MatchTaskStatus.Running
        val adjacent by rememberUpdatedState(onAdjacent)
        key(task.id) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).pointerInput(task.id, saving) {
                    if (saving) return@pointerInput
                    val threshold = 80.dp.toPx()
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onHorizontalDrag = { _, delta -> distance += delta },
                        onDragEnd = {
                            if (kotlin.math.abs(distance) >= threshold) adjacent(distance < 0)
                        }
                    )
                },
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                item {
                    TaskHeader(task, busy,
                        onOpenMatchPage = { onOpenMatchPage(task) },
                        onPreview = { onPreviewTask(task) },
                        onSkip = {
                            onToggleTaskSkip(task)
                            if (task.status == MatchTaskStatus.Skipped) onBack()
                        }
                    )
                    state.error?.let {
                        SelectionContainer {
                            Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Text("候选 (${state.candidates.size})", Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.titleSmall)
                }
                if (state.candidates.isEmpty()) {
                    item {
                        Text("暂无候选", Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(state.candidates, key = { it.id }) { candidate ->
                    MatchCandidateRow(
                        id = candidate.galleryId,
                        title = candidate.title,
                        japaneseTitle = candidate.japaneseTitle,
                        language = candidate.language,
                        type = candidate.type,
                        date = candidate.date,
                        localPageCount = task.localPageCount,
                        pageCount = candidate.pageCount,
                        selected = candidate.selected,
                        enabled = !busy,
                        onBind = { onBindCandidate(candidate) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskHeader(
    task: MatchTaskEntity,
    busy: Boolean,
    onOpenMatchPage: () -> Unit,
    onPreview: () -> Unit,
    onSkip: () -> Unit
) {
    val skipped = task.status == MatchTaskStatus.Skipped
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.small, color = colors.surfaceContainer
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MatchPreview(
                task.coverFilePath, task.displayName,
                "本地页数 · ${task.localPageCount ?: "未知"}",
                listOfNotNull(matchTaskStatusLabel(task.status), task.matchedGalleryId?.let { "ID: $it" })
                    .joinToString(" · ")
            )
            if (task.query.isNotBlank()) {
                SelectionContainer { Text("搜索词：${task.query}", style = MaterialTheme.typography.bodySmall) }
            }
            task.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                SelectionContainer {
                    Text(message, style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == MatchTaskStatus.Failed) colors.error else colors.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                MediaAction("打开阅读器", Icons.Default.PlayArrow, onClick = onPreview)
                FilledTonalButton(
                    onClick = onOpenMatchPage, enabled = !busy,
                    modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("匹配元数据", maxLines = 1) }
                if (skipped) MediaAction("取消跳过", Icons.Default.Close, !busy, onSkip)
                else if (task.status == MatchTaskStatus.Failed || task.status == MatchTaskStatus.NeedReview) {
                    MediaAction("跳过", Icons.Default.FastForward, !busy, onSkip)
                }
            }
        }
    }
}
