package com.ice.hitomimanager.ui.screen

import androidx.core.net.toUri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Link
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.ice.hitomimanager.data.model.BookItem
import java.io.File

@Composable
internal fun MediaCover(path: String?, title: String, modifier: Modifier, grid: Boolean = false) {
    val model = remember(path) {
        when {
            path.isNullOrBlank() -> null
            path.startsWith("content://", true) || path.startsWith("file://", true) -> path.toUri()
            else -> File(path)
        }
    }
    var failed by remember(model) { mutableStateOf(false) }
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (model == null || failed) {
            Text(
                if (grid) title else "无封面",
                modifier = Modifier.padding(4.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (grid) 4 else 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { if (failed) failed = false },
                onError = { if (!failed) failed = true }
            )
        }
    }
}

@Composable
internal fun animatedHighlightColor(highlighted: Boolean, overlay: Boolean = false): Color {
    val active = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (overlay) 0.58f else 1f)
    return animateColorAsState(
        targetValue = if (highlighted) active else Color.Transparent,
        animationSpec = tween(450),
        label = "returnHighlight"
    ).value
}

@Composable
internal fun MediaListRow(
    path: String?,
    title: String,
    info: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    compactPreview: Boolean = false,
    details: @Composable (() -> Unit)? = null,
    actions: @Composable (() -> Unit)? = null
) {
    val density = LocalDensity.current
    val compact = LocalWindowInfo.current.containerSize.width < with(density) { 350.dp.roundToPx() } ||
        density.fontScale >= 1.2f
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(animatedHighlightColor(highlighted))
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = if (actions == null) 16.dp else 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)
    ) {
        MediaCover(path, title, Modifier.width(if (compact || compactPreview) 52.dp else 64.dp).aspectRatio(0.7f))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (compact) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
            if (info.isNotEmpty()) Text(
                info,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            details?.invoke()
        }
        actions?.invoke()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaAction(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        FilledTonalIconButton(onClick = onClick, enabled = enabled,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        ) {
            Icon(icon, label, Modifier.size(21.dp))
        }
    }
}

@Composable
internal fun MatchAction(matched: Boolean, onClick: () -> Unit) {
    if (matched) MediaAction("重新匹配", Icons.Default.Refresh, onClick = onClick)
    else MediaAction("匹配", Icons.Default.Link, onClick = onClick)
}

@Composable
internal fun BoxScope.CoverShortcut(onClick: () -> Unit) {
    FilledIconButton(
        modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp),
        onClick = onClick,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f),
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    ) {
        Icon(Icons.Default.PlayArrow, "直接阅读", Modifier.size(21.dp))
    }
}

internal fun bookInfo(book: BookItem): String {
    val pages = book.localPageCount?.takeIf { it > 0 } ?: book.pageCount
    return listOfNotNull(
        if (book.sourceGalleryId.isNullOrBlank()) "未匹配" else book.language,
        book.type ?: book.displayName.substringAfterLast('.', "").uppercase().takeIf { it.isNotBlank() },
        pages?.let { "$it 页" },
        book.sourceGalleryId?.let { "ID:$it" }
    ).joinToString(" · ")
}
