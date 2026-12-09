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
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 来源页：四家接入状态（未接入就是未接入，不放假数据）+ 同步通道
 * 状态 + 诊断（日志开关与导出）。
 */
@Composable
fun SourcesPage(
    backdrop: LayerBackdrop,
    shelf: ShelfSnapshot?,
    storageGranted: Boolean,
    diagEnabled: Boolean,
    onDiagChange: (Boolean) -> Unit,
    onExportLogs: () -> Unit,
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
                            shelf = shelf,
                            installedVersion = ShelfRepository.installedVersion(
                                context, source.packageName,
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
                }
            }

            Spacer(Modifier.height(12.dp))
            SmallTitle(text = "诊断")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    SuperSwitch(
                        title = "诊断日志",
                        summary = "记录抓取与跳转的每一步，排查问题时导出发回",
                        checked = diagEnabled,
                        onCheckedChange = onDiagChange,
                    )
                    RowDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "导出日志", fontSize = 15.sp)
                            Text(
                                text = "管理器日志 + 模块在阅读进程内的日志，一份打包",
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        Button(onClick = onExportLogs) { Text(text = "导出") }
                    }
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
                        installedVersion != null -> "已安装 $installedVersion"
                        else -> "未安装"
                    },
                )
                if (source.supported && shelf != null && shelf.source == source.id) {
                    append(" · 书架 ${shelf.books.size} 本")
                    append(
                        " · 同步于 " + SimpleDateFormat("HH:mm", Locale.US)
                            .format(Date(shelf.syncedAt)),
                    )
                }
            }
            Text(text = sub, fontSize = 13.sp, color = scheme.onSurfaceVariantSummary)
        }
        Text(
            text = if (source.supported) "已接入" else "未接入",
            fontSize = 13.sp,
            color = if (source.supported) scheme.primary else scheme.onSurfaceVariantSummary,
        )
    }
}
