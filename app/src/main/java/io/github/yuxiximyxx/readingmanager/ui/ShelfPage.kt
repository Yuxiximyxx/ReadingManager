package io.github.yuxiximyxx.readingmanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kyant.backdrop.backdrops.LayerBackdrop
import io.github.yuxiximyxx.readingmanager.common.BookEntry
import io.github.yuxiximyxx.readingmanager.common.ReadGroup
import io.github.yuxiximyxx.readingmanager.common.ShelfSnapshot
import io.github.yuxiximyxx.readingmanager.common.readGroup
import io.github.yuxiximyxx.readingmanager.data.ShelfRepository
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 顶栏内分组筛选行的定高：顶栏柱实测带高与内容留白共用同一个数。 */
private val FILTER_ROW_HEIGHT = 48.dp

/** 最后阅读时间的相对表述。 */
internal fun relTime(ts: Long): String {
    if (ts <= 0) return ""
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        diff < 172_800_000 -> "昨天 " + SimpleDateFormat("HH:mm", Locale.US).format(Date(ts))
        else -> SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(ts))
    }
}

@Composable
fun ShelfPage(
    backdrop: LayerBackdrop,
    shelf: ShelfSnapshot?,
    storageGranted: Boolean,
    onRefresh: () -> Unit,
    onOpenBook: (BookEntry) -> Unit,
    onGrantStorage: () -> Unit,
    bottomPadding: Dp,
) {
    // 分组筛选（全部/在读/已读/未读）：只过滤管理器侧展示，
    // 判据走 BookEntry.readGroup() 的统一进度字段，来源无关。
    // v0.4.0 起筛选行挪进顶栏层（标题行之下、渐进模糊带之内）：
    // RmTopChrome 的顶栏柱高度是实测驱动模糊带高的，把筛选行放进
    // 顶栏柱，带高自动跟随；内容区顶部留白相应补一行高（48dp）。
    var filterIndex by rememberSaveable { mutableIntStateOf(0) }
    val filterGroup = ReadGroup.entries.getOrElse(filterIndex) { ReadGroup.ALL }
    val counts = shelf?.books?.groupingBy { it.readGroup() }?.eachCount() ?: emptyMap()
    val filterVisible = shelf != null && shelf.books.isNotEmpty()
    RmTopChrome(
        backdrop = backdrop,
        topBar = {
            Column {
                RmTopBar(title = "书架", backdrop = backdrop) {
                    GlassCircleButton(
                        backdrop = backdrop,
                        icon = IconRefresh,
                        description = "刷新书架",
                        onClick = onRefresh,
                    )
                }
                if (filterVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(FILTER_ROW_HEIGHT)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        GroupFilterRow(
                            counts = counts,
                            total = shelf?.books?.size ?: 0,
                            selected = filterGroup,
                            onSelect = { filterIndex = it.ordinal },
                        )
                    }
                }
            }
        },
    ) { contentModifier ->
        LazyColumn(
            modifier = contentModifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp, end = 16.dp, bottom = bottomPadding,
            ),
        ) {
            item {
                Spacer(
                    Modifier.height(
                        topChromeClearance() +
                            if (filterVisible) FILTER_ROW_HEIGHT else 0.dp,
                    ),
                )
            }
            if (!storageGranted) {
                item {
                    GuideCard(
                        title = "需要全部文件访问权限",
                        body = "管理器与各阅读软件之间靠公共下载目录里的通道文件同步书架，" +
                            "需要授予「全部文件访问」才能读写这条通道。",
                        buttonText = "去授权",
                        onButton = onGrantStorage,
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
            when {
                shelf == null -> item {
                    GuideCard(
                        title = "还没有同步到书架",
                        body = "1. 在 LSPosed 里给本模块勾选作用域（阅读 / 番茄小说）；\n" +
                            "2. 强停一次对应的阅读软件，让模块进进程；\n" +
                            "3. 在软件里打开任意一本书读几页，再回到这里刷新。\n" +
                            "模块会把书架和进度抓到通道里，显示在这一页。",
                        buttonText = null,
                        onButton = null,
                    )
                }
                shelf.books.isEmpty() -> item {
                    GuideCard(
                        title = "书架是空的",
                        body = "已经连上阅读软件，但书架里还没有书。先在软件里添加书籍并读几页，" +
                            "再回到这里刷新。",
                        buttonText = null,
                        onButton = null,
                    )
                }
                else -> {
                    val visible = if (filterGroup == ReadGroup.ALL) shelf.books
                    else shelf.books.filter { it.readGroup() == filterGroup }
                    if (visible.isEmpty()) {
                        item {
                            GuideCard(
                                title = "「${filterGroup.label}」里还没有书",
                                body = "换个分组看看，或者先在阅读软件里读几页再回来刷新。",
                                buttonText = null,
                                onButton = null,
                            )
                        }
                    } else {
                        items(visible, key = { it.source + "|" + it.bookKey }) { book ->
                            BookCard(book = book, onClick = { onOpenBook(book) })
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideCard(
    title: String,
    body: String,
    buttonText: String?,
    onButton: (() -> Unit)?,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Text(
                text = body,
                fontSize = 14.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            if (buttonText != null && onButton != null) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onButton) { Text(text = buttonText) }
            }
        }
    }
}

@Composable
private fun BookCard(book: BookEntry, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 封面：有则显示（网络/本地文件），没有用书名首字占位
            Box(
                modifier = Modifier
                    .size(width = 46.dp, height = 64.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(scheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (book.coverUrl.isNotBlank()) {
                    AsyncImage(
                        model = if (book.coverUrl.startsWith("/")) File(book.coverUrl)
                        else book.coverUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = book.name.take(1),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurfaceVariantSummary,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = book.name.ifBlank { "（无书名）" },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    SourceChip(source = book.source)
                }
                Spacer(Modifier.height(4.dp))
                val authorLine = listOf(book.author, book.originName)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                if (authorLine.isNotBlank()) {
                    Text(
                        text = authorLine,
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                val chapterText = book.chapterTitle.ifBlank {
                    if (book.chapterIndex >= 0) "第 ${book.chapterIndex + 1} 章" else ""
                }
                val progress = buildString {
                    append(chapterText)
                    if (book.totalChapters > 0 && book.chapterIndex >= 0) {
                        append("（${book.chapterIndex + 1}/${book.totalChapters}）")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (progress.isNotBlank()) {
                        Text(
                            text = progress,
                            fontSize = 13.sp,
                            color = scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    } else {
                        Spacer(Modifier.weight(1f, fill = false))
                    }
                    val time = relTime(book.lastReadTime)
                    if (time.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = time,
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

/** 分组筛选行：胶囊标签（全部/在读/已读/未读），带各组数量，选中态主色。 */
@Composable
private fun GroupFilterRow(
    counts: Map<ReadGroup, Int>,
    total: Int,
    selected: ReadGroup,
    onSelect: (ReadGroup) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReadGroup.entries.forEachIndexed { index, group ->
            if (index > 0) Spacer(Modifier.width(8.dp))
            val count = if (group == ReadGroup.ALL) total else counts[group] ?: 0
            GroupFilterChip(
                text = "${group.label} $count",
                selected = group == selected,
                onClick = { onSelect(group) },
            )
        }
    }
}

@Composable
private fun GroupFilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) scheme.primary else scheme.surfaceContainer)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) scheme.onPrimary else scheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SourceChip(source: String) {
    val scheme = MiuixTheme.colorScheme
    val label = ShelfRepository.sourceInfo(source)?.displayName ?: source
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(scheme.primary.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text = label, fontSize = 11.sp, color = scheme.primary)
    }
}
