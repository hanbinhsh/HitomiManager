package com.ice.hitomimanager.domain.scanner

import kotlinx.coroutines.isActive
import com.ice.hitomimanager.data.model.LibrarySource
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class LibraryScanCoordinator(
    private val scope: CoroutineScope
) {
    private var job: Job? = null

    fun launch(
        sources: List<LibrarySource>,
        sourceIds: List<String>,
        onStarted: () -> Unit,
        scan: suspend (String) -> Unit,
        onCompleted: () -> Unit,
        onCancelled: () -> Unit,
        onFailed: (Throwable) -> Unit
    ) {
        if (job?.isCompleted == false) return
        job = scope.launch {
            onStarted()
            try {
                scanEach(sources, sourceIds, scan)
                coroutineContext.ensureActive()
                onCompleted()
            } catch (error: CancellationException) {
                if (scope.isActive) onCancelled()
                throw error
            } catch (error: Exception) {
                onFailed(error)
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }
}

internal suspend fun scanEach(
    sources: List<LibrarySource>,
    sourceIds: List<String>,
    scan: suspend (String) -> Unit
) {
    val names = sources.associate { it.id to it.name }
    val targets = sourceIds.ifEmpty { names.keys.toList() }.distinct()
    check(targets.isNotEmpty()) { "请先添加目录" }
    val failures = mutableListOf<String>()
    for (id in targets) {
        coroutineContext.ensureActive()
        try {
            scan(id)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            coroutineContext.ensureActive()
            failures += "${names[id] ?: "目录"}：${error.message ?: "扫描失败"}"
        }
    }
    if (failures.isNotEmpty()) error(failures.joinToString("\n"))
}
