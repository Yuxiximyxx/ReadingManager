package io.github.yuxiximyxx.readingmanager.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.github.yuxiximyxx.readingmanager.common.BookEntry
import io.github.yuxiximyxx.readingmanager.common.Channel
import io.github.yuxiximyxx.readingmanager.common.OpenCommand
import io.github.yuxiximyxx.readingmanager.common.RmLog
import io.github.yuxiximyxx.readingmanager.common.ShelfSnapshot
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** 一个阅读来源的静态登记（接入状态以「有没有它的快照」为准，不造假数据）。 */
data class SourceInfo(
    val id: String,
    val displayName: String,
    /** 候选包名（同一来源的同源构建可能有多个包，如阅读的 kazusa / 原版）。 */
    val packageNames: List<String>,
    /** 本版是否已接入抓取/跳转。 */
    val supported: Boolean,
) {
    /** 主包名（登记顺序第一个）。 */
    val packageName: String get() = packageNames.first()
}

object ShelfRepository {

    const val TAG = "repo"

    val SOURCES: List<SourceInfo> = listOf(
        SourceInfo(
            Channel.SOURCE_LEGADO, "阅读",
            listOf(Channel.LEGADO_PACKAGE_KAZUSA, Channel.LEGADO_PACKAGE),
            supported = true,
        ),
        SourceInfo("qidian", "起点读书", listOf("com.qidian.QDReader"), supported = false),
        SourceInfo("qqreader", "QQ阅读", listOf("com.qq.reader"), supported = false),
        SourceInfo("fanqie", "番茄小说", listOf("com.dragon.read.oversea.gp"), supported = false),
    )

    fun sourceInfo(id: String): SourceInfo? = SOURCES.firstOrNull { it.id == id }

    fun installedVersion(context: Context, pkg: String): String? = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(pkg, 0).versionName
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** 候选包名里第一个装了的版本号（多包来源按登记顺序探）。 */
    fun installedVersionAny(context: Context, source: SourceInfo): String? {
        for (pkg in source.packageNames) {
            installedVersion(context, pkg)?.let { return it }
        }
        return null
    }

    fun isInstalled(context: Context, pkg: String): Boolean =
        installedVersion(context, pkg) != null

    /** 读最新书架快照（通道文件整份读；读不到返回 null，UI 走未同步状态）。 */
    fun loadShelf(context: Context): ShelfSnapshot? {
        val text = Channel.readChannel(context, Channel.SHELF_FILE) ?: return null
        return runCatching { ShelfSnapshot.fromJson(JSONObject(text)) }
            .onFailure { RmLog.w(TAG, "shelf 解析失败: ${it.message}") }
            .getOrNull()
    }

    /**
     * 点书打开：写打开指令（校验写入）→ 拉起宿主前台，模块在宿主
     * 回前台时消费指令落进度并拉阅读页。返回指令是否确认落盘。
     */
    fun sendOpenCommand(context: Context, book: BookEntry): Boolean {
        val cmd = OpenCommand(
            source = book.source,
            bookKey = book.bookKey,
            chapterIndex = book.chapterIndex,
            chapterPos = book.chapterPos,
            nonce = UUID.randomUUID().toString(),
            ts = System.currentTimeMillis(),
        )
        val bytes = cmd.toJson().toString().toByteArray(Charsets.UTF_8)
        val ok = if (Channel.hasAllFilesAccess()) {
            Channel.writeVerifiedPlain(Channel.CMD_FILE) { bytes }
        } else {
            Channel.writeVerifiedMediaStore(context, Channel.CMD_FILE, bytes)
        }
        RmLog.i(
            TAG,
            "open_cmd 写入 ${if (ok) "成功" else "失败"}: ${book.name} -> ${book.chapterIndex}",
        )
        // 无论写没写成都把宿主带到前台：写成了模块会接力跳章，
        // 没写成用户也落在宿主里，可以手动继续读。多包来源逐个候选
        // 探启动入口（阅读 kazusa / 原版哪个装了用哪个）。
        runCatching {
            val candidates = sourceInfo(book.source)?.packageNames
                ?: listOf(Channel.LEGADO_PACKAGE_KAZUSA, Channel.LEGADO_PACKAGE)
            var launched = false
            for (pkg in candidates) {
                val launch = context.packageManager.getLaunchIntentForPackage(pkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    launched = true
                    break
                }
            }
            if (!launched) RmLog.w(TAG, "宿主未安装或无启动入口: $candidates")
        }.onFailure { RmLog.e(TAG, "拉起宿主失败", it) }
        return ok
    }

    /** 写配置（诊断开关）：与指令同一套校验写入纪律。 */
    fun writeDiagConfig(context: Context, diag: Boolean) {
        val ok = if (Channel.hasAllFilesAccess()) {
            Channel.writeVerifiedPlain(Channel.CONFIG_FILE) { Channel.configJson(diag) }
        } else {
            Channel.writeVerifiedMediaStore(context, Channel.CONFIG_FILE, Channel.configJson(diag))
        }
        RmLog.i(TAG, "config 写入 ${if (ok) "成功" else "失败"}: diag=$diag")
    }

    /**
     * 导出诊断日志：管理器日志 + 通道里的模块日志拼成一份，落到
     * filesDir/logs/ 下供 FileProvider 分享。
     */
    fun exportLogs(context: Context): File {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        val out = File(dir, "readingmanager-log-${System.currentTimeMillis()}.txt")
        val sb = StringBuilder()
        sb.append("=== ReadingManager 诊断日志 ===\n")
        sb.append("app ${io.github.yuxiximyxx.readingmanager.BuildConfig.VERSION_NAME} " +
            "(${io.github.yuxiximyxx.readingmanager.BuildConfig.VERSION_CODE})\n")
        sb.append("device Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        sb.append(
            "allFilesAccess=${Channel.hasAllFilesAccess()}" +
                "（false 时管理器读通道文件受限，module.log 读不到不等于模块没写）\n\n",
        )
        sb.append("--- app.log ---\n")
        for (name in listOf("app.log.old", "app.log")) {
            val f = File(dir, name)
            if (f.isFile) sb.append(f.readText()).append('\n')
        }
        sb.append("--- module.log（宿主进程） ---\n")
        // 普通文件 IO 优先、MediaStore 兜底（readChannel）：只走 readPlain
        // 时管理器没全部文件访问就读不到，会把「读不到」误报成「没写」
        val moduleLog = Channel.readChannel(context, Channel.MODULE_LOG_FILE)
        if (moduleLog != null) sb.append(moduleLog).append('\n')
        else sb.append("（读不到 module.log：宿主未写或无存储权限）\n")
        out.writeText(sb.toString())
        return out
    }

    sealed interface UpdateResult {
        data object Latest : UpdateResult
        data class Found(val tag: String) : UpdateResult
        data class Failed(val message: String) : UpdateResult
    }

    /** 检查更新：只直连自有仓库 GitHub Releases（规范 §8）。 */
    fun checkUpdate(currentVersionName: String): UpdateResult {
        return try {
            val url = URL("https://api.github.com/repos/Yuxiximyxx/ReadingManager/releases/latest")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "ReadingManager/$currentVersionName")
            }
            val code = conn.responseCode
            if (code != 200) {
                return UpdateResult.Failed("GitHub 返回 $code")
            }
            val body = conn.inputStream.bufferedReader().readText()
            val tag = JSONObject(body).optString("tag_name")
            if (tag.isBlank()) return UpdateResult.Failed("没读到版本号")
            if (tag.removePrefix("v") == currentVersionName) UpdateResult.Latest
            else UpdateResult.Found(tag)
        } catch (t: Throwable) {
            UpdateResult.Failed(t.message ?: "网络错误")
        }
    }
}
