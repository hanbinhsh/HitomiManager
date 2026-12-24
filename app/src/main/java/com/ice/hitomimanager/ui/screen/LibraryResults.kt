package com.ice.hitomimanager.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems

@Composable
internal fun ActiveFilterBanner(text: String, onClear: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.FilterAlt, null, Modifier.size(18.dp))
            Text(text, Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = onClear) {
                Icon(Icons.Default.Close, "清除筛选", Modifier.size(20.dp))
            }
        }
    }
}

@Composable
internal fun PagedResults(items: LazyPagingItems<*>, emptyText: String, content: @Composable () -> Unit) {
    val refresh = items.loadState.refresh
    val failure = (refresh as? LoadState.Error) ?: (items.loadState.append as? LoadState.Error)
    Column(Modifier.fillMaxSize()) {
        if (failure != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(failure.error.localizedMessage ?: "加载失败", Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = items::retry) { Text("重试") }
            }
        }
        if (items.itemCount > 0) {
            content()
        } else if (failure == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (refresh is LoadState.Loading) CircularProgressIndicator()
                else Text(emptyText, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> FilterResults(
    title: String,
    query: String,
    onQueryChange: (String) -> Unit,
    byCount: Boolean,
    onSort: (Boolean) -> Unit,
    listState: LazyListState,
    items: List<T>?,
    total: Int,
    selectedCount: Int,
    onClear: () -> Unit,
    label: (T) -> String,
    selected: (T) -> Boolean,
    toggle: (T) -> Unit
) {
    fun search(text: String) {
        listState.requestScrollToItem(0)
        onQueryChange(text)
    }
    LibrarySearchField(query, "搜索$title", ::search) { search("") }
    if (items == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            val count = if (query.isBlank()) "$total" else "${items.size} / $total"
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$title（$count）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (selectedCount > 0) {
                    TextButton(onClick = onClear) { Text("清除已选（$selectedCount）") }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterOption("出现次数", byCount) {
                    listState.requestScrollToItem(0)
                    onSort(true)
                }
                FilterOption("首字母", !byCount) {
                    listState.requestScrollToItem(0)
                    onSort(false)
                }
            }
        }
        if (items.isEmpty()) {
            item {
                Text(if (query.isBlank()) "暂无可筛选的$title" else "没有匹配的$title",
                    Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Bound composition to visible groups without copying the entire tag collection.
        items((items.size + GroupSize - 1) / GroupSize, contentType = { "filterGroup" }) { group ->
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val start = group * GroupSize
                for (index in start until minOf(start + GroupSize, items.size)) {
                    val entry = items[index]
                    FilterOption(label(entry), selected(entry)) { toggle(entry) }
                }
            }
        }
    }
}

private const val GroupSize = 24

@Composable
internal fun FilterOption(
    text: String,
    selected: Boolean,
    horizontalPadding: Dp = 9.dp,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Surface(
            selected = selected,
            onClick = onClick,
            shape = RoundedCornerShape(8.dp),
            color = if (selected) colors.primaryContainer else colors.surface,
            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant)
        ) {
            Box(Modifier.heightIn(min = 34.dp).padding(horizontal = horizontalPadding, vertical = 4.dp),
                contentAlignment = Alignment.Center) {
                Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
