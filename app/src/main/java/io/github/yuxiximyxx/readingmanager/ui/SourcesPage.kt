package io.github.yuxiximyxx.readingmanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import io.github.yuxiximyxx.readingmanager.common.Channel
import io.github.yuxiximyxx.readingmanager.common.ShelfSnapshot
import io.github.yuxiximyxx.readingmanager.data.ShelfRepository
import io.github.yuxiximyxx.readingmanager.data.SourceInfo
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 来源页：四家接入状态（未接入就是未接入，不放假数据）+ 同步通道
 * 状态。诊断（日志开关与导出）已归设置页，本页不再放。
 */
@Composable
fun SourcesPage(
    backdrop: LayerBackdrop,
    snapshots: List<ShelfSnapshot>,
    storageGranted: Boolean,
    onGrantStorage: () -> Unit,
    bottomPadding: Dp,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    RmTopChrome(
        backdrop = backdrop,
        topBar = { RmTopBar(title = "来源", backdrop = backdrop) },
    ) { contentModifier ->
        Column(
            modifier = contentModifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(topChromeClearance()))

            SmallTitle(text = "接入状态")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ShelfRepository.SOURCES.forEachIndexed { index, source ->
                        if (index > 0) RowDivider()
                        SourceRow(
                            source = source,
                            shelf = snapshots.firstOrNull { it.source == source.id },
                            installedVersion = ShelfRepository.installedVersionAny(
                                context, source,
                            ),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            SmallTitle(text = "同步通道")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "全部文件访问", fontSize = 15.sp)
                            Text(
                                text = if (storageGranted) "已授予，通道可读写"
                                else "未授予，书架同步与打开指令都会受限",
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        if (!storageGranted) {
                            Button(onClick = onGrantStorage) { Text(text = "去授权") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "通道目录：Download/ReadingManager（文件通道，不依赖 Provider 直连）",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(8.dp))
                    // 模块自证：rm_stage.log 写在宿主自己的 Android/data
                    // 里（不需要权限），它出现 = 模块在宿主进程里跑过、
                    // 卡点在 Download 写入；不出现 = 模块没被注入
                    val stageInfo = androidx.compose.runtime.remember(snapshots) {
                        ShelfRepository.readStageLogInfo()
                    }
                    Text(
                        text = if (stageInfo != null) {
                            "模块阶段日志：已收到（${stageInfo.pkg} · " +
                                "${stageInfo.lineCount} 行 · 最后更新 " +
                                SimpleDateFormat("HH:mm:ss", Locale.US)
                                    .format(Date(stageInfo.lastModified)) +
                                "）——模块在宿主进程内跑过"
                        } else {
                            "模块阶段日志：未收到——模块还没在任何宿主进程内留下记录"
                        },
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }

            Spacer(Modifier.height(bottomPadding))
        }
    }
}

@Composable
private fun RowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(0.5.dp)
            .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.5f)),
    )
}

@Composable
private fun SourceRow(
    source: SourceInfo,
    shelf: ShelfSnapshot?,
    installedVersion: String?,
) {
    val scheme = MiuixTheme.colorScheme
    // 有没有这一家的快照是模块到底回没回传的唯一证据：支持但没快照
    // 时不许只写「已接入」误导，要把状态如实摆出来
    val hasSnapshot = shelf != null && shelf.source == source.id
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = source.displayName, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            val sub = buildString {
                append(
                    when {
                        // 空串 = 探到包在、只是版本名读不到，照样算已安装
                        installedVersion != null ->
                            if (installedVersion.isBlank()) "已安装"
                            else "已安装 $installedVersion"
                        else -> "未安装"
                    },
                )
                if (source.supported && hasSnapshot) {
                    val snap = shelf!!
                    append(" · 书架 ${snap.books.size} 本")
                    append(
                        " · 同步于 " + SimpleDateFormat("HH:mm", Locale.US)
                            .format(Date(snap.syncedAt)),
                    )
                } else if (source.supported) {
                    append(" · 还没收到模块回传的书架快照")
                }
            }
            Text(text = sub, fontSize = 13.sp, color = scheme.onSurfaceVariantSummary)
        }
        Text(
            text = when {
                !source.supported -> "未接入"
                hasSnapshot -> "已接入"
                else -> "未收到模块快照"
            },
            fontSize = 13.sp,
            color = if (source.supported && hasSnapshot) scheme.primary
            else scheme.onSurfaceVariantSummary,
        )
    }
}
