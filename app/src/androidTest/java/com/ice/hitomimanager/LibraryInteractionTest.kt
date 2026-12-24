package com.ice.hitomimanager

import com.ice.hitomimanager.domain.scanner.ScanProgress
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ice.hitomimanager.data.model.*
import com.ice.hitomimanager.ui.screen.*
import com.ice.hitomimanager.ui.theme.HitomiManagerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun scanStatusPreventsRepeatedStopsAndKeepsLongErrorsDismissible() {
        val progress = mutableStateOf<ScanProgress?>(ScanProgress(2, 5, "dir/example", "Samples"))
        val message = "Samples: " + "folder/".repeat(80) + "deadline exceeded"
        val error = mutableStateOf<String?>(null)
        compose.setContent {
            HitomiManagerTheme(darkTheme = false) {
                ScanStatus(
                    progress.value, error.value,
                    onCancel = { progress.value = progress.value?.copy(stopping = true) },
                    onDismissError = { error.value = null }
                )
            }
        }
        compose.onNodeWithText("2 / 5").assertIsDisplayed()
        compose.onNodeWithText("example").assertIsDisplayed()
        compose.onNodeWithContentDescription("停止扫描").performClick().assertIsNotEnabled()
        compose.onNodeWithText("正在停止扫描").assertIsDisplayed()
        compose.runOnIdle {
            progress.value = null
            error.value = message
        }
        compose.onNodeWithContentDescription("查看错误详情").performClick()
        compose.onNodeWithText("错误详情").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithContentDescription("关闭错误提示").performClick()
        compose.onNodeWithText(message).assertDoesNotExist()
    }

    @Test
    fun switchTabsKeepsPositionAndReselectScrollsOnlyTheActiveTab() {
        val active = mutableStateOf(HomeTab.Library)
        compose.setContent {
            HitomiManagerTheme(darkTheme = false) {
                val scroll = rememberLibraryScrollStates()
                Column(Modifier.fillMaxSize()) {
                    val library = active.value == HomeTab.Library
                    LazyColumn(Modifier.weight(1f), state = if (library) scroll.library else scroll.tasks) {
                        items(250) { index -> Text((if (library) "Library" else "Tasks") + index) }
                    }
                    AppBottomBar(active.value) { tab ->
                        if (tab == active.value) scroll.resetTab(tab, LibraryLayoutMode.List)
                        else active.value = tab
                    }
                }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(90)
        compose.onNodeWithText("Library90").assertIsDisplayed()
        compose.onNodeWithText("任务").performClick()
        compose.onNodeWithText("Tasks0").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(60)
        compose.onNodeWithText("书架").performClick()
        compose.onNodeWithText("Library90").assertIsDisplayed()
        compose.onNodeWithText("书架").performClick()
        compose.onNodeWithText("Library0").assertIsDisplayed()
        compose.onNodeWithText("任务").performClick()
        compose.onNodeWithText("Tasks60").assertIsDisplayed()
        compose.onNodeWithText("任务").performClick()
        compose.onNodeWithText("Tasks0").assertIsDisplayed()
    }

    @Test
    fun toolbarOffersOnlyLayoutsSupportedByCurrentResults() {
        val active = mutableStateOf(HomeTab.Library)
        val filtered = mutableStateOf(true)
        val layout = mutableStateOf(LibraryLayoutMode.List)
        compose.setContent {
            HitomiManagerTheme(darkTheme = false) {
                LibraryTopBar(
                    scopes = listOf(LibrarySourceScope("all", "全部", emptyList())),
                    selectedKey = "all", onSourceChange = {}, scanning = false, onRescan = {}, onSettings = {},
                    selectedTab = active.value, layout = layout.value, allowDirectory = !filtered.value,
                    onLayoutChange = { layout.value = it }, sortOptions = listOf("名称"),
                    currentSort = "名称", sortLabel = { it }, onSort = {}
                )
            }
        }
        compose.onNodeWithContentDescription("切换到网格布局").performClick()
        compose.onNodeWithContentDescription("切换到列表布局").assertIsDisplayed()
        compose.runOnIdle { filtered.value = false }
        compose.onNodeWithContentDescription("切换到目录布局").performClick()
        compose.runOnIdle { active.value = HomeTab.Search }
        compose.onNodeWithContentDescription("切换到网格布局").performClick()
        compose.onNodeWithContentDescription("切换到列表布局").assertIsDisplayed()
    }

    @Test
    fun countsAndConfirmationFollowTheCurrentScope() {
        val state = mutableStateOf(LibraryUiState(error = "连接中断"))
        var retries = 0
        compose.setContent {
            HitomiManagerTheme(darkTheme = true) {
                Column {
                    ScanStatus(null, state.value.error, {}, {})
                    TaskToolbar(
                        state = state.value,
                        onFilterChange = { state.value = state.value.copy(taskFilter = it) },
                        onStart = {}, onRetryFailed = { retries++ },
                        onRetryRecoverable = {}
                    )
                }
            }
        }
        compose.onAllNodesWithText("连接中断").assertCountEquals(1)
        compose.onNodeWithText("重试失败").assertIsNotEnabled()
        compose.onNodeWithText("批量匹配").assertIsNotEnabled()
        compose.runOnIdle {
            state.value = LibraryUiState(matchTaskFilterCounts = mapOf(
                MatchTaskFilter.Unqueued to 42, MatchTaskFilter.Failed to 5
            ))
        }
        compose.onNodeWithText("未匹配(42)").assertIsDisplayed()
        compose.onNodeWithText("失败(5)").performClick()
        compose.runOnIdle { assertEquals(MatchTaskFilter.Failed, state.value.taskFilter) }
        compose.onNodeWithText("重试失败").assertIsEnabled().performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(0, retries) }
        compose.onNodeWithText("重试失败").performClick()
        compose.onNodeWithText("确认").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun networkDialogRespectsProtocolAndTimeoutValidation() {
        val draft = mutableStateOf(WebDavSourceForm(type = LibrarySourceType.Smb, baseUrl = "nas/share"))
        var saved: WebDavSourceForm? = null
        compose.setContent {
            HitomiManagerTheme(darkTheme = false) {
                NetworkSourceDialog(
                    form = draft.value, previous = null, failed = false, busy = false, message = null,
                    onChange = { draft.value = it }, onTest = {}, onSave = { saved = draft.value }, onDismiss = {}
                )
            }
        }
        compose.onNodeWithText("添加 SMB").assertIsDisplayed()
        compose.onNodeWithText("允许不受信任证书").assertDoesNotExist()
        compose.onNodeWithText("保存").assertIsEnabled()
        compose.runOnIdle { draft.value = draft.value.copy(connectTimeoutSecondsText = "4") }
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("测试连接").assertIsNotEnabled()
        compose.runOnIdle { draft.value = WebDavSourceForm(baseUrl = "example.test", readTimeoutSecondsText = "60") }
        compose.onNodeWithText("允许不受信任证书").performScrollTo().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals(true, saved?.allowInsecureTls) }
    }

    @Test
    fun searchAndIdAreExplicitAndOnlyOneBindingCanBeSubmitted() {
        val state = mutableStateOf(MatchUiState(
            book = BookItem(displayName = "Long local test archive 01.cbz", uriString = "book"),
            localPageCount = 12,
            query = "fixture0123",
            candidates = listOf(HitomiBookMeta("id", "Remote", null, null, null, null, 12))
        ))
        val actions = mutableListOf<String>()
        compose.setContent {
            HitomiManagerTheme(darkTheme = false) {
                MatchScreen(
                    state = state.value,
                    onRead = {}, onOpenSearchWebView = {},
                    onBack = {}, onToggleSearchDiagnosticRaw = {},
                    onQueryChange = { state.value = state.value.copy(query = it) },
                    onSearch = { actions += "search" }, onIdMatch = { actions += "id" },
                    onBind = { meta ->
                        actions += meta.id
                        state.value = state.value.copy(isBinding = true)
                    }
                )
            }
        }
        compose.runOnIdle { assertEquals(emptyList<String>(), actions) }
        compose.onNodeWithContentDescription("清除搜索").performClick()
        compose.onNodeWithContentDescription("打开网页").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("new title")
        compose.onNodeWithContentDescription("搜索").performScrollTo().performClick()
        compose.onNodeWithText("ID 匹配").performScrollTo().performClick()
        compose.onNodeWithText("页数一致", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("绑定").performScrollTo().performClick()
        compose.onNodeWithContentDescription("绑定").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(listOf("search", "id", "id"), actions) }
    }
}
