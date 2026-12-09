package io.github.yuxiximyxx.readingmanager.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import io.github.yuxiximyxx.readingmanager.BuildConfig
import io.github.yuxiximyxx.readingmanager.R
import io.github.yuxiximyxx.readingmanager.data.ShelfRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val REPO_URL = "https://github.com/Yuxiximyxx/ReadingManager"

/**
 * 设置页：两个带组题的分区——「设置」（诊断日志开关、导出日志等
 * 实际设置项）与「关于」（规范 §8 范式：头部面板 → 应用名 → 版本
 * 行 → 检查更新 → 版本卡 → 简介卡 → 项目卡 → 页脚）。
 *
 * 头部面板按 §6.2/§8 走非采样磨砂：它坐在内容采样层之内，真采样
 * 会采到自己——只用磨砂填充 + 高光描边，不挂 drawBackdrop；尺寸
 * 高约 92dp、托图标约 58dp，宽收至 280dp 居中（见面板注释）。
 */
@Composable
fun SettingsPage(
    backdrop: LayerBackdrop,
    diagEnabled: Boolean,
    onDiagChange: (Boolean) -> Unit,
    onExportLogs: () -> Unit,
    bottomPadding: Dp,
) {
    val context = LocalContext.current
    val scheme = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }

    Box(modifier = Modifier.fillMaxSize()) {
        // 背景一整面：主色渐变铺满含顶栏区域（§8）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            scheme.primary.copy(alpha = 0.22f),
                            scheme.surface,
                            scheme.surface,
                        ),
                    ),
                ),
        )
        RmTopChrome(
            backdrop = backdrop,
            topBar = { RmTopBar(title = "设置", backdrop = backdrop) },
        ) { contentModifier ->
            Column(
                modifier = contentModifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.height(topChromeClearance()))

                // 分区一「设置」：实际设置项都归在这儿，组题明示，
                // 不再藏在「诊断」这种看不出是设置的名目下
                SmallTitle(text = "设置")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SuperSwitch(
                            title = "诊断日志",
                            summary = "记录抓取与跳转的每一步，排查问题时导出发回",
                            checked = diagEnabled,
                            onCheckedChange = onDiagChange,
                        )
                        SettingsDivider()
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
                                    color = scheme.onSurfaceVariantSummary,
                                )
                            }
                            Button(onClick = onExportLogs) { Text(text = "导出") }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
                // 分区二「关于」：§8 顺序——头部面板 → 应用名 → 版本行
                // → 检查更新 → 版本卡 → 简介卡 → 项目卡 → 页脚
                SmallTitle(text = "关于")
                FrostedHeaderPanel(
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "阅读管理器",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    fontSize = 14.sp,
                    color = scheme.onSurfaceVariantSummary,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )

                Spacer(Modifier.height(20.dp))
                val buttonText = when (val s = updateState) {
                    UpdateUi.Idle -> "检查更新"
                    UpdateUi.Checking -> "检查中…"
                    UpdateUi.Latest -> "已是最新版本"
                    is UpdateUi.Found -> "发现新版 ${s.tag}，点击下载"
                    is UpdateUi.Failed -> "检查失败：${s.message}"
                }
                Button(
                    onClick = {
                        when (val s = updateState) {
                            is UpdateUi.Found -> runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("$REPO_URL/releases/tag/${s.tag}"),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                            UpdateUi.Checking -> Unit
                            else -> {
                                updateState = UpdateUi.Checking
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        ShelfRepository.checkUpdate(BuildConfig.VERSION_NAME)
                                    }
                                    updateState = when (result) {
                                        ShelfRepository.UpdateResult.Latest -> UpdateUi.Latest
                                        is ShelfRepository.UpdateResult.Found ->
                                            UpdateUi.Found(result.tag)
                                        is ShelfRepository.UpdateResult.Failed ->
                                            UpdateUi.Failed(result.message)
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(200.dp)
                        .height(48.dp),
                ) {
                    Text(text = buttonText, fontSize = 15.sp)
                }

                Spacer(Modifier.height(24.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        InfoRow("版本名", BuildConfig.VERSION_NAME)
                        Spacer(Modifier.height(8.dp))
                        InfoRow(
                            "系统版本",
                            "Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）",
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "把分散在各阅读软件里的书架和阅读进度汇总到一处：" +
                            "模块在各软件进程内抓书架与进度回传到这里，点开一本书就跳回" +
                            "对应软件、直接落在上次读到的章节。第一期已接入独立版阅读" +
                            "（Legado），起点读书、QQ阅读、番茄小说将陆续接入。",
                        fontSize = 14.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }

                Spacer(Modifier.height(12.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "项目地址", fontSize = 15.sp)
                            Text(
                                text = REPO_URL,
                                fontSize = 13.sp,
                                color = scheme.primary,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
                Text(
                    text = "聚合各阅读软件的书架与进度，点开直达对应章节",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariantSummary,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Copyright © 2026 Yuxiximyxx",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariantSummary,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(bottomPadding))
            }
        }
    }
}

/**
 * 头部面板：非采样磨砂——磨砂渐变填充 + 高光渐变描边，不采样
 * 任何 backdrop（§6.2）。尺寸：高 92dp、图标 58dp 照 §8；宽 §8
 * 没定数值，v0.1.1 的跟内容宽被小乐嫌整体太大，v0.1.2 起收至
 * 280dp 居中（待他目视定案，定案后补进规范）。
 */
@Composable
private fun FrostedHeaderPanel(modifier: Modifier = Modifier) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val shape = RoundedCornerShape(16.dp)
    val fill = Brush.verticalGradient(
        if (dark) {
            listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.05f))
        } else {
            listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.30f))
        },
    )
    val rimTop = if (dark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.9f)
    val rimBottom = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.10f)
    val rim = Brush.verticalGradient(
        0f to rimTop, 0.35f to rimTop.copy(alpha = 0f),
        0.65f to rimBottom.copy(alpha = 0f), 1f to rimBottom,
    )
    Box(
        modifier = modifier
            .width(280.dp)
            .height(92.dp)
            .clip(shape)
            .background(fill)
            .border(1.5.dp, rim, shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF2E4A3D)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(58.dp),
            )
        }
    }
}

@Composable
private fun SettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(0.5.dp)
            .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.5f)),
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 14.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.width(96.dp),
        )
        Text(text = value, fontSize = 14.sp)
    }
}

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object Latest : UpdateUi
    data class Found(val tag: String) : UpdateUi
    data class Failed(val message: String) : UpdateUi
}
