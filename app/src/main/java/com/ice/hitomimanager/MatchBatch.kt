package com.ice.hitomimanager

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

data class BatchProgress(
    val title: String,
    val total: Int = 0,
    val completed: Int = 0,
    val exceptions: Int = 0
)

// Keep only the configured number of workers alive, even for a library of thousands.
internal suspend fun <T> processBatch(
    items: List<T>,
    parallelism: Int,
    onItemFinished: (Exception?) -> Unit,
    process: suspend (T) -> Unit
) = coroutineScope {
    require(parallelism > 0)
    val next = AtomicInteger()
    repeat(minOf(items.size, parallelism)) {
        launch {
            while (true) {
                ensureActive()
                val index = next.getAndIncrement()
                if (index >= items.size) break
                val failure = try {
                    process(items[index])
                    null
                } catch (error: Exception) {
                    // Isolate a single request's timeout, but never consume parent cancellation.
                    ensureActive()
                    error
                }
                onItemFinished(failure)
            }
        }
    }
}
