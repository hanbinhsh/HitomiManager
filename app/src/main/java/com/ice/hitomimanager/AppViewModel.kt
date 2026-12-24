package com.ice.hitomimanager

import androidx.core.content.edit
import kotlinx.coroutines.flow.catch
import com.ice.hitomimanager.domain.scanner.ScanProgress
import com.ice.hitomimanager.data.model.AWAITING_RESCAN
import com.ice.hitomimanager.data.model.toNetworkForm
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.ice.hitomimanager.data.model.LibrarySource
import kotlinx.coroutines.flow.flowOn
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.ice.hitomimanager.data.local.entity.MatchCandidateEntity
import com.ice.hitomimanager.data.local.entity.MatchTaskEntity
import com.ice.hitomimanager.data.model.BookItem
import com.ice.hitomimanager.data.model.BookSortMode
import com.ice.hitomimanager.domain.scanner.LibraryScanCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.ice.hitomimanager.data.repository.LibraryRepository
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import com.ice.hitomimanager.data.model.HitomiBookMeta
import com.ice.hitomimanager.data.repository.HitomiMetadataRepository
import com.ice.hitomimanager.data.local.entity.TagEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ice.hitomimanager.data.model.HomeTab
import com.ice.hitomimanager.data.model.HitomiSearchMetaResult
import com.ice.hitomimanager.data.model.MatchTaskFilter
import com.ice.hitomimanager.data.model.MatchTaskStatus
import com.ice.hitomimanager.data.model.TagCountItem
import com.ice.hitomimanager.data.model.TagSortMode
import com.ice.hitomimanager.data.model.LibraryLayoutMode
import com.ice.hitomimanager.data.model.LibraryFolderNode
import com.ice.hitomimanager.data.model.RemoteArchiveReadMode
import com.ice.hitomimanager.data.model.RemoteArchiveSettings
import com.ice.hitomimanager.data.model.RemoteCachePolicy
import com.ice.hitomimanager.data.model.WebDavSourceForm
import com.ice.hitomimanager.data.model.TagFilterTab
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi

class AppViewModel(
    application: Application
) : AndroidViewModel(application) {
    private val app = application
    private val scanCoordinator = LibraryScanCoordinator(viewModelScope)

    private val hitomiRepository = HitomiMetadataRepository(app)

    private val _matchState = MutableStateFlow(MatchUiState())

    private val _bookDetailState = MutableStateFlow(BookDetailUiState())
    val bookDetailState: StateFlow<BookDetailUiState> = _bookDetailState.asStateFlow()

    private var libraryObserveJob: Job? = null
    private var sourceObserveJob: Job? = null
    private var directoryObserveJob: Job? = null
    private var shouldScrollDirectoryToTop: Boolean = false
    private var tagObserveJob: Job? = null

    private var taskObserveJob: Job? = null
    private var taskCountObserveJob: Job? = null
    private val coverRepairs = mutableMapOf<String, Job>()
    private val coverSlots = Semaphore(2)
    private var bookDetailJob: Job? = null

    val matchState: StateFlow<MatchUiState> = _matchState.asStateFlow()

    private val _hitomiWebViewState = MutableStateFlow(HitomiWebViewUiState())
    val hitomiWebViewState: StateFlow<HitomiWebViewUiState> =
        _hitomiWebViewState.asStateFlow()

    private val prefs = app.getSharedPreferences(
        "hitomi_manager_prefs",
        Context.MODE_PRIVATE
    )

    private val libraryRepository = LibraryRepository(app)
    private val initialSelectedSourceScopeKey = prefs.getString(
        KEY_SELECTED_SOURCE_SCOPE,
        ALL_SOURCES_KEY
    ) ?: ALL_SOURCES_KEY

    private val _libraryState = MutableStateFlow(
        LibraryUiState(
            selectedSourceScopeKey = initialSelectedSourceScopeKey,
            bookSortMode = readBookSortMode()
        )
    )
    val libraryState: StateFlow<LibraryUiState> = _libraryState.asStateFlow()

    private var databaseGeneration = 0L
    private val bookPagingQuery = MutableStateFlow(
        BookPagingQuery(sortMode = readBookSortMode())
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val libraryBooks = bookPagingQuery.flatMapLatest { query ->
        if (!query.enabled) {
            flowOf(PagingData.empty())
        } else {
            libraryRepository.pagedBooksForSourceIds(
                sourceIds = query.sourceIds,
                tagKeys = query.tagKeys,
                query = query.searchQuery,
                sortMode = query.sortMode
            )
        }
    }.cachedIn(viewModelScope)

    private val reader = ReaderCoordinator(viewModelScope, libraryRepository)
    val readerState = reader.state

    private var matchTaskDetailJob: Job? = null
    private var matchTaskCandidateJob: Job? = null

    private val _matchTaskDetailState = MutableStateFlow(MatchTaskDetailUiState())
    val matchTaskDetailState: StateFlow<MatchTaskDetailUiState> =
        _matchTaskDetailState.asStateFlow()

    private val _settingsState = MutableStateFlow(
        SettingsUiState(
            themeMode = ThemeMode.entries.firstOrNull { it.name == prefs.getString(KEY_THEME, null) }
                ?: ThemeMode.System,
            showTagNamespacePrefix = prefs.getBoolean(KEY_SHOW_TAG_NAMESPACE_PREFIX, true),
            distinguishGenderTags = prefs.getBoolean(KEY_DISTINGUISH_GENDER_TAGS, true),
            removeUnderscoreInMatchTitle = prefs.getBoolean(KEY_REMOVE_UNDERSCORE_IN_MATCH_TITLE, true),
            removeTrailingNumberSuffixInMatchTitle = prefs.getBoolean(KEY_REMOVE_TRAILING_NUMBER_SUFFIX_IN_MATCH_TITLE, true),
            autoMatchExactTitle = prefs.getBoolean(KEY_AUTO_MATCH_EXACT_TITLE, true),
            autoMatchSingleResult = prefs.getBoolean(KEY_AUTO_MATCH_SINGLE_RESULT, false),
            autoMatchUniqueSamePage = prefs.getBoolean(KEY_AUTO_MATCH_UNIQUE_SAME_PAGE, true),
            autoMatchSamePageFirst = prefs.getBoolean(KEY_AUTO_MATCH_SAME_PAGE_FIRST, true),
            autoOpenNextReviewTask = prefs.getBoolean(KEY_AUTO_OPEN_NEXT_REVIEW_TASK, true),
            showRematchButtonInLibrary = prefs.getBoolean(KEY_SHOW_REMATCH_BUTTON_IN_LIBRARY, true),
            openBookDirectlyInReader = prefs.getBoolean(KEY_OPEN_BOOK_DIRECTLY_IN_READER, false),
            showGridCoverPlayButton = prefs.getBoolean(KEY_SHOW_GRID_COVER_PLAY_BUTTON, false),
            filteredMatchLanguagesText = prefs.getString(KEY_FILTERED_MATCH_LANGUAGES, null).orEmpty(),
            filteredMatchLanguages = parseFilteredMatchLanguages(
                prefs.getString(KEY_FILTERED_MATCH_LANGUAGES, null).orEmpty()
            ),
            matchSearchTimeoutSeconds = prefs.getInt(
                KEY_MATCH_SEARCH_TIMEOUT_SECONDS,
                DEFAULT_MATCH_SEARCH_TIMEOUT_SECONDS
            ).coerceIn(
                MIN_MATCH_SEARCH_TIMEOUT_SECONDS,
                MAX_MATCH_SEARCH_TIMEOUT_SECONDS
            ),
            batchMatchThreads = prefs.getInt(
                KEY_BATCH_MATCH_THREADS,
                DEFAULT_BATCH_MATCH_THREADS
            ).coerceIn(
                MIN_BATCH_MATCH_THREADS,
                MAX_BATCH_MATCH_THREADS
            ),
            libraryLayoutMode = runCatching {
                LibraryLayoutMode.valueOf(
                    prefs.getString(KEY_LIBRARY_LAYOUT_MODE, LibraryLayoutMode.List.name)
                        ?: LibraryLayoutMode.List.name
                )
            }.getOrDefault(LibraryLayoutMode.List),

            libraryGridColumns = prefs.getInt(KEY_LIBRARY_GRID_COLUMNS, 3).coerceIn(2, 6),
            remoteArchiveReadMode = readRemoteArchiveReadMode(),
            remoteCachePolicy = readRemoteCachePolicy(),
            remoteCacheLimitMb = prefs.getInt(KEY_REMOTE_CACHE_LIMIT_MB, 2048).coerceIn(128, 32768),
            remoteRangeBlockSizeKb = prefs.getInt(KEY_REMOTE_RANGE_BLOCK_SIZE_KB, 512).coerceIn(64, 4096),
            allowBatchRemoteFullDownload = prefs.getBoolean(KEY_ALLOW_BATCH_REMOTE_FULL_DOWNLOAD, false),
        )
    )

    val settingsState: StateFlow<SettingsUiState> = _settingsState.asStateFlow()

    init {
        _settingsState.update { it.copy(databaseBusy = true) }
        viewModelScope.launch {
            try {
                prefs.getString(KEY_FOLDER_URI, null)?.let { uri ->
                    libraryRepository.ensureLegacyLocalSource(uri)
                    prefs.edit { remove(KEY_FOLDER_URI) }
                }
                if (!prefs.getBoolean(KEY_LOCAL_ARCHIVE_AVAILABILITY_CHECK_V3, false)) {
                    libraryRepository.validateCachedBookAvailability()
                    prefs.edit { putBoolean(KEY_LOCAL_ARCHIVE_AVAILABILITY_CHECK_V3, true) }
                }
                resumeDatabase()
                refreshRemoteCacheUsage()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportStartupDataError(error)
            } finally {
                _settingsState.update { it.copy(databaseBusy = false) }
            }
        }
    }

    private suspend fun resumeDatabase() {
        // Finish recovery before new tasks can be queued on this database.
        libraryRepository.markInterruptedMatchTasksAsFailed()
        observeSources()
    }

    private fun reportStartupDataError(error: Throwable) {
        val message = error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName
        val readable = if (
            message.contains("migration", ignoreCase = true) ||
            message.contains("Room cannot verify", ignoreCase = true)
        ) {
            "数据库版本不匹配，请确认已安装最新版本：$message"
        } else {
            "数据库打开失败：$message"
        }
        _libraryState.update { it.copy(scanProgress = null, error = readable) }
        _settingsState.update { it.copy(error = readable) }
    }

    private fun observeSources() {
        sourceObserveJob?.cancel()
        sourceObserveJob = viewModelScope.launch {
            libraryRepository.observeSources()
                .catch { error -> reportStartupDataError(error) }
                .collectLatest { sources ->
                    val previous = _libraryState.value
                    _libraryState.update { it.withSources(sources) }
                    val updated = _libraryState.value
                    val selectedKey = updated.selectedSourceScopeKey
                    if (previous.selectedSourceScopeKey != selectedKey) {
                        prefs.edit { putString(KEY_SELECTED_SOURCE_SCOPE, selectedKey) }
                        shouldScrollDirectoryToTop = true
                    }
                    _settingsState.update { it.copy(librarySources = updated.librarySources) }
                    refreshSourceObservers()
                }
        }
    }

    private fun observeMatchTasks() {
        taskObserveJob?.cancel()

        val sourceIds = currentSourceIds()

        if (_libraryState.value.librarySources.isEmpty()) {
            _libraryState.update {
                it.copy(
                    matchTasks = emptyList(),
                    unqueuedUnmatchedBooks = emptyList()
                )
            }
            return
        }

        val filter = _libraryState.value.taskFilter

        taskObserveJob = viewModelScope.launch {
            if (filter == MatchTaskFilter.Unqueued) {
                libraryRepository.observeUnqueuedUnmatchedBooksForSourceIds(sourceIds)
                    .collectLatest { books ->
                        _libraryState.update {
                            it.copy(
                                matchTasks = emptyList(),
                                unqueuedUnmatchedBooks = books
                            )
                        }
                    }
            } else {
                val statuses = statusesForFilter(filter)

                libraryRepository.observeMatchTasksByStatusesForSourceIds(
                    sourceIds = sourceIds,
                    statuses = statuses
                ).collectLatest { tasks ->
                    _libraryState.update {
                        it.copy(
                            matchTasks = tasks,
                            unqueuedUnmatchedBooks = emptyList()
                        )
                    }
                }
            }
        }
    }

    private fun observeMatchTaskFilterCounts() {
        taskCountObserveJob?.cancel()

        val sourceIds = currentSourceIds()

        if (_libraryState.value.librarySources.isEmpty()) {
            _libraryState.update {
                it.copy(matchTaskFilterCounts = emptyMap())
            }
            return
        }

        taskCountObserveJob = viewModelScope.launch {
            libraryRepository.observeMatchTaskFilterCountsForSourceIds(sourceIds)
                .collectLatest { counts ->
                    _libraryState.update {
                        it.copy(matchTaskFilterCounts = counts)
                    }
                }
        }
    }

    fun setTagFilterTab(tab: TagFilterTab) {
        _libraryState.update {
            it.copy(tagFilterTab = tab)
        }
    }

    fun setMatchTaskFilter(filter: MatchTaskFilter) {
        _libraryState.update {
            it.copy(taskFilter = filter)
        }

        observeMatchTasks()
    }

    private fun statusesForFilter(
        filter: MatchTaskFilter
    ): List<String> {
        return when (filter) {
            MatchTaskFilter.All -> emptyList()

            MatchTaskFilter.Running -> listOf(
                MatchTaskStatus.Pending,
                MatchTaskStatus.Running
            )

            MatchTaskFilter.Success -> listOf(
                MatchTaskStatus.AutoMatched
            )

            MatchTaskFilter.NeedReview -> listOf(
                MatchTaskStatus.NeedReview
            )

            MatchTaskFilter.Failed -> listOf(
                MatchTaskStatus.Failed
            )

            MatchTaskFilter.Skipped -> listOf(
                MatchTaskStatus.Skipped
            )

            MatchTaskFilter.Unqueued -> emptyList()
        }
    }

    private fun observeTagItems() {
        tagObserveJob?.cancel()

        val sourceIds = currentSourceIds()

        if (_libraryState.value.librarySources.isEmpty()) {
            _libraryState.update {
                it.copy(tagItems = emptyList())
            }
            return
        }

        val mergeGenderTags = !_settingsState.value.distinguishGenderTags

        tagObserveJob = viewModelScope.launch {
            libraryRepository.observeTagCountsForSourceIds(
                sourceIds = sourceIds,
                mergeGenderTags = mergeGenderTags
            ).collectLatest { tags ->
                val mode = _libraryState.value.tagSortMode
                val sortedTags = withContext(Dispatchers.Default) {
                    sortTags(
                        tags = tags,
                        mode = mode
                    )
                }

                _libraryState.update { state ->
                    state.copy(
                        tagItems = sortedTags
                    )
                }
            }
        }
    }

    private fun refreshLibraryBooks() {
        libraryObserveJob?.cancel()

        val state = _libraryState.value
        val sourceIds = currentSourceIds()
        val enabled = state.librarySources.isNotEmpty()
        bookPagingQuery.value = BookPagingQuery(
            enabled = enabled,
            sourceIds = sourceIds,
            tagKeys = state.selectedTagKeys,
            searchQuery = state.searchQuery.trim(),
            sortMode = state.bookSortMode,
            databaseGeneration = databaseGeneration
        )
        if (!enabled) {
            _libraryState.update { it.copy(bookCount = 0) }
            return
        }

        libraryObserveJob = viewModelScope.launch {
            libraryRepository.observeBookCountByFiltersForSourceIds(
                sourceIds = sourceIds,
                tagKeys = state.selectedTagKeys,
                query = state.searchQuery
            ).collectLatest { count ->
                _libraryState.update { it.copy(bookCount = count) }
            }
        }
    }

    private fun readBookSortMode(): BookSortMode {
        return runCatching {
            BookSortMode.valueOf(
                prefs.getString(KEY_BOOK_SORT_MODE, BookSortMode.NameAsc.name)
                    ?: BookSortMode.NameAsc.name
            )
        }.getOrDefault(BookSortMode.NameAsc)
    }

    fun setBookSortMode(mode: BookSortMode) {
        prefs.edit { putString(KEY_BOOK_SORT_MODE, mode.name) }

        _libraryState.update { it.copy(bookSortMode = mode) }
        refreshLibraryBooks()
        observeDirectory()
    }

    fun ensureBookCover(book: BookItem) {
        val uri = book.uriString
        if (coverRepairs[uri]?.isActive == true) return
        coverRepairs[uri] = viewModelScope.launch {
            try {
                // The repository checks the cache on IO before opening a local or remote archive.
                coverSlots.withPermit {
                    libraryRepository.repairMissingCover(book, remoteArchiveSettings())
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A transient network failure may be retried when the item becomes visible again.
            } finally {
                coverRepairs.remove(uri)
            }
        }
    }

    fun setHomeTab(tab: HomeTab) {
        _libraryState.update { state ->
            if (state.homeTab == tab) {
                state.copy(homeTabReselectTick = state.homeTabReselectTick + 1L)
            } else {
                state.copy(homeTab = tab)
            }
        }
    }

    private fun activateSource(source: LibrarySource) {
        // Room invalidation may arrive before or after the save callback.
        _libraryState.update { state ->
            val sources = if (state.librarySources.any { it.id == source.id }) state.librarySources
                else state.librarySources + source
            state.withSources(sources).copy(error = null)
        }
        selectSourceScope(sourceScopeKey(source.id))
        scanSources(listOf(source.id))
    }

    fun selectSourceScope(key: String) {
        val current = _libraryState.value
        if (key == current.selectedSourceScopeKey || current.sourceScopes.none { it.key == key }) return
        prefs.edit { putString(KEY_SELECTED_SOURCE_SCOPE, key) }
        _libraryState.update { it.withSources(it.librarySources, key) }
        shouldScrollDirectoryToTop = true
        refreshSourceObservers()
    }

    private fun refreshSourceObservers() {
        refreshLibraryBooks()
        observeTagItems()
        observeMatchTasks()
        observeMatchTaskFilterCounts()
        observeDirectory()
    }

    fun openDirectory(folder: LibraryFolderNode) {
        _libraryState.update {
            it.copy(
                currentDirectorySourceId = folder.sourceId,
                currentDirectoryPath = folder.path
            )
        }
        shouldScrollDirectoryToTop = true
        observeDirectory()
    }

    fun navigateDirectoryUp() {
        val state = _libraryState.value
        val path = state.currentDirectoryPath
        if (path.isBlank()) {
            val selectedScope = state.sourceScopes.firstOrNull { it.key == state.selectedSourceScopeKey }
            if (selectedScope?.sourceIds?.size == 1) return
            _libraryState.update {
                it.copy(
                    currentDirectorySourceId = null,
                    currentDirectoryPath = ""
                )
            }
        } else {
            val parent = path.substringBeforeLast('/', missingDelimiterValue = "")
            _libraryState.update {
                it.copy(currentDirectoryPath = parent)
            }
        }
        observeDirectory()
    }

    private fun observeDirectory() {
        directoryObserveJob?.cancel()
        val state = _libraryState.value
        if (_settingsState.value.libraryLayoutMode != LibraryLayoutMode.Directory) return
        val sourceId = state.currentDirectorySourceId
        val path = state.currentDirectoryPath
        val resetScroll = shouldScrollDirectoryToTop
        shouldScrollDirectoryToTop = false

        fun publish(folders: List<LibraryFolderNode>, items: List<BookItem>, reset: Boolean) {
            _libraryState.update {
                it.copy(
                    directoryFolders = folders,
                    directoryBooks = items,
                    directoryContentVersion = it.directoryContentVersion + 1,
                    directoryScrollToken = it.directoryScrollToken + if (reset) 1 else 0
                )
            }
        }

        if (sourceId == null) {
            publish(state.sourceFolders(), emptyList(), resetScroll)
            return
        }
        directoryObserveJob = viewModelScope.launch {
            var first = true
            combine(
                libraryRepository.observeChildFolders(sourceId, path),
                libraryRepository.observeBooksInFolder(sourceId, path, state.bookSortMode)
            ) { folders, items ->
                folders to items
            }.flowOn(Dispatchers.Default).collect { (folders, items) ->
                publish(folders, items, first && resetScroll)
                first = false
            }
        }
    }

    private fun currentSourceIds(): List<String> {
        val state = _libraryState.value
        return state.sourceScopes.firstOrNull { it.key == state.selectedSourceScopeKey }?.sourceIds.orEmpty()
    }

    fun toggleTagFilter(tag: TagCountItem) {
        _libraryState.update { state ->
            val newKeys = if (tag.tagKey in state.selectedTagKeys) {
                state.selectedTagKeys - tag.tagKey
            } else {
                state.selectedTagKeys + tag.tagKey
            }

            state.copy(
                selectedTagKeys = newKeys,
                // 选择 tag 时清空搜索，避免两个入口互相覆盖
                searchQuery = ""
            )
        }

        refreshLibraryBooks()
    }

    private fun <T> launchMatchBatch(
        title: String,
        emptyMessage: String,
        load: suspend (List<String>) -> List<T>,
        process: suspend (T) -> Unit
    ) {
        if (_libraryState.value.isBatchMatching || _settingsState.value.databaseBusy) return
        val ids = currentSourceIds()
        val threads = _settingsState.value.batchMatchThreads
        _libraryState.update { it.copy(batchProgress = BatchProgress(title), error = null) }
        viewModelScope.launch {
            try {
                val items = load(ids)
                if (items.isEmpty()) {
                    _libraryState.update { it.copy(error = emptyMessage) }
                    return@launch
                }
                _libraryState.update { it.copy(batchProgress = BatchProgress(title, items.size)) }
                processBatch(items, threads, onItemFinished = { failure ->
                    _libraryState.update { state ->
                        val progress = state.batchProgress ?: return@update state
                        state.copy(batchProgress = progress.copy(
                            completed = progress.completed + 1,
                            exceptions = progress.exceptions + if (failure == null) 0 else 1
                        ))
                    }
                }, process = process)
                val errors = _libraryState.value.batchProgress?.exceptions ?: 0
                if (errors > 0) {
                    _libraryState.update { it.copy(error = "$title 有 $errors 项执行异常，其余项目已处理") }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _libraryState.update { it.copy(error = error.message ?: "$title 失败") }
            } finally {
                _libraryState.update { it.copy(batchProgress = null) }
            }
        }
    }

    fun startBatchMatchUnmatched() = launchMatchBatch(
        title = "批量匹配",
        emptyMessage = "当前范围没有未匹配作品",
        load = libraryRepository::getUnmatchedBooksForSourceIds
    ) { book ->
        processOneBatchMatchBook(book)
    }

    private fun buildMatchQueryFromName(
        name: String
    ): String {
        val settings = _settingsState.value

        return cleanFileName(
            name = name,
            removeUnderscore = settings.removeUnderscoreInMatchTitle,
            removeTrailingNumberSuffix = settings.removeTrailingNumberSuffixInMatchTitle
        )
    }

    private suspend fun processOneBatchMatchBook(book: BookItem) {
        val query = buildMatchQueryFromName(book.displayName)
        val task = libraryRepository.startUnqueuedTask(book, query) ?: return
        var pageCountError: String? = null
        val localPageCount = try {
            libraryRepository.resolveLocalPageCount(
                book = book,
                settings = remoteArchiveSettings(),
                allowFullDownload = _settingsState.value.allowBatchRemoteFullDownload
            )
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            pageCountError = error.message
            null
        }

        val current = libraryRepository.getMatchTask(task.id) ?: return
        if (current.status != MatchTaskStatus.Running) return
        val running = current.copy(localPageCount = localPageCount)
        if (localPageCount == null || localPageCount <= 0) {
            val remoteHint = if (
                (book.uriString.startsWith("http", ignoreCase = true) || book.uriString.startsWith("smb://", ignoreCase = true)) &&
                !_settingsState.value.allowBatchRemoteFullDownload
            ) {
                "；如服务器不支持 Range，请在阅读设置中允许批量任务完整下载"
            } else {
                ""
            }
            libraryRepository.updateMatchTask(
                running.copy(
                    status = MatchTaskStatus.Skipped,
                    errorMessage = "无法读取本地页数：${pageCountError.orEmpty()}$remoteHint".trimEnd('：'),
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }

        executeMatchTaskSearch(
            task = running,
            query = query,
            localPageCount = localPageCount,
            defaultSearchFailMessage = "搜索失败"
        )
    }

    /**
     * 批量匹配与重试任务共用的核心流程：基于已置为 Running 的任务，
     * 执行搜索 → 过滤候选 → 自动匹配判定 → 落库更新任务状态。
     */
    private suspend fun executeMatchTaskSearch(
        task: MatchTaskEntity,
        query: String,
        localPageCount: Int?,
        defaultSearchFailMessage: String
    ) {
        try {
            resolveMatchTask(task, query, localPageCount)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            libraryRepository.updateMatchTask(
                task.copy(
                    status = MatchTaskStatus.Failed,
                    errorMessage = compactDiagnostic(error.message ?: defaultSearchFailMessage),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    private suspend fun resolveMatchTask(
        task: MatchTaskEntity,
        query: String,
        localPageCount: Int?
    ) {
        if (localPageCount == null || localPageCount <= 0) {
            libraryRepository.updateMatchTask(
                task.copy(
                    status = MatchTaskStatus.Skipped,
                    errorMessage = "无法读取本地页数",
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }

        val searchResult = hitomiRepository.searchTitle(query, matchSearchTimeoutMillis())
        val rawCandidates = searchResult.books
        val candidates = prepareHitomiCandidates(
            candidates = rawCandidates,
            localPageCount = localPageCount
        )

        if (rawCandidates.isEmpty()) {
            libraryRepository.replaceCandidatesForTask(
                taskId = task.id,
                candidates = emptyList(),
                selectedGalleryId = null
            )

            libraryRepository.updateMatchTask(
                task.copy(
                    status = MatchTaskStatus.Failed,
                    errorMessage = compactSearchFailure(searchResult),
                    candidateCount = 0,
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }

        if (candidates.isEmpty()) {
            libraryRepository.replaceCandidatesForTask(
                taskId = task.id,
                candidates = emptyList(),
                selectedGalleryId = null
            )

            libraryRepository.updateMatchTask(
                task.copy(
                    status = MatchTaskStatus.Failed,
                    errorMessage = compactDiagnostic(
                        "候选均被语言过滤；${searchResult.diagnosticSummary}"
                    ),
                    candidateCount = 0,
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }

        val autoSelected = chooseAutoMatchCandidate(
            candidates = candidates,
            localPageCount = localPageCount,
            query = query
        )

        libraryRepository.replaceCandidatesForTask(
            taskId = task.id,
            candidates = candidates,
            selectedGalleryId = autoSelected?.id
        )

        if (autoSelected != null) {
            val saved = runCatching {
                libraryRepository.bindHitomiMeta(
                    uriString = task.bookUriString,
                    meta = autoSelected,
                    automatic = true
                )
            }.isSuccess

            if (saved) {
                libraryRepository.updateMatchTask(
                    task.copy(
                        status = MatchTaskStatus.AutoMatched,
                        matchedGalleryId = autoSelected.id,
                        candidateCount = candidates.size,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                libraryRepository.updateMatchTask(
                    task.copy(
                        status = MatchTaskStatus.Failed,
                        candidateCount = candidates.size,
                        errorMessage = "保存匹配结果失败",
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        } else {
            libraryRepository.updateMatchTask(
                task.copy(
                    status = MatchTaskStatus.NeedReview,
                    matchedGalleryId = null,
                    candidateCount = candidates.size,
                    errorMessage = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    private fun chooseAutoMatchCandidate(
        candidates: List<HitomiBookMeta>,
        localPageCount: Int,
        query: String
    ): HitomiBookMeta? {
        val settings = _settingsState.value

        if (candidates.isEmpty()) {
            return null
        }

        // 1. 名称完全相同：候选标题或日文标题与搜索词完全一致，且唯一
        if (settings.autoMatchExactTitle) {
            val exactMatches = candidates.filter { meta ->
                isExactTitleMatch(
                    query = query,
                    meta = meta
                )
            }

            if (exactMatches.size == 1) {
                return exactMatches.first()
            }
        }

        val singleEnabled = settings.autoMatchSingleResult
        val samePageFirstEnabled = settings.autoMatchSamePageFirst
        val uniqueSamePageEnabled = settings.autoMatchUniqueSamePage

        // 2. 保留你之前要求的逻辑：
        // “搜索结果仅一个”和“页数相同的第一个”都开启时，必须仅一个候选且页数相同
        if (singleEnabled && samePageFirstEnabled) {
            val only = candidates.singleOrNull()

            if (only != null && only.pageCount == localPageCount) {
                return only
            }

            // 注意：这里不直接 return null。
            // 因为还允许后面的“唯一页数相同”规则独立生效。
        }

        // 3. 唯一页数相同：候选中只有一个页数等于本地页数
        if (uniqueSamePageEnabled) {
            val samePageMatches = candidates.filter {
                it.pageCount == localPageCount
            }

            if (samePageMatches.size == 1) {
                return samePageMatches.first()
            }
        }

        // 4. 只开启页数相同的第一个
        if (samePageFirstEnabled && !singleEnabled) {
            val firstSamePage = candidates.firstOrNull {
                it.pageCount == localPageCount
            }

            if (firstSamePage != null) {
                return firstSamePage
            }
        }

        // 5. 只开启搜索结果仅一个
        if (singleEnabled && !samePageFirstEnabled) {
            return candidates.singleOrNull()
        }

        return null
    }

    private fun isExactTitleMatch(
        query: String,
        meta: HitomiBookMeta
    ): Boolean {
        val normalizedQuery = normalizeTitleForExactMatch(query)

        if (normalizedQuery.isBlank()) {
            return false
        }

        val title = normalizeTitleForExactMatch(meta.title)
        val japaneseTitle = normalizeTitleForExactMatch(meta.japaneseTitle.orEmpty())

        return normalizedQuery == title || normalizedQuery == japaneseTitle
    }

    private fun normalizeTitleForExactMatch(
        text: String
    ): String {
        return text
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun prepareHitomiCandidates(
        candidates: List<HitomiBookMeta>,
        localPageCount: Int?
    ): List<HitomiBookMeta> {
        val filteredLanguages = _settingsState.value.filteredMatchLanguages

        return candidates
            .filter { meta ->
                !isLanguageFiltered(meta.language, filteredLanguages)
            }
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<HitomiBookMeta>> {
                    localPageCount != null &&
                            localPageCount > 0 &&
                            it.value.pageCount == localPageCount
                }.thenBy { it.index }
            )
            .map { it.value }
    }

    private fun prepareStoredCandidates(
        candidates: List<MatchCandidateEntity>,
        localPageCount: Int?
    ): List<MatchCandidateEntity> {
        val filteredLanguages = _settingsState.value.filteredMatchLanguages

        return candidates
            .filter { candidate ->
                !isLanguageFiltered(candidate.language, filteredLanguages)
            }
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<MatchCandidateEntity>> {
                    localPageCount != null &&
                            localPageCount > 0 &&
                            it.value.pageCount == localPageCount
                }.thenBy { it.index }
            )
            .map { it.value }
    }

    private fun isLanguageFiltered(
        language: String?,
        filteredLanguages: Set<String>
    ): Boolean {
        if (filteredLanguages.isEmpty()) return false
        val normalized = language?.trim()?.lowercase().orEmpty()
        return normalized.isNotEmpty() && normalized in filteredLanguages
    }

    private fun parseFilteredMatchLanguages(raw: String): Set<String> {
        return raw
            .split(",", "\n", "，")
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun matchSearchTimeoutMillis(): Long {
        return _settingsState.value.matchSearchTimeoutSeconds
            .coerceIn(
                MIN_MATCH_SEARCH_TIMEOUT_SECONDS,
                MAX_MATCH_SEARCH_TIMEOUT_SECONDS
            ) * 1000L
    }

    private fun compactSearchFailure(result: HitomiSearchMetaResult): String {
        return compactDiagnostic(
            result.failureReason
                ?: result.diagnosticSummary
                ?: "没有搜索到候选"
        )
    }

    private fun compactDiagnostic(message: String, maxLength: Int = 240): String {
        val normalized = message
            .replace(Regex("\\s+"), " ")
            .trim()

        return if (normalized.length <= maxLength) {
            normalized
        } else {
            normalized.take(maxLength - 1) + "…"
        }
    }

    private fun isNoCandidateSearchError(message: String?): Boolean {
        val text = message?.trim().orEmpty()
        return text == "没有搜索到候选" ||
                text.contains("没有提取到候选 ID") ||
                text.contains("没有搜索到候选")
    }

    fun clearTagFilters() {
        _libraryState.update {
            it.copy(
                selectedTagKeys = emptySet()
            )
        }

        refreshLibraryBooks()
    }

    fun applyTagFilter(tag: TagEntity) {
        _libraryState.update { state ->
            state.copy(
                selectedTagKeys = setOf(tag.key),
                searchQuery = "",
                homeTab = HomeTab.Library
            )
        }

        refreshLibraryBooks()
    }

    fun clearTagFilter() {
        clearTagFilters()
    }

    fun setTagSortMode(mode: TagSortMode) {
        _libraryState.update { state ->
            state.copy(
                tagSortMode = mode
            )
        }

        viewModelScope.launch {
            val tags = _libraryState.value.tagItems
            val sortedTags = withContext(Dispatchers.Default) {
                sortTags(
                    tags = tags,
                    mode = mode
                )
            }

            _libraryState.update { state ->
                if (state.tagSortMode == mode) {
                    state.copy(tagItems = sortedTags)
                } else {
                    state
                }
            }
        }
    }

    private fun sortTags(
        tags: List<TagCountItem>,
        mode: TagSortMode
    ): List<TagCountItem> {
        return when (mode) {
            TagSortMode.CountDesc -> {
                tags.sortedWith(
                    compareByDescending<TagCountItem> { it.bookCount }
                        .thenBy { it.namespace }
                        .thenBy { it.name.lowercase() }
                )
            }

            TagSortMode.NameAsc -> {
                tags.sortedWith(
                    compareBy<TagCountItem> { it.namespace }
                        .thenBy { it.name.lowercase() }
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _libraryState.update {
            it.copy(
                searchQuery = query,
                selectedTagKeys = emptySet()
            )
        }

        refreshLibraryBooks()
    }

    private var reviewJob: Job? = null

    fun closeMatchTaskDetail() {
        matchTaskDetailJob?.cancel()
        matchTaskCandidateJob?.cancel()
        reviewJob?.cancel()
    }

    fun openMatchTaskDetail(task: MatchTaskEntity) {
        closeMatchTaskDetail()

        _matchTaskDetailState.value = MatchTaskDetailUiState(
            task = task,
            candidates = emptyList()
        )

        matchTaskDetailJob = viewModelScope.launch {
            libraryRepository.observeMatchTask(task.id).collectLatest { updatedTask ->
                _matchTaskDetailState.update {
                    it.copy(task = updatedTask)
                }
            }
        }

        matchTaskCandidateJob = viewModelScope.launch {
            libraryRepository.observeCandidatesForTask(task.id).collectLatest { candidates ->
                _matchTaskDetailState.update {
                    it.copy(
                        candidates = prepareStoredCandidates(
                            candidates = candidates,
                            localPageCount = it.task?.localPageCount ?: task.localPageCount
                        )
                    )
                }
            }
        }
    }

    /**
     * 在当前任务列表中切换到上一条 / 下一条匹配任务。
     * forward = true 表示下一条（列表中后一项），false 表示上一条。
     * 返回是否成功切换（用于界面边界提示）。
     */
    fun openAdjacentMatchTask(forward: Boolean): Boolean {
        val current = _matchTaskDetailState.value.task ?: return false
        if (_matchTaskDetailState.value.isBinding ||
            _matchTaskDetailState.value.isRefreshing
        ) {
            return false
        }

        val list = _libraryState.value.matchTasks
        val index = list.indexOfFirst { it.id == current.id }
        if (index < 0) return false

        val target = list.getOrNull(if (forward) index + 1 else index - 1)
            ?: return false

        openMatchTaskDetail(target)
        return true
    }

    fun bindMatchTaskCandidate(
        candidate: MatchCandidateEntity,
        onAutoAdvance: (MatchTaskEntity?) -> Unit = {}
    ) {
        val task = _matchTaskDetailState.value.task ?: return

        if (_matchTaskDetailState.value.isBinding || candidate.taskId != task.id) return
        if (task.status == MatchTaskStatus.Pending || task.status == MatchTaskStatus.Running) return
        reviewJob = viewModelScope.launch {
            _matchTaskDetailState.update {
                it.copy(
                    isBinding = true,
                    error = null
                )
            }

            try {
                val fullMeta = hitomiRepository.fetchMetaById(candidate.galleryId)
                    ?: error("获取候选元数据失败")
                ensureActive()
                libraryRepository.confirmReview(task, fullMeta)
                val next = if (_settingsState.value.autoOpenNextReviewTask && task.status == MatchTaskStatus.NeedReview) {
                    libraryRepository.getNextNeedReviewTask(task.id, task.updatedAt, currentSourceIds())
                } else null
                if (_matchTaskDetailState.value.task?.id == task.id) {
                    _matchTaskDetailState.update { it.copy(isBinding = false) }
                    onAutoAdvance(next)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (_matchTaskDetailState.value.task?.id == task.id) {
                    _matchTaskDetailState.update {
                        it.copy(isBinding = false, error = error.message ?: "保存匹配结果失败")
                    }
                }
            }
        }
    }

    fun toggleTaskSkip(task: MatchTaskEntity) = editTask {
        libraryRepository.toggleTaskSkip(task)
    }

    fun skipUnqueuedBook(book: BookItem) = editTask {
        libraryRepository.skipUnqueued(book, buildMatchQueryFromName(book.displayName))
    }

    private fun editTask(action: suspend () -> Unit) {
        if (_settingsState.value.databaseBusy) return
        viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _libraryState.update { it.copy(error = "更新任务失败：${error.message.orEmpty()}") }
            }
        }
    }

    fun retryFailedMatchTasksExceptNoCandidates() = retryFailed(excludeNoCandidates = true)

    fun retryFailedMatchTasks() = retryFailed(excludeNoCandidates = false)

    private fun retryFailed(excludeNoCandidates: Boolean) = launchMatchBatch(
        title = if (excludeNoCandidates) "重试异常失败" else "重试全部失败",
        emptyMessage = "当前范围没有可重试的失败任务",
        load = { ids ->
            val tasks = libraryRepository.getMatchTasksByStatusesForSourceIds(ids, listOf(MatchTaskStatus.Failed))
            if (excludeNoCandidates) tasks.filterNot { isNoCandidateSearchError(it.errorMessage) } else tasks
        },
        process = ::retryOneMatchTask
    )

    fun retryFailedMatchTask(task: MatchTaskEntity) {
        if (task.status != MatchTaskStatus.Failed) return
        launchMatchBatch(
            title = "重试任务",
            emptyMessage = "任务已变更，无需重试",
            load = { listOfNotNull(libraryRepository.getMatchTask(task.id)?.takeIf { it.status == MatchTaskStatus.Failed }) },
            process = ::retryOneMatchTask
        )
    }

    fun clearSearchQuery() {
        _libraryState.update {
            it.copy(searchQuery = "")
        }

        refreshLibraryBooks()
    }

    fun onFolderPicked(uri: Uri) {
        try {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
        }

        viewModelScope.launch {
            runCatching {
                activateSource(libraryRepository.addOrUpdateLocalSource(uri))
            }.onFailure { e ->
                _settingsState.update {
                    it.copy(error = e.message ?: "添加目录失败")
                }
            }
        }
    }

    fun openBookDetail(book: BookItem) {
        stopBookDetail()
        _bookDetailState.value = BookDetailUiState(book = book)
        bookDetailJob = viewModelScope.launch {
            combine(
                libraryRepository.observeBook(book.uriString),
                libraryRepository.observeTagsForBook(book.uriString)
            ) { current, tags -> BookDetailUiState(book = current ?: book, tags = tags) }
                .collect { _bookDetailState.value = it }
        }
    }

    fun stopBookDetail() {
        bookDetailJob?.cancel()
        bookDetailJob = null
    }

    private fun cancelBookWork() {
        stopBookDetail()
        coverRepairs.values.toList().forEach { it.cancel() }
        coverRepairs.clear()
    }

    fun setRemoveUnderscoreInMatchTitle(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_REMOVE_UNDERSCORE_IN_MATCH_TITLE, enabled) }

        _settingsState.update {
            it.copy(removeUnderscoreInMatchTitle = enabled)
        }
    }

    fun setRemoveTrailingNumberSuffixInMatchTitle(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_REMOVE_TRAILING_NUMBER_SUFFIX_IN_MATCH_TITLE, enabled) }

        _settingsState.update {
            it.copy(removeTrailingNumberSuffixInMatchTitle = enabled)
        }
    }

    fun rescan() {
        scanSources(currentSourceIds())
    }

    fun renameSource(sourceId: String, name: String) {
        viewModelScope.launch {
            runCatching {
                libraryRepository.renameSource(sourceId, name)
            }.onSuccess {
                _settingsState.update { it.copy(message = "已重命名来源", error = null) }
            }.onFailure { e ->
                _settingsState.update {
                    it.copy(error = e.message ?: "重命名目录失败")
                }
            }
        }
    }

    fun removeSourceConfiguration(sourceId: String) {
        viewModelScope.launch {
            runCatching {
                libraryRepository.removeSourceConfiguration(sourceId)
            }.onSuccess {
                _settingsState.update { it.copy(message = "已解绑来源，作品缓存已保留", error = null) }
            }.onFailure { e ->
                _settingsState.update {
                    it.copy(error = e.message ?: "删除目录来源失败")
                }
            }
        }
    }

    fun openBook(book: BookItem) {
        reader.open(book, remoteArchiveSettings())
    }

    private var matchIndexJob: Job? = null
    private var matchSearchJob: Job? = null
    private var matchBindJob: Job? = null

    fun leaveMatch() {
        matchIndexJob?.cancel()
        matchSearchJob?.cancel()
        matchBindJob?.cancel()
    }

    fun startMatchFromTask(task: MatchTaskEntity) {
        leaveMatch()
        _matchState.value = MatchUiState(sourceTaskId = task.id)
        matchIndexJob = viewModelScope.launch {
            try {
                val book = libraryRepository.getBookByUriString(task.bookUriString)
                    ?: error("作品已移动或不存在，请重新扫描目录")
                prepareMatch(book, task)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _matchState.update { it.copy(error = error.message ?: "无法读取作品") }
            }
        }
    }

    fun startMatch(book: BookItem) {
        leaveMatch()
        matchIndexJob = viewModelScope.launch { prepareMatch(book, null) }
    }

    private suspend fun prepareMatch(book: BookItem, task: MatchTaskEntity?) {
        val known = book.localPageCount ?: task?.localPageCount
        _matchState.value = MatchUiState(
            book = book,
            sourceTaskId = task?.id,
            query = buildMatchQueryFromName(book.displayName),
            localPageCount = known
        )
        if (known != null && known > 0) return
        try {
            val count = libraryRepository.resolveLocalPageCount(
                book, remoteArchiveSettings(), allowFullDownload = true
            ) { progress ->
                _matchState.update {
                    if (it.book?.uriString == book.uriString) it.copy(remoteProgress = progress) else it
                }
            }
            _matchState.update {
                it.copy(
                    localPageCount = count,
                    remoteProgress = null,
                    candidates = prepareHitomiCandidates(it.candidates, count)
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _matchState.update {
                it.copy(remoteProgress = null, error = it.error ?: error.message ?: "无法读取本地页数")
            }
        }
    }

    fun updateMatchQuery(query: String) {
        _matchState.update { state ->
            if (state.isSearching || state.isBinding || query == state.query) state
            else state.copy(
                query = query, candidates = emptyList(), error = null,
                searchDiagnosticSummary = null, searchDiagnosticRaw = null, showSearchDiagnosticRaw = false
            )
        }
    }

    fun openHitomiSearchWebView(): Boolean {
        val query = _matchState.value.query.trim()

        if (query.isBlank()) {
            _matchState.update {
                it.copy(error = "搜索词不能为空")
            }
            return false
        }

        val encoded = Uri.encode(query.lowercase(Locale.ROOT))

        _hitomiWebViewState.value = HitomiWebViewUiState(
            title = "搜索结果",
            url = "https://hitomi.la/search.html?$encoded"
        )

        return true
    }

    fun searchMatch() {
        val state = _matchState.value
        if (state.isSearching || state.isBinding) return
        val query = state.query.trim()

        if (query.isBlank()) {
            _matchState.update {
                it.copy(
                    error = "搜索词不能为空",
                    searchDiagnosticSummary = null,
                    searchDiagnosticRaw = null,
                    showSearchDiagnosticRaw = false
                )
            }
            return
        }

        _matchState.update {
            it.copy(
                isSearching = true,
                error = null,
                candidates = emptyList(),
                searchDiagnosticSummary = null,
                searchDiagnosticRaw = null,
                showSearchDiagnosticRaw = false
            )
        }

        matchSearchJob = viewModelScope.launch {
            val result = runCatching {
                hitomiRepository.searchTitle(
                    title = query,
                    timeoutMillis = matchSearchTimeoutMillis()
                )
            }

            ensureActive()
            result.onSuccess { searchResult ->
                val rawCandidates = searchResult.books
                val candidates = prepareHitomiCandidates(
                    candidates = rawCandidates,
                    localPageCount = _matchState.value.localPageCount
                )
                val hasDiagnostic = rawCandidates.isEmpty() || candidates.isEmpty()

                _matchState.update {
                    it.copy(
                        candidates = candidates,
                        isSearching = false,
                        error = when {
                            rawCandidates.isEmpty() -> {
                                searchResult.failureReason
                                    ?: "没有搜索到候选，可能是 WebView 搜索失败或标题需要缩短"
                            }

                            candidates.isEmpty() -> {
                                "候选均被语言过滤"
                            }

                            else -> {
                                null
                            }
                        },
                        searchDiagnosticSummary = if (hasDiagnostic) {
                            searchResult.diagnosticSummary
                        } else {
                            null
                        },
                        searchDiagnosticRaw = if (hasDiagnostic) {
                            searchResult.diagnosticRaw
                        } else {
                            null
                        },
                        showSearchDiagnosticRaw = false
                    )
                }
            }.onFailure { e ->
                _matchState.update {
                    it.copy(
                        isSearching = false,
                        error = e.message ?: "搜索失败",
                        searchDiagnosticSummary = e.message ?: "搜索失败",
                        searchDiagnosticRaw = e.stackTraceToString(),
                        showSearchDiagnosticRaw = false
                    )
                }
            }
        }
    }

    fun bindMatch(
        meta: HitomiBookMeta,
        onSuccess: () -> Unit = {}
    ) {
        val state = _matchState.value
        val book = state.book ?: return
        if (state.isBinding || state.isSearching) return

        _matchState.update { it.copy(isBinding = true, error = null) }
        matchBindJob = viewModelScope.launch {
            try {
                libraryRepository.bindManualMatch(
                    book = book,
                    meta = meta,
                    sourceTaskId = state.sourceTaskId,
                    query = state.query.trim().ifEmpty { meta.id },
                    localPageCount = state.localPageCount,
                    candidates = state.candidates
                )
                matchIndexJob?.cancel()
                _matchState.update {
                    it.copy(isBinding = false, error = null)
                }
                onSuccess()
            } catch (error: CancellationException) {
                throw error
            } catch (e: Exception) {
                _matchState.update {
                    it.copy(
                        isBinding = false,
                        error = e.message ?: "保存失败"
                    )
                }
            }
        }
    }

    private suspend fun retryOneMatchTask(
        task: MatchTaskEntity
    ) {
        val query = buildMatchQueryFromName(task.displayName)

        val runningTask = task.copy(
            query = query,
            status = MatchTaskStatus.Running,
            errorMessage = null,
            updatedAt = System.currentTimeMillis()
        )

        libraryRepository.updateMatchTask(runningTask)

        executeMatchTaskSearch(
            task = runningTask,
            query = query,
            localPageCount = runningTask.localPageCount,
            defaultSearchFailMessage = "重新搜索失败"
        )
    }

    fun matchById() {
        if (_matchState.value.isSearching || _matchState.value.isBinding) return
        val rawInput = _matchState.value.query.trim()

        val galleryId = Regex("\\d+")
            .find(rawInput)
            ?.value

        if (galleryId.isNullOrBlank()) {
            _matchState.update {
                it.copy(
                    error = "请输入有效的 Gallery ID",
                    searchDiagnosticSummary = null,
                    searchDiagnosticRaw = null,
                    showSearchDiagnosticRaw = false
                )
            }
            return
        }

        matchSearchJob = viewModelScope.launch {
            _matchState.update {
                it.copy(
                    isSearching = true,
                    error = null,
                    candidates = emptyList(),
                    searchDiagnosticSummary = null,
                    searchDiagnosticRaw = null,
                    showSearchDiagnosticRaw = false
                )
            }

            val meta = runCatching {
                hitomiRepository.fetchMetaById(galleryId)
            }.getOrNull()

            ensureActive()
            if (meta == null) {
                _matchState.update {
                    it.copy(
                        isSearching = false,
                        error = "没有找到 ID：$galleryId",
                        searchDiagnosticSummary = null,
                        searchDiagnosticRaw = null,
                        showSearchDiagnosticRaw = false
                    )
                }
                return@launch
            }

            val candidates = prepareHitomiCandidates(
                candidates = listOf(meta),
                localPageCount = _matchState.value.localPageCount
            )

            _matchState.update {
                it.copy(
                    isSearching = false,
                    error = if (candidates.isEmpty()) {
                        "候选均被语言过滤"
                    } else {
                        null
                    },
                    searchDiagnosticSummary = null,
                    searchDiagnosticRaw = null,
                    showSearchDiagnosticRaw = false,
                    candidates = candidates
                )
            }
        }
    }

    fun clearSettingsMessage() {
        _settingsState.update { it.copy(message = null, error = null) }
    }

    private fun runDatabaseAction(action: suspend () -> String) {
        if (_settingsState.value.databaseBusy || _settingsState.value.isTestingWebDav) return
        if (_libraryState.value.isScanning || _libraryState.value.isBatchMatching) {
            _settingsState.update { it.copy(error = "请等待扫描或批量匹配结束", message = null) }
            return
        }
        _settingsState.update { it.copy(databaseBusy = true, message = null, error = null) }
        viewModelScope.launch {
            try {
                val message = action()
                _settingsState.update { it.copy(message = message) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsState.update { it.copy(error = error.message ?: "数据库操作失败") }
            } finally {
                _settingsState.update { it.copy(databaseBusy = false) }
            }
        }
    }

    fun clearDatabase() = runDatabaseAction {
        stopDatabaseObservers()
        try {
            libraryRepository.clearDatabase()
            "数据库已清空"
        } finally {
            reloadAfterDatabaseSwap()
        }
    }

    fun exportDatabase(uri: Uri) = runDatabaseAction {
        libraryRepository.exportDatabaseTo(uri)
        "数据库已导出"
    }

    fun importDatabase(uri: Uri) = runDatabaseAction {
        stopDatabaseObservers()
        try {
            val result = libraryRepository.importDatabaseFrom(uri)
            prefs.edit { putBoolean(KEY_LOCAL_ARCHIVE_AVAILABILITY_CHECK_V3, true) }
            "数据库已导入（版本 ${result.databaseVersion}），重新扫描后按文件名和大小恢复绑定"
        } finally {
            reloadAfterDatabaseSwap()
        }
    }

    fun cleanupOrphanedRecords() = runDatabaseAction {
        val result = libraryRepository.cleanupOrphanedRecords(currentSourceIds())
        refreshSourceObservers()
        "已清理 ${result.mediaRecordsDeleted} 条媒体记录、${result.folderRecordsDeleted} 条目录缓存"
    }

    fun closeReader() {
        reader.close()
        refreshRemoteCacheUsage()
    }

    fun saveWebDavSource(form: WebDavSourceForm) = submitNetworkSource(form, save = true)

    fun testWebDavSource(form: WebDavSourceForm) = submitNetworkSource(form, save = false)

    private fun submitNetworkSource(form: WebDavSourceForm, save: Boolean) {
        if (_settingsState.value.isTestingWebDav || _settingsState.value.databaseBusy) return
        _settingsState.update { it.copy(isTestingWebDav = true, webDavMessage = null, networkRequestFailed = false) }
        viewModelScope.launch {
            try {
                if (!save) {
                    val message = libraryRepository.testWebDavSource(form)
                    _settingsState.update { it.copy(webDavMessage = message) }
                    return@launch
                }
                val previous = _settingsState.value.librarySources.find { it.id == form.editingSourceId }
                val source = libraryRepository.saveWebDavSource(form)
                _settingsState.update {
                    it.copy(networkSourceSaveRevision = it.networkSourceSaveRevision + 1, message = "已保存 ${source.name}")
                }
                when {
                    previous == null -> activateSource(source)
                    previous.toNetworkForm().copy(name = form.name) != form ||
                        previous.lastCompletedScanAt == AWAITING_RESCAN -> scanSources(listOf(source.id))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = error.message ?: if (save) "保存网络盘失败" else "网络盘连接测试失败"
                _settingsState.update { it.copy(webDavMessage = message, networkRequestFailed = true) }
            } finally {
                _settingsState.update { it.copy(isTestingWebDav = false) }
            }
        }
    }

    private fun stopDatabaseObservers() {
        bookPagingQuery.value = BookPagingQuery(databaseGeneration = databaseGeneration)
        leaveMatch()
        cancelBookWork()
        scanCoordinator.cancel()
        libraryObserveJob?.cancel()
        sourceObserveJob?.cancel()
        directoryObserveJob?.cancel()
        tagObserveJob?.cancel()
        taskObserveJob?.cancel()
        taskCountObserveJob?.cancel()
        closeMatchTaskDetail()
    }

    private suspend fun reloadAfterDatabaseSwap() {
        stopDatabaseObservers()
        databaseGeneration += 1L
        bookPagingQuery.value = BookPagingQuery(
            sortMode = _libraryState.value.bookSortMode,
            databaseGeneration = databaseGeneration
        )
        _bookDetailState.value = BookDetailUiState()
        _matchTaskDetailState.value = MatchTaskDetailUiState()
        _matchState.value = MatchUiState()
        reader.close()
        _libraryState.update {
            it.copy(
                bookCount = 0,
                librarySources = emptyList(),
                sourceScopes = emptyList(),
                currentDirectoryPath = "",
                currentDirectorySourceId = null,
                directoryFolders = emptyList(),
                directoryBooks = emptyList(),
                tagItems = emptyList(),
                matchTasks = emptyList(),
                unqueuedUnmatchedBooks = emptyList(),
                matchTaskFilterCounts = emptyMap(),
                selectedTagKeys = emptySet(),
                searchQuery = ""
            )
        }
        resumeDatabase()
    }

    private fun cleanFileName(
        name: String,
        removeUnderscore: Boolean,
        removeTrailingNumberSuffix: Boolean
    ): String {
        var result = name
            .replace(Regex("\\.(zip|cbz|rar|cbr|7z)$", RegexOption.IGNORE_CASE), "")
            .trim()

        if (removeTrailingNumberSuffix) {
            // 去掉末尾的 (1)、(2)、(123) 等重复编号
            result = result.replace(
                Regex("\\s*\\(\\d+\\)\\s*$"),
                ""
            )
        }

        if (removeUnderscore) {
            // 删除标题中的下划线；例如 a_b 或 a _ b 会变成 a b
            result = result.replace(
                Regex("\\s*_\\s*"),
                " "
            )
        } else {
            result = result.replace("_", " ")
        }

        return result
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun onReaderPageChanged(index: Int) = reader.select(index)

    fun ensureReaderPageLoaded(index: Int) = reader.preview(index)

    fun scanSource(sourceId: String) {
        scanSources(listOf(sourceId))
    }

    fun cancelScan() {
        val progress = _libraryState.value.scanProgress ?: return
        if (progress.stopping) return
        _libraryState.update { it.copy(scanProgress = it.scanProgress?.copy(stopping = true)) }
        scanCoordinator.cancel()
    }

    fun dismissLibraryError() {
        _libraryState.update { it.copy(error = null) }
    }

    private fun scanSources(sourceIds: List<String>) {
        if (_settingsState.value.databaseBusy) return
        val sources = _libraryState.value.librarySources
        fun finish(message: String? = null, error: String? = null) {
            _libraryState.update { it.copy(scanProgress = null, error = error) }
            _settingsState.update { it.copy(message = message, error = null) }
            refreshSourceObservers()
        }

        scanCoordinator.launch(
            sources = sources,
            sourceIds = sourceIds,
            onStarted = {
                clearSettingsMessage()
                _libraryState.update { it.copy(scanProgress = ScanProgress(), error = null) }
            },
            scan = { sourceId ->
                val sourceName = sources.firstOrNull { it.id == sourceId }?.name
                libraryRepository.scanSource(sourceId, remoteArchiveSettings()) { progress ->
                    _libraryState.update { state ->
                        if (state.scanProgress?.stopping == false) {
                            state.copy(scanProgress = progress.copy(sourceName = sourceName))
                        } else state
                    }
                }
            },
            onCompleted = { finish(message = "扫描完成") },
            onCancelled = { finish(message = "已停止扫描") },
            onFailed = { error -> finish(error = error.message ?: "扫描失败") }
        )
    }

    fun openReaderFromMatchTask(
        task: MatchTaskEntity,
        onOpened: () -> Unit
    ) {
        viewModelScope.launch {
            try {
                val book = libraryRepository.getBookByUriString(task.bookUriString)

                if (book == null) {
                    _matchTaskDetailState.update {
                        it.copy(
                            error = "找不到该任务对应的本地文件，可能文件已移动或数据库记录已失效"
                        )
                    }
                    return@launch
                }

                openBook(book)
                onOpened()
            } catch (e: Exception) {
                _matchTaskDetailState.update {
                    it.copy(
                        error = e.message ?: "打开阅读器失败"
                    )
                }
            }
        }
    }

    fun setShowTagNamespacePrefix(show: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_TAG_NAMESPACE_PREFIX, show) }

        _settingsState.update {
            it.copy(showTagNamespacePrefix = show)
        }
    }

    fun setDistinguishGenderTags(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_DISTINGUISH_GENDER_TAGS, enabled) }

        _settingsState.update {
            it.copy(distinguishGenderTags = enabled)
        }

        // 切换合并模式后，原有的性别标签筛选键可能失效，清空筛选并重新统计
        _libraryState.update {
            it.copy(selectedTagKeys = emptySet())
        }
        observeTagItems()
        refreshLibraryBooks()
    }

    fun setAutoMatchSingleResult(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_MATCH_SINGLE_RESULT, enabled) }

        _settingsState.update {
            it.copy(autoMatchSingleResult = enabled)
        }
    }

    fun setAutoMatchSamePageFirst(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_MATCH_SAME_PAGE_FIRST, enabled) }

        _settingsState.update {
            it.copy(autoMatchSamePageFirst = enabled)
        }
    }

    fun setAutoOpenNextReviewTask(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_OPEN_NEXT_REVIEW_TASK, enabled) }

        _settingsState.update {
            it.copy(autoOpenNextReviewTask = enabled)
        }
    }

    fun setAutoMatchExactTitle(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_MATCH_EXACT_TITLE, enabled) }

        _settingsState.update {
            it.copy(autoMatchExactTitle = enabled)
        }
    }

    fun setAutoMatchUniqueSamePage(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_MATCH_UNIQUE_SAME_PAGE, enabled) }

        _settingsState.update {
            it.copy(autoMatchUniqueSamePage = enabled)
        }
    }

    fun setFilteredMatchLanguages(raw: String) {
        val languages = parseFilteredMatchLanguages(raw)

        prefs.edit { putString(KEY_FILTERED_MATCH_LANGUAGES, raw) }

        _settingsState.update {
            it.copy(
                filteredMatchLanguagesText = raw,
                filteredMatchLanguages = languages
            )
        }

        val detailTask = _matchTaskDetailState.value.task
        if (detailTask != null) {
            openMatchTaskDetail(detailTask)
        }
    }

    fun setMatchSearchTimeoutSeconds(value: Int) {
        val fixed = value.coerceIn(10..360)
        prefs.edit { putInt(KEY_MATCH_SEARCH_TIMEOUT_SECONDS, fixed) }
        _settingsState.update { it.copy(matchSearchTimeoutSeconds = fixed) }
    }

    fun setBatchMatchThreads(value: Int) {
        val fixed = value.coerceIn(1..6)
        prefs.edit { putInt(KEY_BATCH_MATCH_THREADS, fixed) }
        _settingsState.update { it.copy(batchMatchThreads = fixed) }
    }

    fun toggleSearchDiagnosticRaw() {
        _matchState.update {
            it.copy(showSearchDiagnosticRaw = !it.showSearchDiagnosticRaw)
        }
    }

    fun setShowRematchButtonInLibrary(show: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_REMATCH_BUTTON_IN_LIBRARY, show) }

        _settingsState.update {
            it.copy(showRematchButtonInLibrary = show)
        }
    }

    fun setOpenBookDirectlyInReader(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_OPEN_BOOK_DIRECTLY_IN_READER, enabled) }

        _settingsState.update {
            it.copy(openBookDirectlyInReader = enabled)
        }
    }

    fun setShowGridCoverPlayButton(show: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_GRID_COVER_PLAY_BUTTON, show) }

        _settingsState.update {
            it.copy(showGridCoverPlayButton = show)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit { putString(KEY_THEME, mode.name) }
        _settingsState.update { it.copy(themeMode = mode) }
    }

    fun setLibraryLayoutMode(mode: LibraryLayoutMode) {
        prefs.edit { putString(KEY_LIBRARY_LAYOUT_MODE, mode.name) }

        _settingsState.update {
            it.copy(libraryLayoutMode = mode)
        }
        observeDirectory()
    }

    fun setLibraryGridColumns(columns: Int) {
        val fixed = columns.coerceIn(2, 6)

        prefs.edit { putInt(KEY_LIBRARY_GRID_COLUMNS, fixed) }

        _settingsState.update {
            it.copy(libraryGridColumns = fixed)
        }
    }

    fun setRemoteArchiveReadMode(mode: RemoteArchiveReadMode) {
        prefs.edit { putString(KEY_REMOTE_ARCHIVE_READ_MODE, mode.name) }
        _settingsState.update { it.copy(remoteArchiveReadMode = mode) }
    }

    fun setRemoteCachePolicy(policy: RemoteCachePolicy) {
        prefs.edit { putString(KEY_REMOTE_CACHE_POLICY, policy.name) }
        _settingsState.update { it.copy(remoteCachePolicy = policy) }
    }

    fun setRemoteCacheLimitMb(value: Int) {
        val fixed = value.coerceIn(128..32768)
        prefs.edit { putInt(KEY_REMOTE_CACHE_LIMIT_MB, fixed) }
        _settingsState.update { it.copy(remoteCacheLimitMb = fixed) }
    }

    fun setRemoteRangeBlockSizeKb(value: Int) {
        val fixed = value.coerceIn(64..4096)
        prefs.edit { putInt(KEY_REMOTE_RANGE_BLOCK_SIZE_KB, fixed) }
        _settingsState.update { it.copy(remoteRangeBlockSizeKb = fixed) }
    }

    fun setAllowBatchRemoteFullDownload(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ALLOW_BATCH_REMOTE_FULL_DOWNLOAD, enabled) }
        _settingsState.update { it.copy(allowBatchRemoteFullDownload = enabled) }
    }

    fun clearRemoteArchiveCache() {
        viewModelScope.launch {
            runCatching { libraryRepository.clearRemoteArchiveCache() }
                .onSuccess {
                    _settingsState.update {
                        it.copy(remoteCacheUsageBytes = 0L, error = null, message = "远程压缩包缓存已清空")
                    }
                }
                .onFailure { error ->
                    _settingsState.update {
                        it.copy(error = error.message ?: "清理远程缓存失败", message = null)
                    }
                }
        }
    }

    private fun refreshRemoteCacheUsage() {
        viewModelScope.launch {
            val bytes = runCatching { libraryRepository.remoteCacheUsageBytes() }.getOrDefault(0L)
            _settingsState.update { it.copy(remoteCacheUsageBytes = bytes) }
        }
    }

    private fun remoteArchiveSettings(): RemoteArchiveSettings {
        val state = _settingsState.value
        return RemoteArchiveSettings(
            readMode = state.remoteArchiveReadMode,
            cachePolicy = state.remoteCachePolicy,
            cacheLimitBytes = state.remoteCacheLimitMb.toLong() * 1024L * 1024L,
            rangeBlockSizeBytes = state.remoteRangeBlockSizeKb * 1024,
            allowBatchFullDownload = state.allowBatchRemoteFullDownload
        )
    }

    private fun readRemoteArchiveReadMode(): RemoteArchiveReadMode = runCatching {
        RemoteArchiveReadMode.valueOf(
            prefs.getString(
                KEY_REMOTE_ARCHIVE_READ_MODE,
                RemoteArchiveReadMode.RangeWithDownloadFallback.name
            ).orEmpty()
        )
    }.getOrDefault(RemoteArchiveReadMode.RangeWithDownloadFallback)

    private fun readRemoteCachePolicy(): RemoteCachePolicy = runCatching {
        RemoteCachePolicy.valueOf(
            prefs.getString(KEY_REMOTE_CACHE_POLICY, RemoteCachePolicy.Lru.name).orEmpty()
        )
    }.getOrDefault(RemoteCachePolicy.Lru)

    private data class BookPagingQuery(
        val enabled: Boolean = false,
        val sourceIds: List<String> = emptyList(),
        val tagKeys: Set<String> = emptySet(),
        val searchQuery: String = "",
        val sortMode: BookSortMode = BookSortMode.NameAsc,
        val databaseGeneration: Long = 0L
    )

    companion object {
        private const val KEY_FOLDER_URI = "folder_uri"
        private const val KEY_SELECTED_SOURCE_SCOPE = "selected_source_scope"
        private const val KEY_SHOW_TAG_NAMESPACE_PREFIX = "show_tag_namespace_prefix"
        private const val KEY_DISTINGUISH_GENDER_TAGS = "distinguish_gender_tags"
        private const val KEY_REMOVE_UNDERSCORE_IN_MATCH_TITLE = "remove_underscore_in_match_title"
        private const val KEY_REMOVE_TRAILING_NUMBER_SUFFIX_IN_MATCH_TITLE = "remove_trailing_number_suffix_in_match_title"
        private const val KEY_AUTO_MATCH_SINGLE_RESULT = "auto_match_single_result"
        private const val KEY_AUTO_MATCH_SAME_PAGE_FIRST = "auto_match_same_page_first"
        private const val KEY_AUTO_OPEN_NEXT_REVIEW_TASK = "auto_open_next_review_task"
        private const val KEY_AUTO_MATCH_EXACT_TITLE = "auto_match_exact_title"
        private const val KEY_AUTO_MATCH_UNIQUE_SAME_PAGE = "auto_match_unique_same_page"
        private const val KEY_SHOW_REMATCH_BUTTON_IN_LIBRARY = "show_rematch_button_in_library"
        private const val KEY_OPEN_BOOK_DIRECTLY_IN_READER = "open_book_directly_in_reader"
        private const val KEY_SHOW_GRID_COVER_PLAY_BUTTON = "show_grid_cover_play_button"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LIBRARY_LAYOUT_MODE = "library_layout_mode"
        private const val KEY_LIBRARY_GRID_COLUMNS = "library_grid_columns"
        private const val KEY_BOOK_SORT_MODE = "book_sort_mode"
        private const val KEY_LOCAL_ARCHIVE_AVAILABILITY_CHECK_V3 = "local_archive_availability_check_v3"
        private const val KEY_REMOTE_ARCHIVE_READ_MODE = "remote_archive_read_mode"
        private const val KEY_REMOTE_CACHE_POLICY = "remote_cache_policy"
        private const val KEY_REMOTE_CACHE_LIMIT_MB = "remote_cache_limit_mb"
        private const val KEY_REMOTE_RANGE_BLOCK_SIZE_KB = "remote_range_block_size_kb"
        private const val KEY_ALLOW_BATCH_REMOTE_FULL_DOWNLOAD = "allow_batch_remote_full_download"
        private const val KEY_FILTERED_MATCH_LANGUAGES = "filtered_match_languages"
        private const val KEY_MATCH_SEARCH_TIMEOUT_SECONDS = "match_search_timeout_seconds"
        private const val DEFAULT_MATCH_SEARCH_TIMEOUT_SECONDS = 30
        private const val MIN_MATCH_SEARCH_TIMEOUT_SECONDS = 10
        private const val MAX_MATCH_SEARCH_TIMEOUT_SECONDS = 360
        private const val KEY_BATCH_MATCH_THREADS = "batch_match_threads"
        private const val DEFAULT_BATCH_MATCH_THREADS = 1
        private const val MIN_BATCH_MATCH_THREADS = 1
        private const val MAX_BATCH_MATCH_THREADS = 6
    }
}
