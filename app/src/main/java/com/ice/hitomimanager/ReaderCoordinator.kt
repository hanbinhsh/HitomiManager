package com.ice.hitomimanager

import com.ice.hitomimanager.data.model.BookItem
import com.ice.hitomimanager.data.model.RemoteArchiveSettings
import com.ice.hitomimanager.data.repository.LibraryRepository
import com.ice.hitomimanager.domain.reader.ComicArchiveSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A page job can never outlive the archive it reads. All UI changes run on Main. */
internal class ReaderCoordinator(
    private val scope: CoroutineScope,
    private val repository: LibraryRepository
) {
    private val mutableState = MutableStateFlow(ReaderUiState())
    val state = mutableState.asStateFlow()
    private var openJob: Job? = null
    private var reader: ActiveReader? = null

    fun open(book: BookItem, settings: RemoteArchiveSettings) {
        close()
        mutableState.value = ReaderUiState(book = book, isOpening = true)
        openJob = scope.launch {
            try {
                repository.withArchive(
                    book, settings, allowFullDownload = true,
                    onProgress = { progress ->
                        mutableState.update { if (isActive) it.copy(remoteProgress = progress) else it }
                    }
                ) { session ->
                    val pages = session.listPages()
                    check(pages.isNotEmpty()) { "压缩包内没有找到可阅读图片" }
                    withContext(Dispatchers.Main.immediate) {
                        mutableState.value = ReaderUiState(book = book, pages = pages)
                        reader = ActiveReader(this, session)
                        select(0)
                        awaitCancellation()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                reader = null
                mutableState.value = ReaderUiState(book = book, error = error.message ?: "打开失败")
            }
        }
    }

    fun select(page: Int) {
        if (page !in state.value.pages.indices) return
        if (page != state.value.pageIndex) {
            mutableState.update { it.copy(pageIndex = page, error = null) }
        }
        reader?.let { active ->
            active.load(page)
            if (page in state.value.pageFiles) active.prefetch(page)
        }
    }

    fun preview(page: Int) {
        reader?.load(page)
    }

    fun close() {
        reader = null
        openJob?.cancel()
        openJob = null
        mutableState.value = ReaderUiState()
    }

    private inner class ActiveReader(
        val sessionScope: CoroutineScope,
        val session: ComicArchiveSession
    ) {
        fun prefetch(page: Int) {
            load(page + 1)
            load(page - 1)
            load(page + 2)
        }

        fun load(page: Int) {
            val current = state.value
            val name = current.pages.getOrNull(page) ?: return
            if (page in current.loadingPageIndices || page in current.pageFiles) return
            mutableState.update {
                it.copy(
                    loadingPageIndices = it.loadingPageIndices + page,
                    error = if (page == it.pageIndex) null else it.error
                )
            }
            sessionScope.launch {
                try {
                    val image = session.extractPage(name, page) ?: error("压缩包中找不到该页")
                    ensureActive()
                    mutableState.update {
                        it.copy(
                            pageFiles = it.pageFiles + (page to image.file),
                            pageInfos = it.pageInfos + (page to image.info),
                            loadingPageIndices = it.loadingPageIndices - page
                        )
                    }
                    if (page == state.value.pageIndex) prefetch(page)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    ensureActive()
                    mutableState.update {
                        it.copy(
                            loadingPageIndices = it.loadingPageIndices - page,
                            error = if (page == it.pageIndex) error.message ?: "页面读取失败" else it.error
                        )
                    }
                }
            }
        }
    }
}
