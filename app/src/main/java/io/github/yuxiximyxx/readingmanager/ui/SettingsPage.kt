package io.github.yuxiximyxx.readingmanager.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import io.github.yuxiximyxx.readingmanager.BuildConfig
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 主题模式（落盘值）：跟随系统 / 浅色 / 深色。 */
const val THEME_MODE_FOLLOW = 0
const val THEME_MODE_LIGHT = 1
const val THEME_MODE_DARK = 2

/**
 * 设置页：规范 §4.1 范式（魔方设置页原型）——组题 = 主色小竖条
 * + 标题；「外观」卡只放主题三选项行（无「软件主题」标题行，
 * 选中行右侧主色对勾）；「底栏」卡两枚真开关（悬浮底栏、玻璃
 * 质感）；「设置」卡放诊断日志开关与导出日志；「关于」只有一
 * 行导航行，点进二级关于页（§8 范式，见 AboutPage）。
 */
@Composable
fun SettingsPage(
    backdrop: LayerBackdrop,
    themeMode: Int,
    onThemeModeChange: (Int) -> Unit,
    barFloating: Boolean,
    onBarFloatingChange: (Boolean) -> Unit,
    barGlass: Boolean,
    onBarGlassChange: (Boolean) -> Unit,
    diagEnabled: Boolean,
    onDiagChange: (Boolean) -> Unit,
    onExportLogs: () -> Unit,
    bottomPadding: Dp,
) {
    var showAbout by remember { mutableStateOf(false) }
    BackHandler(enabled = showAbout) { showAbout = false }
    if (showAbout) {
        AboutPage(
            backdrop = backdrop,
            onBack = { showAbout = false },
            bottomPadding = bottomPadding,
        )
        return
    }

    val scheme = MiuixTheme.colorScheme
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

            // 外观：卡里只有三个选项行，不放标题行（§4.1）
            SectionTitle(text = "外观")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ThemeOptionRow(
                        label = "跟随系统",
                        selected = themeMode == THEME_MODE_FOLLOW,
                        onClick = { onThemeModeChange(THEME_MODE_FOLLOW) },
                    )
                    SettingsDivider()
                    ThemeOptionRow(
                        label = "浅色",
                        selected = themeMode == THEME_MODE_LIGHT,
                        onClick = { onThemeModeChange(THEME_MODE_LIGHT) },
                    )
                    SettingsDivider()
                    ThemeOptionRow(
                        label = "深色",
                        selected = themeMode == THEME_MODE_DARK,
                        onClick = { onThemeModeChange(THEME_MODE_DARK) },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            SectionTitle(text = "底栏")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    SuperSwitch(
                        title = "悬浮底栏",
                        summary = "关掉后底栏贴在屏幕底部，不再悬浮",
                        checked = barFloating,
                        onCheckedChange = onBarFloatingChange,
                    )
                    SettingsDivider()
                    SuperSwitch(
                        title = "玻璃质感",
                        summary = "悬浮底栏透出毛玻璃；关掉后是实色不透明",
                        checked = barGlass,
                        onCheckedChange = onBarGlassChange,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            SectionTitle(text = "设置")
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

            Spacer(Modifier.height(12.dp))
            SectionTitle(text = "关于")
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAbout = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "关于",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "版本 ${BuildConfig.VERSION_NAME} · 在各阅读软件之间汇总进度",
                            fontSize = 13.sp,
                            color = scheme.onSurfaceVariantSummary,
                        )
                    }
                    Icon(
                        imageVector = IconChevronRight,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariantSummary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(Modifier.height(bottomPadding))
        }
    }
}

/** 组题（§4.1）：主色小竖条 + 粗体标题，在卡外上方。 */
@Composable
private fun SectionTitle(text: String) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(scheme.primary),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = scheme.onSurface,
        )
    }
}

/** 主题选项行（§4.1）：约 56dp 高，选中行右侧主色对勾。 */
@Composable
private fun ThemeOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (selected) {
            Icon(
                imageVector = IconCheck,
                contentDescription = "已选中",
                tint = scheme.primary,
                modifier = Modifier.size(22.dp),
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
