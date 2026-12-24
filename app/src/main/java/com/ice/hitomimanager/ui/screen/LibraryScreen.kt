package com.ice.hitomimanager.ui.screen

import androidx.compose.runtime.mutableLongStateOf
import com.ice.hitomimanager.data.model.MatchTaskStatus
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.LibraryUiState
import com.ice.hitomimanager.data.model.BookItem
import com.ice.hitomimanager.data.model.BookSortMode
import com.ice.hitomimanager.data.model.HomeTab
import com.ice.hitomimanager.data.model.LibraryFolderNode
import com.ice.hitomimanager.data.model.TagCountItem
import com.ice.hitomimanager.data.model.TagSortMode
import com.ice.hitomimanager.data.model.MatchTaskFilter
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.ice.hitomimanager.data.local.entity.MatchTaskEntity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.PrimaryScrollableTabRow
import com.ice.hitomimanager.data.model.LibraryLayoutMode
import com.ice.hitomimanager.data.model.TagFilterTab
import androidx.compose.material3.Tab
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class DirectoryRestoreRequest(
    val directoryKey: String,
    val position: DirectoryScrollPosition,
    val highlightFolderKey: String?,
    val minContentVersion: Long
)

private data class TagSearchResult(
    val totalCount: Int,
    val items: List<TagCountItem>
)

private const val HighlightHoldMillis = 1000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    books: LazyPagingItems<BookItem>,
    state: LibraryUiState,
    showTagNamespacePrefix: Boolean,
    distinguishGenderTags: Boolean = true,
    onHomeTabChange: (HomeTab) -> Unit,
    onSourceScopeChange: (String) -> Unit,
    onOpenDirectory: (LibraryFolderNode) -> Unit,
    onDirectoryUp: () -> Unit,
    onRescan: () -> Unit,
    onCancelScan: () -> Unit,
    onDismissError: () -> Unit,
    onOpenSettings: () -> Unit,
    onAddSource: () -> Unit,
    onToggleTag: (TagCountItem) -> Unit,
    onClearTagFilters: () -> Unit,
    onTagSortModeChange: (TagSortMode) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onMatchBook: (BookItem) -> Unit,
    onMatchTaskFilterChange: (MatchTaskFilter) -> Unit,
    onOpenMatchTask: (MatchTaskEntity) -> Unit,
    onToggleTaskSkip: (MatchTaskEntity) -> Unit,
    onSkipUnqueuedBook: (BookItem) -> Unit,
    onRetryMatchTask: (MatchTaskEntity) -> Unit,
    onRetryFailedMatchTasks: () -> Unit,
    showRematchButtonInLibrary: Boolean,
    showGridCoverPlayButton: Boolean,
    onRetryFailedExceptNoCandidates: () -> Unit,
    onStartBatchMatch: () -> Unit,
    libraryLayoutMode: LibraryLayoutMode,
    libraryGridColumns: Int,
    onLayoutModeChange: (LibraryLayoutMode) -> Unit,
    onBookSortModeChange: (BookSortMode) -> Unit,
    onTagFilterTabChange: (TagFilterTab) -> Unit,
    highlightedBookUri: String?,
    onHighlightedBookConsumed: () -> Unit,
    onReadBook: (BookItem) -> Unit,
    onBookVisible: (BookItem) -> Unit,
) {
    val scroll = rememberLibraryScrollStates()
    val focus = LocalFocusManager.current
    val scopeKey = state.selectedSourceScopeKey
    var filterQuery by rememberSaveable(scopeKey, state.tagFilterTab) { mutableStateOf("") }
    val directoryScrollPositions = rememberSaveable(scopeKey, saver = DirectoryHistory.Saver) { DirectoryHistory() }
    val currentDirectoryKey = directoryStateKey(state)
    var pendingDirectoryRestore by remember(scopeKey) { mutableStateOf<DirectoryRestoreRequest?>(null) }
    var highlightedDirectoryFolderKey by remember(scopeKey) { mutableStateOf<String?>(null) }
    var consumedDirectoryScrollToken by rememberSaveable { mutableLongStateOf(state.directoryScrollToken) }
    var consumedReselect by rememberSaveable { mutableLongStateOf(state.homeTabReselectTick) }
    val activeLayout = if (libraryLayoutMode == LibraryLayoutMode.Directory && state.hasLibraryFilters) {
        LibraryLayoutMode.List
    } else libraryLayoutMode

    fun openDirectoryWithPositionMemory(folder: LibraryFolderNode) {
        directoryScrollPositions.record(
            currentDirectoryKey,
            DirectoryScrollPosition(scroll.directory.firstVisibleItemIndex, scroll.directory.firstVisibleItemScrollOffset)
        )
        onOpenDirectory(folder)
    }

    fun navigateDirectoryUpWithPositionRestore() {
        val parentKey = parentDirectoryStateKey(state)
        if (parentKey != null) {
            pendingDirectoryRestore = DirectoryRestoreRequest(
                directoryKey = parentKey,
                position = directoryScrollPositions.take(parentKey),
                highlightFolderKey = currentDirectoryFolderKey(state),
                minContentVersion = state.directoryContentVersion
            )
        }
        onDirectoryUp()
    }

    BackHandler(
        enabled = state.homeTab == HomeTab.Library && activeLayout == LibraryLayoutMode.Directory &&
            canNavigateDirectoryUp(state),
        onBack = ::navigateDirectoryUpWithPositionRestore
    )

    LaunchedEffect(state.homeTabReselectTick) {
        if (state.homeTabReselectTick != consumedReselect) {
            consumedReselect = state.homeTabReselectTick
            scroll.resetTab(state.homeTab, activeLayout)
        }
    }

    var previousScope by rememberSaveable { mutableStateOf(scopeKey) }
    var previousSort by rememberSaveable { mutableStateOf(state.bookSortMode) }
    LaunchedEffect(scopeKey, state.bookSortMode) {
        if (previousScope != scopeKey || previousSort != state.bookSortMode) {
            scroll.resetLibrary()
            scroll.resetSearch()
            scroll.directory.requestScrollToItem(0)
            if (previousScope != scopeKey) {
                scroll.filters.requestScrollToItem(0)
                scroll.tasks.requestScrollToItem(0)
            }
            previousScope = scopeKey
            previousSort = state.bookSortMode
        }
    }

    LaunchedEffect(libraryLayoutMode, state.directoryScrollToken) {
        val token = state.directoryScrollToken
        if (token != consumedDirectoryScrollToken) {
            consumedDirectoryScrollToken = token
            scroll.directory.requestScrollToItem(0)
        }
    }

    LaunchedEffect(
        libraryLayoutMode,
        currentDirectoryKey,
        state.directoryContentVersion,
        pendingDirectoryRestore
    ) {
        val request = pendingDirectoryRestore
        if (
            libraryLayoutMode == LibraryLayoutMode.Directory &&
            request != null &&
            request.directoryKey == currentDirectoryKey &&
            state.directoryContentVersion > request.minContentVersion
        ) {
            scroll.directory.requestScrollToItem(
                index = request.position.index,
                scrollOffset = request.position.offset
            )
            highlightedDirectoryFolderKey = request.highlightFolderKey
            pendingDirectoryRestore = null
        }
    }

    LaunchedEffect(highlightedDirectoryFolderKey) {
        val highlightedKey = highlightedDirectoryFolderKey ?: return@LaunchedEffect
        delay(HighlightHoldMillis)
        if (highlightedDirectoryFolderKey == highlightedKey) {
            highlightedDirectoryFolderKey = null
        }
    }

    LaunchedEffect(highlightedBookUri) {
        if (highlightedBookUri == null) return@LaunchedEffect
        delay(HighlightHoldMillis)
        onHighlightedBookConsumed()
    }

    Scaffold(
        topBar = {
            Column {
                LibraryTopBar(
                    scopes = state.sourceScopes,
                    selectedKey = scopeKey,
                    onSourceChange = onSourceScopeChange,
                    scanning = state.isScanning,
                    onRescan = onRescan,
                    onSettings = onOpenSettings,
                    selectedTab = state.homeTab,
                    layout = activeLayout,
                    allowDirectory = !state.hasLibraryFilters,
                    onLayoutChange = onLayoutModeChange,
                    sortOptions = BookSortMode.entries,
                    currentSort = state.bookSortMode,
                    sortLabel = ::bookSortModeLabel,
                    onSort = onBookSortModeChange
                )
                ScanStatus(state.scanProgress, state.error, onCancelScan, onDismissError)
            }
        },
        bottomBar = {
            AppBottomBar(state.homeTab) { target ->
                focus.clearFocus()
                onHomeTabChange(target)
            }
        }
    ) { paddingValues ->
        if (state.librarySources.isEmpty()) {
            EmptyLibrary(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                onOpenSettings = onAddSource
            )
            return@Scaffold
        }

        when (state.homeTab) {
            HomeTab.Library -> {
                LibraryContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    state = state,
                    books = books,
                    showTagNamespacePrefix = showTagNamespacePrefix,
                    showRematchButtonInLibrary = showRematchButtonInLibrary,
                    showGridCoverPlayButton = showGridCoverPlayButton,
                    libraryLayoutMode = activeLayout,
                    libraryGridColumns = libraryGridColumns,
                    listState = scroll.library,
                    directoryListState = scroll.directory,
                    gridState = scroll.grid,
                    onClearTagFilters = {
                        scroll.resetLibrary()
                        scroll.resetSearch()
                        onClearTagFilters()
                    },
                    onClearSearch = { scroll.resetSearch(); scroll.resetLibrary(); onClearSearch() },
                    onOpenBook = onOpenBook,
                    onReadBook = onReadBook,
                    onBookVisible = onBookVisible,
                    onMatchBook = onMatchBook,
                    onOpenDirectory = ::openDirectoryWithPositionMemory,
                    onDirectoryUp = ::navigateDirectoryUpWithPositionRestore,
                    highlightedDirectoryFolderKey = highlightedDirectoryFolderKey,
                    highlightedBookUri = highlightedBookUri
                )
            }

            HomeTab.Tags -> {
                TagFilterContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    state = state,
                    showTagNamespacePrefix = showTagNamespacePrefix,
                    distinguishGenderTags = distinguishGenderTags,
                    listState = scroll.filters,
                    query = filterQuery,
                    onQueryChange = { filterQuery = it },
                    onToggleTag = {
                        scroll.resetLibrary()
                        scroll.resetSearch()
                        onToggleTag(it)
                    },
                    onClearTagFilters = {
                        scroll.resetLibrary()
                        scroll.resetSearch()
                        onClearTagFilters()
                    },
                    onTagSortModeChange = onTagSortModeChange,
                    onTagFilterTabChange = onTagFilterTabChange
                )
            }

            HomeTab.Search -> {
                SearchContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    state = state,
                    books = books,
                    showRematchButtonInLibrary = showRematchButtonInLibrary,
                    showGridCoverPlayButton = showGridCoverPlayButton,
                    libraryLayoutMode = libraryLayoutMode,
                    libraryGridColumns = libraryGridColumns,
                    listState = scroll.search,
                    gridState = scroll.searchGrid,
                    onSearchQueryChange = { scroll.resetSearch(); scroll.resetLibrary(); onSearchQueryChange(it) },
                    onClearSearch = { scroll.resetSearch(); scroll.resetLibrary(); onClearSearch() },
                    onOpenBook = onOpenBook,
                    onReadBook = onReadBook,
                    onBookVisible = onBookVisible,
                    onMatchBook = onMatchBook,
                    highlightedBookUri = highlightedBookUri
                )
            }

            HomeTab.Tasks -> {
                MatchTaskContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    state = state,
                    listState = scroll.tasks,
                    onFilterChange = { filter ->
                        scroll.tasks.requestScrollToItem(0)
                        onMatchTaskFilterChange(filter)
                    },
                    onOpenTask = onOpenMatchTask,
                    onOpenUnqueuedBook = onMatchBook,
                    onBookVisible = onBookVisible,
                    onToggleTaskSkip = onToggleTaskSkip,
                    onSkipUnqueuedBook = onSkipUnqueuedBook,
                    onRetryTask = onRetryMatchTask,
                    onRetryFailedTasks = onRetryFailedMatchTasks,
                    onRetryFailedExceptNoCandidates = onRetryFailedExceptNoCandidates,
                    onStartBatchMatch = onStartBatchMatch
                )
            }
        }
    }
}

@Composable
private fun ResultCountText(
    text: String
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

@Composable
private fun LibraryContent(
    modifier: Modifier,
    state: LibraryUiState,
    books: LazyPagingItems<BookItem>,
    showTagNamespacePrefix: Boolean,
    showRematchButtonInLibrary: Boolean,
    showGridCoverPlayButton: Boolean,
    libraryLayoutMode: LibraryLayoutMode,
    libraryGridColumns: Int,
    listState: LazyListState,
    directoryListState: LazyListState,
    gridState: LazyGridState,
    onClearTagFilters: () -> Unit,
    onClearSearch: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onReadBook: (BookItem) -> Unit,
    onBookVisible: (BookItem) -> Unit,
    onMatchBook: (BookItem) -> Unit,
    onOpenDirectory: (LibraryFolderNode) -> Unit,
    onDirectoryUp: () -> Unit,
    highlightedDirectoryFolderKey: String?,
    highlightedBookUri: String?
) {
    Column(
        modifier = modifier
    ) {
        if (state.selectedTagKeys.isNotEmpty()) {
            ActiveFilterBanner(
                text = "已选择 ${state.selectedTagKeys.size} 个标签",
                onClear = onClearTagFilters
            )
        }

        if (state.searchQuery.isNotBlank()) {
            ActiveFilterBanner(
                text = "搜索：${state.searchQuery}",
                onClear = onClearSearch
            )
        }

        if (libraryLayoutMode == LibraryLayoutMode.Directory) {
            DirectoryContent(
                state = state,
                listState = directoryListState,
                showRematchButtonInLibrary = showRematchButtonInLibrary,
                onBookVisible = onBookVisible,
                onOpenDirectory = onOpenDirectory,
                onDirectoryUp = onDirectoryUp,
                highlightedFolderKey = highlightedDirectoryFolderKey,
                highlightedBookUri = highlightedBookUri,
                onOpenBook = onOpenBook,
                onMatchBook = onMatchBook
            )
        } else {
            if (state.isScanning && books.itemCount == 0) return@Column
            ResultCountText("共 ${state.bookCount} 本")
            PagedBookShelfContent(
                pagingBooks = books,
                layoutMode = libraryLayoutMode,
                gridColumns = libraryGridColumns,
                listState = listState,
                gridState = gridState,
                showRematchButtonInLibrary = showRematchButtonInLibrary,
                showGridCoverPlayButton = showGridCoverPlayButton,
                highlightedBookUri = highlightedBookUri,
                onOpenBook = onOpenBook,
                onReadBook = onReadBook,
                onBookVisible = onBookVisible,
                onMatchBook = onMatchBook
            )
        }
    }
}

@Composable
private fun DirectoryContent(
    state: LibraryUiState,
    listState: LazyListState,
    showRematchButtonInLibrary: Boolean,
    onBookVisible: (BookItem) -> Unit,
    onOpenDirectory: (LibraryFolderNode) -> Unit,
    onDirectoryUp: () -> Unit,
    highlightedFolderKey: String?,
    highlightedBookUri: String?,
    onOpenBook: (BookItem) -> Unit,
    onMatchBook: (BookItem) -> Unit
) {
    val books = state.directoryBooks

    Column(modifier = Modifier.fillMaxSize()) {
        DirectoryHeading(state, canNavigateDirectoryUp(state), onDirectoryUp)
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(state.directoryFolders, key = ::folderItemKey) { folder ->
                DirectoryRow(
                    folder,
                    animatedHighlightColor(highlightedFolderKey == folderItemKey(folder)),
                    onOpenDirectory
                )
            }
            items(
                items = books,
                key = { book -> book.uriString }
            ) { book ->
                LaunchedEffect(book.uriString, book.coverFilePath) { onBookVisible(book) }
                BookListItem(
                    book = book,
                    showRematchButtonInLibrary = showRematchButtonInLibrary,
                    highlighted = highlightedBookUri == book.uriString,
                    onClick = { onOpenBook(book) },
                    onMatchClick = { onMatchBook(book) }
                )
            }

            if (!state.isScanning && state.directoryFolders.isEmpty() && books.isEmpty()) {
                item {
                    TaskEmptyText("当前目录没有作品")
                }
            }
        }
    }
}

private fun directoryStateKey(state: LibraryUiState): String {
    return directoryStateKey(
        selectedSourceScopeKey = state.selectedSourceScopeKey,
        sourceId = state.currentDirectorySourceId,
        path = state.currentDirectoryPath
    )
}

private fun directoryStateKey(
    selectedSourceScopeKey: String,
    sourceId: String?,
    path: String
): String {
    return "$selectedSourceScopeKey:${sourceId.orEmpty()}:$path"
}

private fun parentDirectoryStateKey(state: LibraryUiState): String? {
    val sourceId = state.currentDirectorySourceId ?: return null
    val path = state.currentDirectoryPath
    return if (path.isBlank()) {
        val selectedScope = state.sourceScopes.firstOrNull {
            it.key == state.selectedSourceScopeKey
        }
        if (selectedScope?.sourceIds?.singleOrNull() == sourceId) {
            null
        } else {
            directoryStateKey(
                selectedSourceScopeKey = state.selectedSourceScopeKey,
                sourceId = null,
                path = ""
            )
        }
    } else {
        directoryStateKey(
            selectedSourceScopeKey = state.selectedSourceScopeKey,
            sourceId = sourceId,
            path = path.substringBeforeLast('/', missingDelimiterValue = "")
        )
    }
}

private fun currentDirectoryFolderKey(state: LibraryUiState): String? {
    val sourceId = state.currentDirectorySourceId ?: return null
    return "folder:$sourceId:${state.currentDirectoryPath}"
}

private fun folderItemKey(folder: LibraryFolderNode): String {
    return "folder:${folder.sourceId}:${folder.path}"
}

private fun canNavigateDirectoryUp(state: LibraryUiState): Boolean =
    parentDirectoryStateKey(state) != null

@Composable
private fun SearchContent(
    modifier: Modifier,
    state: LibraryUiState,
    books: LazyPagingItems<BookItem>,
    showRematchButtonInLibrary: Boolean,
    showGridCoverPlayButton: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onReadBook: (BookItem) -> Unit,
    onBookVisible: (BookItem) -> Unit,
    onMatchBook: (BookItem) -> Unit,
    libraryLayoutMode: LibraryLayoutMode,
    libraryGridColumns: Int,
    highlightedBookUri: String?
) {
    Column(
        modifier = modifier
    ) {
        LibrarySearchField(state.searchQuery, "搜索标题、文件名或 Gallery ID", onSearchQueryChange, onClearSearch)

        if (state.isScanning && books.itemCount == 0) {
            return@Column
        }
        ResultCountText("共 ${state.bookCount} 本")

        PagedBookShelfContent(
            pagingBooks = books,
            layoutMode = libraryLayoutMode,
            gridColumns = libraryGridColumns,
            listState = listState,
            gridState = gridState,
            showRematchButtonInLibrary = showRematchButtonInLibrary,
            showGridCoverPlayButton = showGridCoverPlayButton,
            highlightedBookUri = highlightedBookUri,
            onOpenBook = onOpenBook,
            onReadBook = onReadBook,
            onBookVisible = onBookVisible,
            onMatchBook = onMatchBook
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TagFilterContent(
    modifier: Modifier,
    state: LibraryUiState,
    showTagNamespacePrefix: Boolean,
    distinguishGenderTags: Boolean,
    listState: LazyListState,
    query: String,
    onQueryChange: (String) -> Unit,
    onToggleTag: (TagCountItem) -> Unit,
    onClearTagFilters: () -> Unit,
    onTagSortModeChange: (TagSortMode) -> Unit,
    onTagFilterTabChange: (TagFilterTab) -> Unit
) {
    val tagSearchResult by produceState<TagSearchResult?>(
        initialValue = null,
        state.tagItems,
        state.tagFilterTab,
        query,
        showTagNamespacePrefix,
        distinguishGenderTags
    ) {
        value = null
        val search = query.trim().lowercase()
        if (search.isNotEmpty()) {
            delay(TagSearchDebounceMillis)
        }

        value = withContext(Dispatchers.Default) {
            val tabTags = state.tagItems.filter { tag ->
                tagBelongsToFilterTab(
                    namespace = tag.namespace,
                    tab = state.tagFilterTab
                )
            }
            val matchingTags = if (search.isEmpty()) {
                tabTags
            } else {
                tabTags.filter { tag ->
                    tag.name.contains(search, ignoreCase = true) ||
                            tag.translatedName?.contains(search, ignoreCase = true) == true ||
                            formatTagLabel(
                                tag = tag,
                                showNamespace = showTagNamespacePrefix,
                                distinguishGenderTags = distinguishGenderTags
                            ).contains(search, ignoreCase = true)
                }
            }

            TagSearchResult(
                totalCount = tabTags.size,
                items = matchingTags
            )
        }
    }
    Column(modifier = modifier) {
        PrimaryScrollableTabRow(selectedTabIndex = state.tagFilterTab.ordinal, edgePadding = 8.dp) {
            TagFilterTab.entries.forEach { tab ->
                Tab(
                    selected = state.tagFilterTab == tab,
                    onClick = {
                        listState.requestScrollToItem(0)
                        onTagFilterTabChange(tab)
                    },
                    text = { Text(tagFilterTabLabel(tab), maxLines = 1, softWrap = false) }
                )
            }
        }
        FilterResults(
            title = tagFilterTabLabel(state.tagFilterTab),
            query = query,
            onQueryChange = onQueryChange,
            byCount = state.tagSortMode == TagSortMode.CountDesc,
            onSort = { onTagSortModeChange(if (it) TagSortMode.CountDesc else TagSortMode.NameAsc) },
            listState = listState,
            items = tagSearchResult?.items,
            total = tagSearchResult?.totalCount ?: 0,
            selectedCount = state.selectedTagKeys.size,
            onClear = onClearTagFilters,
            label = { "${formatTagLabel(it, showTagNamespacePrefix, distinguishGenderTags)} (${it.bookCount})" },
            selected = { it.tagKey in state.selectedTagKeys },
            toggle = onToggleTag
        )
    }
}

@Composable
private fun BookListItem(
    book: BookItem,
    showRematchButtonInLibrary: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
    onMatchClick: () -> Unit
) {
    MediaListRow(
        path = book.coverFilePath,
        title = book.title ?: book.displayName,
        info = remember(book) { bookInfo(book) },
        onClick = onClick,
        highlighted = highlighted,
        actions = if (book.sourceGalleryId == null || showRematchButtonInLibrary) {
            { MatchAction(book.sourceGalleryId != null, onMatchClick) }
        } else null
    )
}

private fun tagFilterTabLabel(
    tab: TagFilterTab
): String {
    return when (tab) {
        TagFilterTab.Tag -> "标签"
        TagFilterTab.Artist -> "作者"
        TagFilterTab.Group -> "社团"
        TagFilterTab.Series -> "系列"
        TagFilterTab.Character -> "角色"
        TagFilterTab.Language -> "语言"
        TagFilterTab.Type -> "类型"
    }
}

private fun tagBelongsToFilterTab(
    namespace: String,
    tab: TagFilterTab
): Boolean {
    return when (tab) {
        TagFilterTab.Artist -> namespace == "artist"
        TagFilterTab.Group -> namespace == "group"
        TagFilterTab.Series -> namespace == "series"
        TagFilterTab.Character -> namespace == "character"
        TagFilterTab.Language -> namespace == "language"
        TagFilterTab.Type -> namespace == "type"

        TagFilterTab.Tag -> namespace !in setOf(
            "artist",
            "group",
            "series",
            "character",
            "language",
            "type"
        )
    }
}

@Composable
private fun MatchTaskContent(
    modifier: Modifier,
    state: LibraryUiState,
    listState: LazyListState,
    onFilterChange: (MatchTaskFilter) -> Unit,
    onOpenTask: (MatchTaskEntity) -> Unit,
    onOpenUnqueuedBook: (BookItem) -> Unit,
    onBookVisible: (BookItem) -> Unit,
    onToggleTaskSkip: (MatchTaskEntity) -> Unit,
    onSkipUnqueuedBook: (BookItem) -> Unit,
    onRetryTask: (MatchTaskEntity) -> Unit,
    onRetryFailedTasks: () -> Unit,
    onRetryFailedExceptNoCandidates: () -> Unit,
    onStartBatchMatch: () -> Unit
) {
    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item(key = "taskToolbar") {
            TaskToolbar(
                state = state,
                onFilterChange = onFilterChange,
                onStart = onStartBatchMatch,
                onRetryFailed = onRetryFailedTasks,
                onRetryRecoverable = onRetryFailedExceptNoCandidates
            )
        }
        if (state.taskFilter == MatchTaskFilter.Unqueued) {
            val unqueued = state.unqueuedUnmatchedBooks
            if (unqueued.isEmpty()) item { TaskEmptyText("暂无未匹配作品") }
            items(unqueued, key = { it.uriString }) { media ->
                LaunchedEffect(media.uriString, media.coverFilePath) { onBookVisible(media) }
                MediaListRow(
                    path = media.coverFilePath,
                    title = media.displayName,
                    info = bookInfo(media),
                    compactPreview = true,
                    onClick = { onOpenUnqueuedBook(media) },
                    actions = {
                        TaskActions(
                            onMatch = { onOpenUnqueuedBook(media) },
                            onSkip = { onSkipUnqueuedBook(media) },
                            enabled = !state.isBatchMatching
                        )
                    }
                )
            }
            return@LazyColumn
        }
        if (state.matchTasks.isEmpty()) item { TaskEmptyText("暂无匹配任务") }
        items(state.matchTasks, key = { it.id }) { task ->
            val failed = task.status == MatchTaskStatus.Failed
            val skipped = task.status == MatchTaskStatus.Skipped
            val info = remember(task.status, task.localPageCount, task.candidateCount) {
                listOfNotNull(
                    matchTaskStatusLabel(task.status),
                    task.localPageCount?.let { "$it 页" },
                    "候选 ${task.candidateCount}"
                ).joinToString(" · ")
            }
            MediaListRow(
                path = task.coverFilePath,
                title = task.displayName,
                info = info,
                compactPreview = true,
                onClick = { onOpenTask(task) },
                details = {
                    val detail = task.errorMessage?.takeIf { it.isNotBlank() }
                        ?: task.matchedGalleryId?.let { "ID：$it" }
                        ?: task.query
                    if (detail.isNotBlank() && detail != task.displayName) {
                        Text(
                            detail, maxLines = if (failed) 2 else 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = if (failed || skipped) {
                    {
                        TaskActions(
                            onRetry = if (failed) ({ onRetryTask(task) }) else null,
                            onSkip = if (failed) ({ onToggleTaskSkip(task) }) else null,
                            onCancelSkip = if (skipped) ({ onToggleTaskSkip(task) }) else null,
                            enabled = !state.isBatchMatching
                        )
                    }
                } else null
            )
        }
    }
}

private fun bookSortModeLabel(
    mode: BookSortMode
): String {
    return when (mode) {
        BookSortMode.NameAsc -> "名称 A-Z"
        BookSortMode.NameDesc -> "名称 Z-A"
        BookSortMode.FileTimeDesc -> "修改时间 新到旧"
        BookSortMode.FileTimeAsc -> "修改时间 旧到新"
        BookSortMode.PageCountDesc -> "页数 多到少"
        BookSortMode.PageCountAsc -> "页数 少到多"
    }
}

@Composable
private fun PagedBookShelfContent(
    pagingBooks: LazyPagingItems<BookItem>,
    layoutMode: LibraryLayoutMode,
    gridColumns: Int,
    listState: LazyListState,
    gridState: LazyGridState,
    showRematchButtonInLibrary: Boolean,
    showGridCoverPlayButton: Boolean,
    highlightedBookUri: String?,
    onOpenBook: (BookItem) -> Unit,
    onReadBook: (BookItem) -> Unit,
    onBookVisible: (BookItem) -> Unit,
    onMatchBook: (BookItem) -> Unit
) {
    PagedResults(pagingBooks, "没有符合条件的作品") {
        if (layoutMode == LibraryLayoutMode.Grid) {
            PagedBookGrid(
                books = pagingBooks,
                gridState = gridState,
                gridColumns = gridColumns,
                highlightedBookUri = highlightedBookUri,
                showGridCoverPlayButton = showGridCoverPlayButton,
                onOpenBook = onOpenBook,
                onReadBook = onReadBook,
                onBookVisible = onBookVisible
            )
        } else {
            PagedBookList(
                books = pagingBooks,
                listState = listState,
                showRematchButtonInLibrary = showRematchButtonInLibrary,
                highlightedBookUri = highlightedBookUri,
                onOpenBook = onOpenBook,
                onMatchBook = onMatchBook,
                onBookVisible = onBookVisible
            )
        }
    }
}

@Composable
private fun PagedBookList(
    books: LazyPagingItems<BookItem>,
    listState: LazyListState,
    showRematchButtonInLibrary: Boolean,
    highlightedBookUri: String?,
    onOpenBook: (BookItem) -> Unit,
    onMatchBook: (BookItem) -> Unit,
    onBookVisible: (BookItem) -> Unit
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(
            count = books.itemCount,
            key = books.itemKey { it.uriString }
        ) { index ->
            val book = books[index] ?: return@items
            LaunchedEffect(book.uriString, book.coverFilePath) {
                onBookVisible(book)
            }
            BookListItem(
                book = book,
                showRematchButtonInLibrary = showRematchButtonInLibrary,
                highlighted = highlightedBookUri == book.uriString,
                onClick = { onOpenBook(book) },
                onMatchClick = { onMatchBook(book) }
            )
        }
    }
}

@Composable
private fun PagedBookGrid(
    books: LazyPagingItems<BookItem>,
    gridState: LazyGridState,
    gridColumns: Int,
    highlightedBookUri: String?,
    showGridCoverPlayButton: Boolean,
    onOpenBook: (BookItem) -> Unit,
    onReadBook: (BookItem) -> Unit,
    onBookVisible: (BookItem) -> Unit
) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(gridColumns.coerceIn(2, 6)),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 8.dp,
            top = 8.dp,
            end = 8.dp,
            bottom = 24.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(
            count = books.itemCount,
            key = books.itemKey { it.uriString }
        ) { index ->
            val book = books[index] ?: return@items
            LaunchedEffect(book.uriString, book.coverFilePath) {
                onBookVisible(book)
            }
            GridBookCoverItem(
                book = book,
                highlighted = highlightedBookUri == book.uriString,
                showPlayButton = showGridCoverPlayButton,
                onClick = { onOpenBook(book) },
                onPlayClick = { onReadBook(book) }
            )
        }
    }
}

@Composable
private fun GridBookCoverItem(
    book: BookItem,
    highlighted: Boolean,
    showPlayButton: Boolean,
    onClick: () -> Unit,
    onPlayClick: () -> Unit
) {
    val overlayColor = animatedHighlightColor(highlighted, overlay = true)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.7f)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
    ) {
        MediaCover(book.coverFilePath, book.title ?: book.displayName, Modifier.fillMaxSize(), grid = true)

        Box(
            modifier = Modifier
                .matchParentSize()
                .background(overlayColor)
        )

        if (showPlayButton) CoverShortcut(onPlayClick)
    }
}

private const val TagSearchDebounceMillis = 150L
