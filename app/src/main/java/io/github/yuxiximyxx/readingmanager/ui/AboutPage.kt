package io.github.yuxiximyxx.readingmanager.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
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
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.min

private const val REPO_URL = "https://github.com/Yuxiximyxx/ReadingManager"

/**
 * 关于页（规范 §8 范式）：玻璃头部面板托图标 → 应用名 → 版本行 →
 * 检查更新主按钮 → 版本卡 → 简介卡 → 项目卡 → 页脚。背景一整面
 * （主色渐变从顶栏区铺满），头部面板只采背景层。
 */
@Composable
fun AboutPage(
    backdrop: LayerBackdrop,
    bottomPadding: Dp,
) {
    val context = LocalContext.current
    val scheme = MiuixTheme.colorScheme
    val bgBackdrop = rememberLayerBackdrop()
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }

    Box(modifier = Modifier.fillMaxSize()) {
        // 背景一整面：主色渐变铺满含顶栏区域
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
                )
                .layerBackdrop(bgBackdrop),
        )
        RmTopChrome(
            backdrop = backdrop,
            topBar = {},
        ) { contentModifier ->
            Column(
                modifier = contentModifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.height(topChromeClearance() - 40.dp))

                // 头部玻璃面板（本页唯一玻璃大件，只采背景层）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                        .drawBackdrop(
                            backdrop = bgBackdrop,
                            shape = { RoundedCornerShape(16.dp) },
                            effects = {
                                blur(20.dp.toPx())
                                lens(
                                    refractionHeight = min(24.dp.toPx(), size.minDimension / 2f),
                                    refractionAmount = min(24.dp.toPx(), size.minDimension),
                                    chromaticAberration = true,
                                )
                            },
                            highlight = { Highlight(alpha = 0.85f) },
                            onDrawSurface = {
                                drawRect(scheme.surface.copy(alpha = 0.35f))
                            },
                        ),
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

                Spacer(Modifier.height(16.dp))
                Text(
                    text = "阅读管理器",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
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
                SmallTitle(text = "版本")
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
                SmallTitle(text = "简介")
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
                SmallTitle(text = "项目")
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
