package com.ice.hitomimanager.ui.screen

import androidx.core.net.toUri
import com.ice.hitomimanager.domain.scanner.ScanProgress
import com.ice.hitomimanager.data.model.AWAITING_RESCAN
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.data.model.LibrarySource
import com.ice.hitomimanager.data.model.LibrarySourceType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SourceSettings(
    sources: List<LibrarySource>,
    progress: ScanProgress?,
    error: String?,
    onCancel: () -> Unit,
    onDismissError: () -> Unit,
    busy: Boolean,
    scopeLabel: String,
    onAdd: () -> Unit,
    onRescan: () -> Unit,
    onScan: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onEditRemote: (LibrarySource) -> Unit,
    onUnlink: (String) -> Unit
) {
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var unlinkId by rememberSaveable { mutableStateOf<String?>(null) }
    val enabled = progress == null && !busy
    sources.firstOrNull { it.id == renameId }?.let { source ->
        var name by rememberSaveable(source.id) { mutableStateOf(source.name) }
        AlertDialog(
            onDismissRequest = { renameId = null },
            title = { Text("重命名目录") },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("显示名称") })
            },
            confirmButton = {
                Button(enabled = name.isNotBlank() && enabled, onClick = {
                    renameId = null
                    onRename(source.id, name.trim())
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameId = null }) { Text("取消") } }
        )
    }
    sources.firstOrNull { it.id == unlinkId }?.let { source ->
        ConfirmSettingsAction(
            "解绑来源？",
            "将移除“${source.name}”的来源配置和已保存的凭据。文件、封面、匹配信息和任务都会保留。",
            "解绑",
            onDismiss = { unlinkId = null },
            onConfirm = { if (enabled) onUnlink(source.id) }
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("来源（${sources.size}）", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        FilledTonalButton(enabled = enabled, onClick = onAdd) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加来源")
        }
    }
    ScanStatus(progress, error, onCancel, onDismissError)
    if (sources.isEmpty()) {
        Text("尚未添加本地目录、WebDAV 或 SMB 网络盘", Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    sources.forEach { source ->
        key(source.id) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)
            ) {
                Column(Modifier.padding(start = 14.dp, end = 10.dp, top = 14.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(source.type.icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(source.name, Modifier.weight(1f).padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.titleSmall)
                        Text(source.type.label, Modifier.padding(end = 6.dp),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    SelectionContainer {
                        Text(
                            remember(source) { source.locationText() },
                            modifier = Modifier.padding(top = 8.dp, end = 6.dp, bottom = 6.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (source.isRemote && !source.webDavUsername.isNullOrBlank() && !source.hasStoredPassword) {
                        Text("未保存密码，请编辑连接后重新输入", color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val scanLabel = remember(source.lastCompletedScanAt) {
                            when (val time = source.lastCompletedScanAt) {
                                null -> "尚未完成扫描"
                                AWAITING_RESCAN -> "待重新扫描"
                                else -> "上次扫描\n" + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(time))
                            }
                        }
                        Text(scanLabel,
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(enabled = enabled, onClick = { onScan(source.id) }) {
                            Icon(Icons.Default.Refresh, "扫描 ${source.name}")
                        }
                        IconButton(enabled = enabled, onClick = {
                            if (source.isRemote) onEditRemote(source) else renameId = source.id
                        }) {
                            Icon(Icons.Default.Edit, "编辑 ${source.name}", Modifier.size(21.dp))
                        }
                        IconButton(enabled = enabled, onClick = { unlinkId = source.id }) {
                            Icon(Icons.Default.LinkOff, "解绑 ${source.name}", Modifier.size(22.dp))
                        }
                    }
                }
            }
        }
    }
    if (sources.size > 1) {
        ListItem(
            headlineContent = { Text("扫描当前范围") },
            supportingContent = { Text(scopeLabel) },
            trailingContent = {
                IconButton(enabled = enabled, onClick = onRescan) { Icon(Icons.Default.Refresh, "扫描当前范围") }
            }
        )
    }
}

internal val LibrarySourceType.label: String
    get() = when (this) {
        LibrarySourceType.LocalSaf -> "本地目录"
        LibrarySourceType.WebDav -> "WebDAV"
        LibrarySourceType.Smb -> "SMB"
    }

internal val LibrarySourceType.icon
    get() = when (this) {
        LibrarySourceType.LocalSaf -> Icons.Default.FolderOpen
        LibrarySourceType.WebDav -> Icons.Default.Cloud
        LibrarySourceType.Smb -> Icons.Default.Storage
    }

private fun LibrarySource.locationText(): String {
    if (!isRemote) {
        // lastPathSegment already decodes SAF's escaped tree id.
        return rootUriString.toUri().lastPathSegment?.replaceFirst(":", "/")
            ?.takeIf { it.isNotBlank() } ?: rootUriString
    }
    return buildString {
        append(webDavBaseUrl.orEmpty())
        append("\n路径：")
        append(webDavRootPath.orEmpty().ifBlank { "/" })
        if (type == LibrarySourceType.WebDav && webDavAllowInsecureTls) append("\n允许不受信任证书")
    }
}
