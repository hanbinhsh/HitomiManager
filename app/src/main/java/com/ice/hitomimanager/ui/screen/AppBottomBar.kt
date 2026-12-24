package com.ice.hitomimanager.ui.screen

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.data.model.LibraryLayoutMode
import com.ice.hitomimanager.data.model.LibrarySourceScope
import com.ice.hitomimanager.data.model.HomeTab as LibraryTab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <S> LibraryTopBar(
    scopes: List<LibrarySourceScope>,
    selectedKey: String,
    onSourceChange: (String) -> Unit,
    scanning: Boolean,
    onRescan: () -> Unit,
    onSettings: () -> Unit,
    selectedTab: LibraryTab,
    layout: LibraryLayoutMode,
    allowDirectory: Boolean,
    onLayoutChange: (LibraryLayoutMode) -> Unit,
    sortOptions: List<S>,
    currentSort: S,
    sortLabel: (S) -> String,
    onSort: (S) -> Unit
) {
    var showSources by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    val selected = scopes.firstOrNull { it.key == selectedKey }
    val browsing = selectedTab == LibraryTab.Library || selectedTab == LibraryTab.Search
    Surface {
        BoxWithConstraints(Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets)) {
            val compact = maxWidth < 346.dp * LocalDensity.current.fontScale && browsing
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clickable(enabled = scopes.isNotEmpty(), role = Role.Button, onClickLabel = "选择来源") {
                                showSources = true
                            }
                            .padding(start = 16.dp, top = 6.dp, bottom = 6.dp)
                    ) {
                        Text(
                            "Hitomi Manager",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (scopes.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = selected?.label ?: "全部",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f, fill = false),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(Icons.Default.ExpandMore, "选择来源", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    DropdownMenu(expanded = showSources, onDismissRequest = { showSources = false }) {
                        if (compact) {
                            DropdownMenuItem(
                                text = { Text("重新扫描") },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                enabled = !scanning,
                                onClick = { showSources = false; onRescan() }
                            )
                            HorizontalDivider()
                        }
                        scopes.forEach { scope ->
                            val active = scope.key == selectedKey
                            DropdownMenuItem(
                                text = { Text(scope.label, color = if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current) },
                                trailingIcon = if (active) ({ Icon(Icons.Default.Check, "当前来源") }) else null,
                                onClick = {
                                    showSources = false
                                    if (!active) onSourceChange(scope.key)
                                }
                            )
                        }
                    }
                }
                if (scopes.isNotEmpty() && browsing) {
                    Box {
                        IconButton(onClick = { showSort = true }) {
                            Icon(Icons.AutoMirrored.Filled.Sort, "排序")
                        }
                        DropdownMenu(expanded = showSort, onDismissRequest = { showSort = false }) {
                            sortOptions.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(sortLabel(mode)) },
                                    trailingIcon = if (mode == currentSort) ({ Icon(Icons.Default.Check, "当前排序") }) else null,
                                    onClick = {
                                        showSort = false
                                        if (mode != currentSort) onSort(mode)
                                    }
                                )
                            }
                        }
                    }
                    val next = layout.nextMode(allowDirectory && selectedTab == LibraryTab.Library)
                    IconButton(onClick = { onLayoutChange(next) }) {
                        when (next) {
                            LibraryLayoutMode.List -> Icon(Icons.AutoMirrored.Filled.ViewList, "切换到列表布局")
                            LibraryLayoutMode.Grid -> Icon(Icons.Default.GridView, "切换到网格布局")
                            LibraryLayoutMode.Directory -> Icon(Icons.Default.FolderOpen, "切换到目录布局")
                        }
                    }
                }
                if (scopes.isNotEmpty() && !compact) {
                    IconButton(enabled = !scanning, onClick = onRescan) { Icon(Icons.Default.Refresh, "重新扫描") }
                }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "设置") }
            }
        }
    }
}

@Composable
internal fun AppBottomBar(selectedTab: LibraryTab, onSelectTab: (LibraryTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()
                .heightIn(min = 48.dp).height(IntrinsicSize.Min)
        ) {
            LibraryTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val (icon, label) = when (tab) {
                    LibraryTab.Library -> Icons.Default.Home to "书架"
                    LibraryTab.Tags -> Icons.Default.FilterAlt to "筛选"
                    LibraryTab.Search -> Icons.Default.Search to "搜索"
                    LibraryTab.Tasks -> Icons.AutoMirrored.Filled.Assignment to "任务"
                }
                val indicator by animateColorAsState(
                    if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    label = "tabIndicator"
                )
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .selectable(selected = selected, role = Role.Tab) { onSelectTab(tab) }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.size(48.dp, 24.dp).background(indicator, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(19.dp),
                            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun LibrarySearchField(
    query: String,
    hint: String,
    onChange: (String) -> Unit,
    onClear: () -> Unit
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = if (query.isNotEmpty()) ({
            IconButton(onClick = onClear) { Icon(Icons.Default.Close, "清除搜索") }
        }) else null,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

@Composable
internal fun EmptyLibrary(modifier: Modifier, onOpenSettings: () -> Unit) {
    Column(
        modifier.padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.FolderOpen, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("还没有添加书库来源", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text("本地目录、WebDAV 或 SMB 网络盘", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onOpenSettings) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加来源")
        }
    }
}
