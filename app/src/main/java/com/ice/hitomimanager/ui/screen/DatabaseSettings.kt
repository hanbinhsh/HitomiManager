package com.ice.hitomimanager.ui.screen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class PendingAction { Import, Cleanup, Clear }

@Composable
internal fun DatabaseSettings(
    scopeLabel: String,
    busy: Boolean,
    working: Boolean,
    onExport: (Uri) -> Unit,
    onImport: (Uri) -> Unit,
    onCleanup: () -> Unit,
    onClear: () -> Unit
) {
    var pending by rememberSaveable { mutableStateOf<PendingAction?>(null) }
    var importUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) onExport(uri) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importUri = uri
            pending = PendingAction.Import
        }
    }
    val enabled = !busy && !working
    if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (busy) {
        Text("扫描或匹配完成后可管理数据库。", Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SectionTitle("备份与恢复")
    DatabaseAction("导出数据库", "保存所有来源和匹配记录，不含密码及媒体文件。", Icons.Default.Upload, enabled) {
        val time = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        exporter.launch("hitomi_manager_$time.db")
    }
    DatabaseAction("导入数据库", "从 .db 文件恢复并替换现有数据库。", Icons.Default.Download, enabled) {
        importer.launch(arrayOf("application/octet-stream", "application/vnd.sqlite3", "application/x-sqlite3", "*/*"))
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    SectionTitle("记录管理")
    DatabaseAction("清理缺失记录", "范围：$scopeLabel。保留原始文件。", Icons.Default.CleaningServices, enabled) {
        pending = PendingAction.Cleanup
    }
    DatabaseAction("清空数据库", "移除全部来源、匹配信息、标签和任务。", Icons.Default.DeleteOutline, enabled) {
        pending = PendingAction.Clear
    }
    val uri = importUri
    val dismiss = { pending = null; importUri = null }
    when (pending) {
        PendingAction.Import -> if (uri != null) ConfirmSettingsAction(
            "替换当前数据库？",
            "此操作会覆盖所有来源和匹配记录。请先确认已备份。导入后需重新扫描，网络盘密码不会从备份中恢复。",
            "确认导入", dismiss
        ) { if (enabled) onImport(uri) }
        PendingAction.Cleanup -> ConfirmSettingsAction(
            "清理缺失记录？",
            "将删除“$scopeLabel”最近一次成功扫描未找到的记录。选择全部时还会删除已解绑来源的缓存记录。不会删除原始文件。",
            "确认清理", dismiss
        ) { if (enabled) onCleanup() }
        PendingAction.Clear -> ConfirmSettingsAction(
            "清空数据库？",
            "将删除全部来源配置、媒体记录、匹配信息、标签和任务，且无法撤销。不会删除原始文件。",
            "确认清空", dismiss
        ) { if (enabled) onClear() }
        null -> Unit
    }
}

@Composable
private fun DatabaseAction(
    title: String,
    description: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        trailingContent = {
            FilledTonalIconButton(onClick = onClick, enabled = enabled) { Icon(icon, title) }
        }
    )
}
