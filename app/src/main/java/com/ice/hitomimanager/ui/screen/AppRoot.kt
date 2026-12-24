package com.ice.hitomimanager.ui.screen

import com.ice.hitomimanager.SettingsUiState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.paging.compose.collectAsLazyPagingItems
import com.ice.hitomimanager.AppViewModel
import com.ice.hitomimanager.data.model.HomeTab
import com.ice.hitomimanager.data.model.MatchTaskStatus

private object Routes {
    const val Library = "library"
    const val Detail = "detail"
    const val Reader = "reader"
    const val Match = "match"
    const val Settings = "settings"
    const val MatchTaskDetail = "match_task_detail"
    const val HitomiWebView = "hitomi_web_view"
}

@Composable
fun AppRoot(
    viewModel: AppViewModel,
    settingsState: SettingsUiState
) {
    val navController = rememberNavController()
    var addSourceOnEntry by rememberSaveable { mutableStateOf(false) }

    val libraryState by viewModel.libraryState.collectAsStateWithLifecycle()
    val detailState by viewModel.bookDetailState.collectAsStateWithLifecycle()
    val readerState by viewModel.readerState.collectAsStateWithLifecycle()
    val matchState by viewModel.matchState.collectAsStateWithLifecycle()
    val hitomiWebViewState by viewModel.hitomiWebViewState.collectAsStateWithLifecycle()
    val matchTaskDetailState by viewModel.matchTaskDetailState.collectAsStateWithLifecycle()
    val libraryBooks = viewModel.libraryBooks.collectAsLazyPagingItems()
    var pendingDetailBookUri by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    var highlightedBookUri by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    var readerOpenedFromLibrary by rememberSaveable {
        mutableStateOf(false)
    }

    NavHost(
        navController = navController,
        startDestination = Routes.Library,
        enterTransition = {
            slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.Left,
                animationSpec = tween(260)
            )
        },
        exitTransition = {
            slideOutOfContainer(
                AnimatedContentTransitionScope.SlideDirection.Left,
                animationSpec = tween(260)
            )
        },
        popEnterTransition = {
            slideIntoContainer(
                AnimatedContentTransitionScope.SlideDirection.Right,
                animationSpec = tween(260)
            )
        },
        popExitTransition = {
            slideOutOfContainer(
                AnimatedContentTransitionScope.SlideDirection.Right,
                animationSpec = tween(260)
            )
        }
    ) {
        composable(Routes.Library) {
            LibraryScreen(
                books = libraryBooks,
                distinguishGenderTags = settingsState.distinguishGenderTags,
                state = libraryState,
                showTagNamespacePrefix = settingsState.showTagNamespacePrefix,
                onHomeTabChange = viewModel::setHomeTab,
                onSourceScopeChange = viewModel::selectSourceScope,
                onOpenDirectory = viewModel::openDirectory,
                onDirectoryUp = viewModel::navigateDirectoryUp,
                onCancelScan = viewModel::cancelScan,
                onDismissError = viewModel::dismissLibraryError,
                onRescan = viewModel::rescan,
                onAddSource = {
                    addSourceOnEntry = true
                    navController.navigate(Routes.Settings)
                },
                onOpenSettings = {
                    navController.navigate(Routes.Settings)
                },
                onToggleTag = viewModel::toggleTagFilter,
                onClearTagFilters = viewModel::clearTagFilters,
                onTagSortModeChange = viewModel::setTagSortMode,
                onSearchQueryChange = viewModel::updateSearchQuery,
                onClearSearch = viewModel::clearSearchQuery,
                onMatchTaskFilterChange = viewModel::setMatchTaskFilter,
                onRetryFailedMatchTasks = viewModel::retryFailedMatchTasks,
                showRematchButtonInLibrary = settingsState.showRematchButtonInLibrary,
                showGridCoverPlayButton = settingsState.showGridCoverPlayButton,
                onRetryFailedExceptNoCandidates = viewModel::retryFailedMatchTasksExceptNoCandidates,
                onStartBatchMatch = viewModel::startBatchMatchUnmatched,
                onToggleTaskSkip = viewModel::toggleTaskSkip,
                onSkipUnqueuedBook = viewModel::skipUnqueuedBook,
                onRetryMatchTask = viewModel::retryFailedMatchTask,
                libraryLayoutMode = settingsState.libraryLayoutMode,
                libraryGridColumns = settingsState.libraryGridColumns,
                onLayoutModeChange = viewModel::setLibraryLayoutMode,
                onBookSortModeChange = viewModel::setBookSortMode,
                onTagFilterTabChange = viewModel::setTagFilterTab,
                highlightedBookUri = highlightedBookUri,
                onHighlightedBookConsumed = {
                    highlightedBookUri = null
                },
                onOpenMatchTask = { task ->
                    if (task.status == MatchTaskStatus.Failed) {
                        viewModel.startMatchFromTask(task)
                        navController.navigate(Routes.Match)
                    } else {
                        viewModel.openMatchTaskDetail(task)
                        navController.navigate(Routes.MatchTaskDetail)
                    }
                },
                onOpenBook = { book ->
                    pendingDetailBookUri = book.uriString
                    if (settingsState.openBookDirectlyInReader) {
                        readerOpenedFromLibrary = true
                        viewModel.openBook(book)
                        navController.navigate(Routes.Reader)
                    } else {
                        readerOpenedFromLibrary = false
                        viewModel.openBookDetail(book)
                        navController.navigate(Routes.Detail)
                    }
                },
                onReadBook = { book ->
                    pendingDetailBookUri = book.uriString
                    readerOpenedFromLibrary = true
                    viewModel.openBook(book)
                    navController.navigate(Routes.Reader)
                },
                onBookVisible = viewModel::ensureBookCover,
                onMatchBook = { book ->
                    viewModel.startMatch(book)
                    navController.navigate(Routes.Match)
                },
            )
        }

        composable(Routes.Detail) {
            fun backToLibraryWithHighlight() {
                viewModel.stopBookDetail()
                highlightedBookUri = detailState.book?.uriString ?: pendingDetailBookUri
                pendingDetailBookUri = null
                navController.popBackStack()
            }

            BackHandler {
                backToLibraryWithHighlight()
            }

            BookDetailScreen(
                state = detailState,
                showTagNamespacePrefix = settingsState.showTagNamespacePrefix,
                distinguishGenderTags = settingsState.distinguishGenderTags,
                onBack = {
                    backToLibraryWithHighlight()
                },
                onRead = { book ->
                    readerOpenedFromLibrary = false
                    viewModel.openBook(book)
                    navController.navigate(Routes.Reader)
                },
                onMatch = { book ->
                    viewModel.startMatch(book)
                    navController.navigate(Routes.Match)
                },
                onTagClick = { tag ->
                    viewModel.stopBookDetail()
                    pendingDetailBookUri = null
                    viewModel.applyTagFilter(tag)
                    navController.popBackStack(
                        route = Routes.Library,
                        inclusive = false
                    )
                }
            )
        }

        composable(Routes.Reader) {
            ReaderScreen(
                state = readerState,
                onBack = {
                    if (readerOpenedFromLibrary) {
                        highlightedBookUri = readerState.book?.uriString ?: pendingDetailBookUri
                        pendingDetailBookUri = null
                    }
                    readerOpenedFromLibrary = false
                    viewModel.closeReader()
                    navController.popBackStack()
                },
                onPageChanged = viewModel::onReaderPageChanged,
                onPagePreviewRequested = viewModel::ensureReaderPageLoaded,
                onBackToDetail = {
                    val book = readerState.book
                    viewModel.closeReader()
                    if (readerOpenedFromLibrary && book != null) {
                        pendingDetailBookUri = book.uriString
                        readerOpenedFromLibrary = false
                        viewModel.openBookDetail(book)
                        navController.navigate(Routes.Detail) {
                            popUpTo(Routes.Reader) {
                                inclusive = true
                            }
                        }
                    } else {
                        if (readerOpenedFromLibrary) {
                            highlightedBookUri = book?.uriString ?: pendingDetailBookUri
                            pendingDetailBookUri = null
                        }
                        readerOpenedFromLibrary = false
                        navController.popBackStack()
                    }
                },
                onRetry = {
                    readerState.book?.let(viewModel::openBook)
                }
            )
        }

        composable(Routes.Match) {
            fun leaveMatch() {
                viewModel.leaveMatch()
                navController.popBackStack()
            }
            BackHandler(onBack = ::leaveMatch)
            MatchScreen(
                state = matchState,
                onBack = ::leaveMatch,
                onQueryChange = viewModel::updateMatchQuery,
                onSearch = viewModel::searchMatch,
                onIdMatch = viewModel::matchById,
                onOpenSearchWebView = {
                    if (viewModel.openHitomiSearchWebView()) {
                        navController.navigate(Routes.HitomiWebView)
                    }
                },
                onToggleSearchDiagnosticRaw = viewModel::toggleSearchDiagnosticRaw,
                onRead = {
                    readerOpenedFromLibrary = false
                    val book = matchState.book
                    if (book != null) {
                        viewModel.openBook(book)
                        navController.navigate(Routes.Reader)
                    }
                },
                onBind = { meta ->
                    viewModel.bindMatch(meta) {
                        navController.popBackStack()
                    }
                }
            )
        }

        composable(Routes.HitomiWebView) {
            HitomiWebViewScreen(
                state = hitomiWebViewState,
                onBack = {
                    navController.popBackStack()
                }
            )
        }

        composable(Routes.Settings) {
            SettingsScreen(
                state = settingsState,
                scanProgress = libraryState.scanProgress,
                libraryError = libraryState.error,
                scopeLabel = libraryState.sourceScopes.firstOrNull {
                    it.key == libraryState.selectedSourceScopeKey
                }?.label ?: "全部",
                onMessageShown = viewModel::clearSettingsMessage,
                onThemeChange = viewModel::setThemeMode,
                addSourceOnEntry = addSourceOnEntry,
                onAddSourceShown = { addSourceOnEntry = false },
                isBatchMatching = libraryState.isBatchMatching,
                onCancelScan = viewModel::cancelScan,
                onDismissError = viewModel::dismissLibraryError,
                onRescan = viewModel::rescan,
                onBack = {
                    navController.popBackStack()
                },
                onFolderPicked = viewModel::onFolderPicked,
                onRenameSource = viewModel::renameSource,
                onDeleteSource = viewModel::removeSourceConfiguration,
                onScanSource = viewModel::scanSource,
                onSaveWebDavSource = viewModel::saveWebDavSource,
                onTestWebDavSource = viewModel::testWebDavSource,
                onShowTagNamespacePrefixChange = viewModel::setShowTagNamespacePrefix,
                onDistinguishGenderTagsChange = viewModel::setDistinguishGenderTags,
                onRemoveUnderscoreInMatchTitleChange = viewModel::setRemoveUnderscoreInMatchTitle,
                onRemoveTrailingNumberSuffixInMatchTitleChange = viewModel::setRemoveTrailingNumberSuffixInMatchTitle,
                onAutoMatchExactTitleChange = viewModel::setAutoMatchExactTitle,
                onAutoMatchUniqueSamePageChange = viewModel::setAutoMatchUniqueSamePage,
                onAutoMatchSingleResultChange = viewModel::setAutoMatchSingleResult,
                onAutoMatchSamePageFirstChange = viewModel::setAutoMatchSamePageFirst,
                onAutoOpenNextReviewTaskChange = viewModel::setAutoOpenNextReviewTask,
                onStartBatchMatch = {
                    viewModel.setHomeTab(HomeTab.Tasks)
                    viewModel.startBatchMatchUnmatched()
                    navController.popBackStack()
                },
                onClearDatabase = viewModel::clearDatabase,
                onExportDatabasePicked = viewModel::exportDatabase,
                onImportDatabasePicked = viewModel::importDatabase,
                onCleanupMissingRecords = viewModel::cleanupOrphanedRecords,
                onShowRematchButtonInLibraryChange = viewModel::setShowRematchButtonInLibrary,
                onOpenBookDirectlyInReaderChange = viewModel::setOpenBookDirectlyInReader,
                onShowGridCoverPlayButtonChange = viewModel::setShowGridCoverPlayButton,
                onLibraryLayoutModeChange = viewModel::setLibraryLayoutMode,
                onLibraryGridColumnsChange = viewModel::setLibraryGridColumns,
                onFilteredMatchLanguagesChange = viewModel::setFilteredMatchLanguages,
                onMatchSearchTimeoutSecondsChange = viewModel::setMatchSearchTimeoutSeconds,
                onBatchMatchThreadsChange = viewModel::setBatchMatchThreads,
                onRemoteArchiveReadModeChange = viewModel::setRemoteArchiveReadMode,
                onRemoteCachePolicyChange = viewModel::setRemoteCachePolicy,
                onRemoteCacheLimitMbChange = viewModel::setRemoteCacheLimitMb,
                onRemoteRangeBlockSizeKbChange = viewModel::setRemoteRangeBlockSizeKb,
                onAllowBatchRemoteFullDownloadChange = viewModel::setAllowBatchRemoteFullDownload,
                onClearRemoteArchiveCache = viewModel::clearRemoteArchiveCache,
                onOpenTasks = {
                    viewModel.setHomeTab(HomeTab.Tasks)
                    navController.popBackStack()
                }
            )
        }

        composable(Routes.MatchTaskDetail) {
            fun leaveTask() {
                viewModel.closeMatchTaskDetail()
                navController.popBackStack()
            }
            BackHandler(onBack = ::leaveTask)
            MatchTaskDetailScreen(
                state = matchTaskDetailState,
                onBack = ::leaveTask,
                onBindCandidate = { candidate ->
                    viewModel.bindMatchTaskCandidate(candidate) { nextTask ->
                        if (nextTask != null) {
                            viewModel.openMatchTaskDetail(nextTask)
                        }
                    }
                },
                onOpenMatchPage = { task ->
                    viewModel.startMatchFromTask(task)
                    navController.navigate(Routes.Match)
                },
                onPreviewTask = { task ->
                    readerOpenedFromLibrary = false
                    viewModel.openReaderFromMatchTask(task) { navController.navigate(Routes.Reader) }
                },
                onToggleTaskSkip = viewModel::toggleTaskSkip,
                onAdjacent = { viewModel.openAdjacentMatchTask(it) }
            )
        }
    }
}
