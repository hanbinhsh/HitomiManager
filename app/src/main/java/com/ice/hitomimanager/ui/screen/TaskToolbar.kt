package com.ice.hitomimanager.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.LibraryUiState
import com.ice.hitomimanager.data.model.MatchTaskFilter

private enum class BatchAction(val title: String, val description: String) {
    Match("批量匹配", "为当前范围内尚未绑定、也不在任务队列中的作品创建匹配任务。"),
    Retry("重试失败", "重新匹配当前范围内的全部失败任务，包括没有搜索到候选的任务。"),
    Recoverable("重试异常失败", "重试当前范围内的失败任务，排除没有搜索到候选的任务。")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskToolbar(
    state: LibraryUiState,
    onFilterChange: (MatchTaskFilter) -> Unit,
    onStart: () -> Unit,
    onRetryFailed: () -> Unit,
    onRetryRecoverable: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<BatchAction?>(null) }
    fun count(filter: MatchTaskFilter) = state.matchTaskFilterCounts[filter] ?: 0
    fun enabled(action: BatchAction) = !state.isBatchMatching && when (action) {
        BatchAction.Match -> count(MatchTaskFilter.Unqueued) > 0
        BatchAction.Retry, BatchAction.Recoverable -> count(MatchTaskFilter.Failed) > 0
    }
    pending?.let { action ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("${action.title}？") },
            text = { Text(action.description) },
            confirmButton = {
                Button(enabled = enabled(action), onClick = {
                    pending = null
                    when (action) {
                        BatchAction.Match -> onStart()
                        BatchAction.Retry -> onRetryFailed()
                        BatchAction.Recoverable -> onRetryRecoverable()
                    }
                }) { Text("确认") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } }
        )
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            MatchTaskFilter.entries.forEach { filter ->
                FilterOption(
                    text = "${filter.label}(${count(filter)})",
                    selected = state.taskFilter == filter,
                    horizontalPadding = 6.dp
                ) {
                    onFilterChange(filter)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                enabled = enabled(BatchAction.Match),
                onClick = { pending = BatchAction.Match }
            ) {
                Text(BatchAction.Match.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                enabled = enabled(BatchAction.Retry),
                onClick = { pending = BatchAction.Retry }
            ) {
                Text(BatchAction.Retry.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(enabled = !state.isBatchMatching, onClick = { showMenu = true }) {
                    Icon(Icons.Default.MoreVert, "更多匹配操作")
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    val action = BatchAction.Recoverable
                    DropdownMenuItem(
                        text = { Text(action.title) },
                        enabled = enabled(action),
                        onClick = { showMenu = false; pending = action }
                    )
                }
            }
        }
        state.batchProgress?.let { progress ->
            Text(
                text = if (progress.total > 0) "${progress.title}  ${progress.completed} / ${progress.total}"
                    else "正在准备${progress.title}",
                style = MaterialTheme.typography.bodySmall
            )
            if (progress.total > 0) {
                LinearProgressIndicator(
                    progress = { progress.completed.toFloat() / progress.total },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

private val MatchTaskFilter.label: String
    get() = when (this) {
        MatchTaskFilter.All -> "全部"
        MatchTaskFilter.Running -> "进行中"
        MatchTaskFilter.Success -> "成功"
        MatchTaskFilter.NeedReview -> "需复核"
        MatchTaskFilter.Failed -> "失败"
        MatchTaskFilter.Skipped -> "跳过"
        MatchTaskFilter.Unqueued -> "未匹配"
    }

@Composable
internal fun TaskEmptyText(text: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun TaskActions(
    enabled: Boolean,
    onMatch: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onSkip: (() -> Unit)? = null,
    onCancelSkip: (() -> Unit)? = null
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        onMatch?.let {
            MediaAction("匹配", Icons.Default.Link, enabled, it)
        }
        onRetry?.let {
            MediaAction("重试", Icons.Default.Refresh, enabled, it)
        }
        onSkip?.let {
            MediaAction("跳过", Icons.Default.FastForward, enabled, it)
        }
        onCancelSkip?.let {
            MediaAction("取消跳过", Icons.Default.Close, enabled, it)
        }
    }
}
