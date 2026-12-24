package com.ice.hitomimanager.ui.screen

import androidx.compose.runtime.remember
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ice.hitomimanager.BookDetailUiState
import com.ice.hitomimanager.data.local.entity.TagEntity
import com.ice.hitomimanager.data.model.BookItem
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.ui.platform.LocalContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BookDetailScreen(
    state: BookDetailUiState,
    showTagNamespacePrefix: Boolean,
    distinguishGenderTags: Boolean = true,
    onBack: () -> Unit,
    onRead: (BookItem) -> Unit,
    onMatch: (BookItem) -> Unit,
    onTagClick: (TagEntity) -> Unit
) {
    val book = state.book
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                title = {
                    Text("作品详情")
                }
            )
        }
    ) { paddingValues ->
        if (book == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                Text("未选择作品")
            }
            return@Scaffold
        }

        val swipeThreshold = with(LocalDensity.current) { 72.dp.toPx() }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .pointerInput(book, swipeThreshold) {
                    var totalDrag = 0f
                    val threshold = swipeThreshold

                    detectHorizontalDragGestures(
                        onDragStart = {
                            totalDrag = 0f
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            totalDrag += dragAmount
                        },
                        onDragEnd = {
                            when {
                                // 从左侧向右侧滑：返回书架
                                totalDrag > threshold -> {
                                    onBack()
                                }

                                // 从右侧向左侧滑：开始阅读第一页
                                totalDrag < -threshold -> {
                                    onRead(book)
                                }
                            }

                            totalDrag = 0f
                        },
                        onDragCancel = {
                            totalDrag = 0f
                        }
                    )
                }
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HeaderCard(
                book = book
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MediaAction("开始阅读", Icons.Filled.PlayArrow) { onRead(book) }
                if (book.sourceGalleryId.isNullOrBlank()) {
                    FilledTonalButton(onClick = { onMatch(book) }) { Text("匹配元数据") }
                } else {
                    MatchAction(matched = true) { onMatch(book) }
                    MediaAction("在浏览器中打开", Icons.Filled.Public) {
                        context.openMediaWebsite(book.sourceGalleryId)
                    }
                }
            }

            InfoSection(
                book = book,
                onTagClick = onTagClick
            )

            val groups = remember(state.tags) { state.tags.groupBy { it.namespace } }
            for ((key, title) in tagGroupLabels) {
                val entries = groups[key].orEmpty()
                if (entries.isNotEmpty()) {
                    TagSection(title, entries, showTagNamespacePrefix, distinguishGenderTags, onTagClick)
                }
            }
            val otherTags = remember(state.tags) {
                state.tags.filterNot { it.namespace in tagGroupLabels || it.namespace == "language" || it.namespace == "type" }
            }
            if (otherTags.isNotEmpty()) {
                TagSection("标签", otherTags, showTagNamespacePrefix, distinguishGenderTags, onTagClick)
            }
        }
    }
}

private val tagGroupLabels = linkedMapOf(
    "artist" to "作者", "group" to "社团", "series" to "系列", "character" to "角色"
)

@Composable
private fun HeaderCard(
    book: BookItem
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            MediaCover(
                book.coverFilePath, book.displayName,
                Modifier.fillMaxWidth(0.32f).aspectRatio(0.7f)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val title = book.title?.takeIf { it.isNotBlank() } ?: book.displayName
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
                book.japaneseTitle?.takeIf { it.isNotBlank() && it != title }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = listOfNotNull(
                        book.displayName.substringAfterLast('.', "").uppercase().ifBlank { null },
                        book.fileSize.takeIf { it > 0L }?.let(::formatBytes),
                        book.localPageCount?.let { "$it 页" }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun InfoSection(
    book: BookItem,
    onTagClick: (TagEntity) -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "基础信息",
                style = MaterialTheme.typography.titleSmall
            )

            InfoLine("匹配状态", when (book.matchStatus) {
                "manual_matched" -> "手动匹配"
                "auto_matched" -> "自动匹配"
                else -> if (book.sourceGalleryId.isNullOrBlank()) "未匹配" else "已匹配"
            })
            val path = book.relativePath?.takeIf { it.isNotBlank() } ?: book.displayName
            InfoLine("文件", path)
            InfoLine("本地页数", book.localPageCount?.toString() ?: "尚未读取")
            if (!book.sourceGalleryId.isNullOrBlank()) {
                InfoLine("远程页数", book.pageCount?.toString() ?: "未知")
                InfoLine("Gallery ID", book.sourceGalleryId)
                InfoFacetLine("语言", "language", book.language, onTagClick)
                InfoFacetLine("类型", "type", book.type, onTagClick)
            }
        }
    }
}

@Composable
private fun InfoLine(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "$label：",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp)
        )

        SelectionContainer(Modifier.weight(1f)) { Text(value) }
    }
}

@Composable
private fun InfoFacetLine(
    label: String,
    namespace: String,
    value: String?,
    onTagClick: (TagEntity) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label：",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp)
        )

        if (value.isNullOrBlank()) {
            Text(
                text = "未知",
                modifier = Modifier.weight(1f)
            )
        } else {
            FilterOption(value, selected = false) {
                onTagClick(TagEntity(
                    key = "${namespace.lowercase()}:${value.lowercase()}",
                    namespace = namespace,
                    name = value
                ))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSection(
    title: String,
    tags: List<TagEntity>,
    showTagNamespacePrefix: Boolean,
    distinguishGenderTags: Boolean,
    onTagClick: (TagEntity) -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier.padding(CompactTagCardPadding),
            verticalArrangement = Arrangement.spacedBy(CompactTagSectionGap)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CompactTagHorizontalGap),
                verticalArrangement = Arrangement.spacedBy(CompactTagVerticalGap)
            ) {
                tags.forEach { tag ->
                    CompactAssistTagChip(
                        tag = tag,
                        showTagNamespacePrefix = showTagNamespacePrefix,
                        distinguishGenderTags = distinguishGenderTags,
                        onTagClick = onTagClick
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactAssistTagChip(
    tag: TagEntity,
    showTagNamespacePrefix: Boolean,
    distinguishGenderTags: Boolean,
    onTagClick: (TagEntity) -> Unit
) {
    FilterOption(
        text = formatTagLabel(
            tag = tag,
            showNamespace = showTagNamespacePrefix,
            distinguishGenderTags = distinguishGenderTags
        ),
        selected = false
    ) { onTagClick(tag) }
}

private val CompactTagHorizontalGap = 6.dp
private val CompactTagVerticalGap = 3.dp
private val CompactTagSectionGap = 8.dp
private val CompactTagCardPadding = 12.dp
