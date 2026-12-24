package com.ice.hitomimanager.ui.screen

import com.ice.hitomimanager.ThemeMode
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.data.model.LibraryLayoutMode
import com.ice.hitomimanager.data.model.SettingsTab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsFrame(
    selectedTab: SettingsTab,
    onTabChange: (SettingsTab) -> Unit,
    onBack: () -> Unit,
    message: String?,
    onMessageShown: () -> Unit,
    content: @Composable () -> Unit
) {
    val focus = LocalFocusManager.current
    val holder = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Short)
            onMessageShown()
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = { focus.clearFocus(); onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            BoxWithConstraints {
                val tabs: @Composable () -> Unit = {
                    SettingsTab.entries.forEach { tab ->
                        Tab(
                            selected = selectedTab == tab,
                            onClick = {
                                focus.clearFocus()
                                onTabChange(tab)
                            },
                            modifier = Modifier.heightIn(min = 46.dp)
                        ) {
                            Text(
                                when (tab) {
                                    SettingsTab.Directory -> "目录"
                                    SettingsTab.Display -> "显示"
                                    SettingsTab.Reading -> "阅读"
                                    SettingsTab.Match -> "匹配"
                                    SettingsTab.Database -> "数据库"
                                },
                                maxLines = 1,
                                softWrap = false,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
                if (maxWidth >= 290.dp * LocalDensity.current.fontScale) {
                    PrimaryTabRow(selectedTabIndex = selectedTab.ordinal, tabs = tabs)
                } else {
                    PrimaryScrollableTabRow(selectedTabIndex = selectedTab.ordinal, edgePadding = 0.dp, tabs = tabs)
                }
            }
            holder.SaveableStateProvider(selectedTab.name) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                    content()
                }
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
internal fun SwitchItem(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) }
    )
}

@Composable
private fun <T> ChoiceRow(options: List<T>, selected: T, onSelect: (T) -> Unit, label: (T) -> String) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        options.forEachIndexed { index, value ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(label(value), maxLines = 1)
            }
        }
    }
}

@Composable
internal fun DisplaySettings(
    theme: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    layout: LibraryLayoutMode,
    columns: Int,
    onLayoutChange: (LibraryLayoutMode) -> Unit,
    onColumnsChange: (Int) -> Unit,
    showRematch: Boolean,
    onShowRematchChange: (Boolean) -> Unit,
    directOpen: Boolean,
    onDirectOpenChange: (Boolean) -> Unit,
    showShortcut: Boolean,
    onShowShortcutChange: (Boolean) -> Unit
) {
    SectionTitle("外观")
    ChoiceRow(ThemeMode.entries, theme, onThemeChange) {
        when (it) {
            ThemeMode.System -> "系统"
            ThemeMode.Light -> "浅色"
            ThemeMode.Dark -> "深色"
        }
    }
    SectionTitle("主页布局")
    ChoiceRow(LibraryLayoutMode.entries, layout, onLayoutChange) {
        when (it) {
            LibraryLayoutMode.List -> "列表"
            LibraryLayoutMode.Grid -> "网格"
            LibraryLayoutMode.Directory -> "目录"
        }
    }
    ListItem(
        headlineContent = { Text("网格列数") },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(enabled = columns > 2, onClick = { onColumnsChange(columns - 1) }) {
                    Icon(Icons.Default.Remove, "减少列数")
                }
                Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
                    Text(columns.toString(), style = MaterialTheme.typography.titleMedium)
                }
                FilledTonalIconButton(enabled = columns < 6, onClick = { onColumnsChange(columns + 1) }) {
                    Icon(Icons.Default.Add, "增加列数")
                }
            }
        }
    )
    SwitchItem("列表显示重匹配按钮", "仅影响已匹配的作品。", showRematch, onShowRematchChange)
    SwitchItem("网格显示阅读按钮", "在封面右下角显示阅读快捷入口。", showShortcut, onShowShortcutChange)
    SwitchItem("点击作品直接阅读", "在阅读器第一页向右滑动仍可查看详情。", directOpen, onDirectOpenChange)
}

@Composable
internal fun SettingsNumberField(
    title: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    range: IntRange,
    unit: String = ""
) {
    var draft by rememberSaveable { mutableStateOf(value.toString()) }
    var editing by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun commit() {
        val number = draft.toIntOrNull()?.coerceIn(range) ?: value
        if (number != value) onValueChange(number)
        draft = number.toString()
    }
    OutlinedTextField(
        value = if (editing) draft else value.toString(),
        onValueChange = { input ->
            if (input.all(Char::isDigit) && input.length <= 8) {
                draft = input
                // Persist valid edits immediately, but let users finish typing multi-digit values.
                input.toIntOrNull()?.takeIf { it in range && it != value }?.let(onValueChange)
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)
            .onFocusChanged {
                if (!editing && it.isFocused) draft = value.toString()
                if (editing && !it.isFocused) commit()
                editing = it.isFocused
            },
        label = { Text(title) },
        suffix = { Text("${range.first}–${range.last}$unit", style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() })
    )
}

@Composable
internal fun ConfirmSettingsAction(
    title: String,
    description: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(description, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            Button(
                onClick = { onDismiss(); onConfirm() },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
