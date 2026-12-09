package io.github.yuxiximyxx.readingmanager

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.yuxiximyxx.readingmanager.common.BookEntry
import io.github.yuxiximyxx.readingmanager.common.Channel
import io.github.yuxiximyxx.readingmanager.common.RmLog
import io.github.yuxiximyxx.readingmanager.common.ShelfSnapshot
import io.github.yuxiximyxx.readingmanager.data.ShelfRepository
import io.github.yuxiximyxx.readingmanager.ui.DockTab
import io.github.yuxiximyxx.readingmanager.ui.FloatingGlassBar
import io.github.yuxiximyxx.readingmanager.ui.IconSettings
import io.github.yuxiximyxx.readingmanager.ui.IconShelf
import io.github.yuxiximyxx.readingmanager.ui.IconSources
import io.github.yuxiximyxx.readingmanager.ui.SettingsPage
import io.github.yuxiximyxx.readingmanager.ui.THEME_MODE_DARK
import io.github.yuxiximyxx.readingmanager.ui.THEME_MODE_FOLLOW
import io.github.yuxiximyxx.readingmanager.ui.THEME_MODE_LIGHT
import io.github.yuxiximyxx.readingmanager.ui.ShelfPage
import io.github.yuxiximyxx.readingmanager.ui.SourcesPage
import io.github.yuxiximyxx.readingmanager.ui.dockBottomPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import java.io.File

/**
 * 阅读管理器主界面：书架 / 来源 / 设置三页 + 悬浮玻璃底栏。
 * 同一个 APK 的另一面是 LSPosed 模块（xposed 包），驻在阅读
 * （Legado）进程内抓书架与执行打开指令，两边靠 Download 通道
 * 文件同步（见 common/Channel）。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 管理器侧诊断日志出口：filesDir/logs/app.log + logcat
        RmLog.init(RmLog.fileSink(File(filesDir, "logs/app.log")))
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        RmLog.enabled = prefs.getBoolean(KEY_DIAG, true)
        // 封面加载：给 Coil 装网络抓取器
        SingletonImageLoader.setSafe {
            ImageLoader.Builder(this)
                .components { add(OkHttpNetworkFetcherFactory()) }
                .build()
        }
        setContent {
            // 外观与底栏三项设置（§4.1）：状态在这里持有并落盘，
            // 主题控制器只认这里算出的明暗，模块侧不读这些键、
            // 不受主题切换影响
            var themeMode by remember {
                mutableStateOf(prefs.getInt(KEY_THEME_MODE, THEME_MODE_FOLLOW))
            }
            var barFloating by remember {
                mutableStateOf(prefs.getBoolean(KEY_BAR_FLOATING, true))
            }
            var barGlass by remember {
                mutableStateOf(prefs.getBoolean(KEY_BAR_GLASS, true))
            }
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                THEME_MODE_LIGHT -> false
                THEME_MODE_DARK -> true
                else -> systemDark
            }
            val controller = remember(themeMode, dark) {
                ThemeController(if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
            }
            MiuixTheme(controller = controller) {
                AppRoot(
                    themeMode = themeMode,
                    onThemeModeChange = {
                        themeMode = it
                        prefs.edit().putInt(KEY_THEME_MODE, it).apply()
                    },
                    barFloating = barFloating,
                    onBarFloatingChange = {
                        barFloating = it
                        prefs.edit().putBoolean(KEY_BAR_FLOATING, it).apply()
                    },
                    barGlass = barGlass,
                    onBarGlassChange = {
                        barGlass = it
                        prefs.edit().putBoolean(KEY_BAR_GLASS, it).apply()
                    },
                )
            }
        }
    }

    companion object {
        const val PREFS = "rm_settings"
        const val KEY_DIAG = "diag"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_BAR_FLOATING = "bar_floating"
        const val KEY_BAR_GLASS = "bar_glass"
    }
}

@Composable
private fun AppRoot(
    themeMode: Int,
    onThemeModeChange: (Int) -> Unit,
    barFloating: Boolean,
    onBarFloatingChange: (Boolean) -> Unit,
    barGlass: Boolean,
    onBarGlassChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
    }
    var tab by remember { mutableIntStateOf(0) }
    var shelf by remember { mutableStateOf<ShelfSnapshot?>(null) }
    var snapshots by remember { mutableStateOf<List<ShelfSnapshot>>(emptyList()) }
    var storageGranted by remember { mutableStateOf(Channel.hasAllFilesAccess()) }
    var diagEnabled by remember {
        mutableStateOf(prefs.getBoolean(MainActivity.KEY_DIAG, true))
    }
    val backdrop = rememberLayerBackdrop()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomPadding = dockBottomPadding(navBottom, barFloating)

    fun reload() {
        scope.launch {
            val (loaded, snaps) = withContext(Dispatchers.IO) {
                ShelfRepository.loadShelf(context) to ShelfRepository.loadSnapshots(context)
            }
            shelf = loaded
            snapshots = snaps
            storageGranted = Channel.hasAllFilesAccess()
        }
    }

    // 每次回到前台刷新（在阅读里读了新进度，回到管理器即是最新）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) reload()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 首次进来把当前诊断开关镜像到通道配置，模块侧据此决定记不记日志
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { ShelfRepository.writeDiagConfig(context, diagEnabled) }
    }

    fun openBook(book: BookEntry) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                ShelfRepository.sendOpenCommand(context, book)
            }
            Toast.makeText(
                context,
                if (ok) "正在打开《${book.name}》" else "打开指令写入失败，已为你打开阅读",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun grantStorage() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    fun exportLogs() {
        scope.launch {
            val file = withContext(Dispatchers.IO) { ShelfRepository.exportLogs(context) }
            runCatching {
                val uri = FileProvider.getUriForFile(
                    context, "${context.packageName}.files", file,
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, "导出诊断日志")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure {
                Toast.makeText(context, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.surface),
    ) {
        when (tab) {
            0 -> ShelfPage(
                backdrop = backdrop,
                shelf = shelf,
                storageGranted = storageGranted,
                onRefresh = { reload() },
                onOpenBook = { openBook(it) },
                onGrantStorage = { grantStorage() },
                bottomPadding = bottomPadding,
            )
            1 -> SourcesPage(
                backdrop = backdrop,
                snapshots = snapshots,
                storageGranted = storageGranted,
                onGrantStorage = { grantStorage() },
                bottomPadding = bottomPadding,
            )
            else -> SettingsPage(
                backdrop = backdrop,
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                barFloating = barFloating,
                onBarFloatingChange = onBarFloatingChange,
                barGlass = barGlass,
                onBarGlassChange = onBarGlassChange,
                diagEnabled = diagEnabled,
                onDiagChange = { newValue ->
                    diagEnabled = newValue
                    RmLog.enabled = newValue
                    prefs.edit().putBoolean(MainActivity.KEY_DIAG, newValue).apply()
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            ShelfRepository.writeDiagConfig(context, newValue)
                        }
                    }
                },
                onExportLogs = { exportLogs() },
                bottomPadding = bottomPadding,
            )
        }
        val tabs = listOf(
            DockTab(IconShelf, "书架"),
            DockTab(IconSources, "来源"),
            DockTab(IconSettings, "设置"),
        )
        if (barFloating) {
            FloatingGlassBar(
                backdrop = backdrop,
                tabs = tabs,
                selectedIndex = tab,
                onSelect = { tab = it },
                floating = true,
                glass = barGlass,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        } else {
            // 底栏双态（规范 §3）：关悬浮 = 标准 MIUIX 底栏——Miuix
            // NavigationBar 通栏、条目均分（组件内 weight(1f)）、
            // 条目高 64dp、组件自带导航 inset 与分界线、选中态按
            // Miuix 规范（onSurfaceContainer + 粗体）。不许把悬浮
            // 玻璃栏贴底充数（旧版贴底形态药丸错位、标签重叠）。
            NavigationBar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                tabs.forEachIndexed { index, dockTab ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = dockTab.icon,
                        label = dockTab.label,
                    )
                }
            }
        }
    }
}
