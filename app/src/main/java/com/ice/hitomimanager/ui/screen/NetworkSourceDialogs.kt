package com.ice.hitomimanager.ui.screen

import com.ice.hitomimanager.data.model.LibrarySource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.data.model.LibrarySourceType
import com.ice.hitomimanager.data.model.RemoteIndexMode
import com.ice.hitomimanager.data.model.WebDavSourceForm

@Composable
internal fun SourceTypeDialog(onPick: (LibrarySourceType) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加来源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(LibrarySourceType.LocalSaf, LibrarySourceType.WebDav, LibrarySourceType.Smb).forEach { type ->
                    FilledTonalButton(onClick = { onPick(type) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(when (type) {
                            LibrarySourceType.LocalSaf -> Icons.Default.FolderOpen
                            LibrarySourceType.WebDav -> Icons.Default.Cloud
                            LibrarySourceType.Smb -> Icons.Default.Storage
                        }, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Text(when (type) {
                            LibrarySourceType.LocalSaf -> "本地目录"
                            LibrarySourceType.WebDav -> "WebDAV"
                            LibrarySourceType.Smb -> "SMB"
                        })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
internal fun NetworkSourceDialog(
    form: WebDavSourceForm,
    previous: LibrarySource?,
    failed: Boolean,
    busy: Boolean,
    message: String?,
    onChange: (WebDavSourceForm) -> Unit,
    onTest: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val smb = form.type == LibrarySourceType.Smb
    val protocol = if (smb) "SMB" else "WebDAV"
    var showPassword by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val canKeepPassword = previous?.hasStoredPassword == true &&
        previous.webDavBaseUrl == form.baseUrl.trim().trimEnd('/') &&
        previous.webDavUsername == form.username.trim() &&
        previous.webDavAllowInsecureTls == form.allowInsecureTls
    val connectValid = form.connectTimeoutSecondsText.toIntOrNull() in 5..300
    val readValid = form.readTimeoutSecondsText.toIntOrNull() in 5..600
    val valid = form.baseUrl.isNotBlank() && connectValid && readValid
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    LaunchedEffect(message) {
        if (message != null) scroll.animateScrollTo(0)
    }
    AlertDialog(
        onDismissRequest = { if (!busy || !saving) onDismiss() },
        title = { Text("${if (form.editingSourceId == null) "添加" else "编辑"} $protocol") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                message?.let {
                    SelectionContainer {
                        Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                OutlinedTextField(form.name, { onChange(form.copy(name = it)) },
                    label = { Text("名称") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(form.baseUrl, { onChange(form.copy(baseUrl = it)) },
                    label = { Text(if (smb) "服务器 / 共享名" else "服务器地址") },
                    placeholder = { Text(if (smb) "smb://192.168.8.1/share" else "https://example.com/dav") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), maxLines = 3,
                    enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(form.rootPath, { onChange(form.copy(rootPath = it)) },
                    label = { Text("扫描根路径") }, maxLines = 3, placeholder = { Text("/") },
                    enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(form.username, { onChange(form.copy(username = it)) },
                    label = { Text("用户名（可选）") },
                    placeholder = { Text(if (smb) "用户名 或 域\\用户名" else "用户名") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(form.password, { onChange(form.copy(password = it)) },
                    label = { Text(if (canKeepPassword) "密码（留空沿用）" else "密码") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showPassword) "隐藏密码" else "显示密码")
                    } })
                if (!smb) {
                    Row(
                        modifier = Modifier.fillMaxWidth().toggleable(
                            value = form.allowInsecureTls, enabled = !busy, role = Role.Switch,
                            onValueChange = { onChange(form.copy(allowInsecureTls = it)) }
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("允许不受信任证书", modifier = Modifier.weight(1f))
                        Switch(form.allowInsecureTls, onCheckedChange = null, enabled = !busy)
                    }
                }
                Text("索引模式", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    RemoteIndexMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = form.indexMode == mode,
                            onClick = { onChange(form.copy(indexMode = mode)) },
                            enabled = !busy,
                            shape = SegmentedButtonDefaults.itemShape(index, RemoteIndexMode.entries.size)
                        ) { Text(if (mode == RemoteIndexMode.Full) "完整索引" else "轻索引") }
                    }
                }
                OutlinedTextField(form.connectTimeoutSecondsText,
                    { onChange(form.copy(connectTimeoutSecondsText = it.filter(Char::isDigit))) },
                    label = { Text("连接超时（秒）") }, supportingText = { Text("5–300") }, isError = !connectValid,
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(form.readTimeoutSecondsText,
                    { onChange(form.copy(readTimeoutSecondsText = it.filter(Char::isDigit))) },
                    label = { Text("读取超时（秒）") }, supportingText = { Text("5–600") }, isError = !readValid,
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedButton(
                    onClick = { focus.clearFocus(); saving = false; onTest() },
                    enabled = valid && !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy && !saving) "正在连接…" else "测试连接") }
            }
        },
        confirmButton = {
            Button(
                onClick = { focus.clearFocus(); saving = true; onSave() },
                enabled = valid && !busy
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy && saving) "保存中" else "保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy || !saving) { Text("取消") }
        }
    )
}
