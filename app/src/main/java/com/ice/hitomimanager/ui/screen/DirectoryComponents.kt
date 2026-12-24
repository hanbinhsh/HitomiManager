package com.ice.hitomimanager.ui.screen

import com.ice.hitomimanager.domain.scanner.ScanProgress
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.LibraryUiState
import com.ice.hitomimanager.data.model.LibraryFolderNode

@Composable
internal fun DirectoryHeading(state: LibraryUiState, canNavigateUp: Boolean, onUp: () -> Unit) {
    val source = state.librarySources.firstOrNull { it.id == state.currentDirectorySourceId }
    val path = if (source == null) "来源根目录" else {
        listOf(source.name, state.currentDirectoryPath).filter(String::isNotBlank).joinToString(" / ")
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(enabled = canNavigateUp, onClick = onUp) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "上一级")
        }
        Column(Modifier.weight(1f)) {
            key(path) {
                Text(
                    path, style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.horizontalScroll(rememberScrollState(), reverseScrolling = true),
                    maxLines = 1
                )
            }
            Text(
                if (source == null) "${state.directoryFolders.size} 个来源"
                else "${state.directoryFolders.size} 个文件夹 · ${state.directoryBooks.size} 本",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
internal fun DirectoryRow(
    folder: LibraryFolderNode,
    color: Color,
    onOpen: (LibraryFolderNode) -> Unit
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = color),
        leadingContent = { Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
        modifier = Modifier.clickable { onOpen(folder) }
    )
}

@Composable
internal fun ScanStatus(
    progress: ScanProgress?,
    error: String?,
    onCancel: () -> Unit,
    onDismissError: () -> Unit
) {
    if (progress != null) {
        val (done, total, path, source, stopping) = progress
        val count = if (total > 0) "$done / $total" else "正在读取目录"
        val name = path?.takeUnless { it.isBlank() || it == source }?.substringAfterLast('/')
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 3.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (stopping) "正在停止扫描" else source ?: "正在扫描",
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (!stopping) Text(count, style = MaterialTheme.typography.labelMedium)
                }
                if (total > 0) {
                    LinearProgressIndicator(
                        progress = { (done.toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!name.isNullOrBlank()) {
                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            MediaAction("停止扫描", Icons.Default.Stop, enabled = !stopping, onClick = onCancel)
        }
    } else if (!error.isNullOrBlank()) {
        var expanded by remember(error) { mutableStateOf(false) }
        Surface(color = MaterialTheme.colorScheme.errorContainer) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(error, modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                IconButton(onClick = { expanded = true }) {
                    Icon(Icons.Default.Info, "查看错误详情", Modifier.size(20.dp))
                }
                IconButton(onClick = onDismissError) {
                    Icon(Icons.Default.Close, "关闭错误提示", Modifier.size(20.dp))
                }
            }
        }
        if (expanded) {
            AlertDialog(
                onDismissRequest = { expanded = false },
                title = { Text("错误详情") },
                text = {
                    SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(error) }
                },
                confirmButton = {
                    TextButton(onClick = { expanded = false }) { Text("关闭") }
                }
            )
        }
    }
}
