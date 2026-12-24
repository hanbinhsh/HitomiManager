package com.ice.hitomimanager.ui.screen

import androidx.core.net.toUri
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun Context.openMediaWebsite(id: String) {
    openWebsite("https://hitomi.la/galleries/${Uri.encode(id)}.html")
}

internal fun Context.openWebsite(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, "无法打开浏览器，请检查权限", Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun MatchPreview(path: String?, title: String, localInfo: String, subtitle: String?) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MediaCover(path, title, Modifier.width(60.dp).aspectRatio(0.7f))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(localInfo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun MatchCandidateRow(
    id: String,
    title: String,
    japaneseTitle: String?,
    language: String?,
    type: String?,
    date: String?,
    localPageCount: Int?,
    pageCount: Int,
    selected: Boolean = false,
    enabled: Boolean,
    onBind: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val info = listOfNotNull(language, type, date)
    val local = localPageCount?.takeIf { it > 0 }
    val remote = pageCount.takeIf { it > 0 }
    val matched = if (local == null || remote == null) null else local == remote
    val comparison = when (matched) {
        true -> "页数一致 · $remote 页"
        false -> "页数不一致 · 本地 $local / 候选 $remote 页"
        null -> remote?.let { "候选 $it 页" } ?: "候选页数未知"
    }
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) colors.secondaryContainer.copy(alpha = 0.35f) else colors.surface)
            .clickable(enabled = enabled, onClick = onBind)
            .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title.ifBlank { id }, style = MaterialTheme.typography.titleSmall,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (!japaneseTitle.isNullOrBlank() && japaneseTitle != title) {
                Text(japaneseTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Text((info.filter(String::isNotBlank) + "ID: $id").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Text(comparison, style = MaterialTheme.typography.labelMedium, color = when (matched) {
                true -> colors.primary
                false -> colors.error
                null -> colors.onSurfaceVariant
            })
            if (selected) Text("已选择", style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = { context.openMediaWebsite(id) }) {
                Icon(Icons.Default.Public, "在浏览器中打开", Modifier.size(21.dp))
            }
            MediaAction("绑定", Icons.Default.Check, enabled, onBind)
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = 0.55f))
}
