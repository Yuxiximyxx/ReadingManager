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
        SourceInfo(
            Channel.SOURCE_FANQIE, "番茄小说",
            listOf(Channel.FANQIE_PACKAGE),
            supported = true,
        ),
    )

    fun sourceInfo(id: String): SourceInfo? = SOURCES.firstOrNull { it.id == id }

    /**
     * 探测留证：每个包在本进程内只打一次（探测在组合期会被反复调用，
     * 不留证限流会刷屏）。用 always 级——这条证据不能被诊断开关关掉。
     */
    private val probeLogged =
        java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun logProbe(pkg: String, outcome: String) {
        if (probeLogged.add(pkg)) RmLog.always(TAG, "probe[$pkg]: $outcome")
    }

    /**
     * 单包探测（v0.2.0 加固）：主通道 getPackageInfo，启动入口作印证。
     *
     * v0.1.2 审计结论：双候选迭代逻辑、包名常量、manifest 与发布包
     * 里的 <queries> 五包都逐字无误，代码里没有能解释「唯独阅读报
     * 未安装」的错；旧探针的真缺陷是把三件事揉成一个 null——包不
     * 存在、包不可见、包在但 versionName 为空——且异常不留痕。本版
     * 拆开判据并把每个候选包的原始结果打进 app 日志，下版凭日志定案。
     *
     * 返回：版本号；包在但版本名读不到时返回空串（算已装）；两条
     * 通道都看不见才返回 null。
     */
    fun probeVersion(context: Context, pkg: String): String? {
        val pm = context.packageManager
        try {
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(pkg, 0)
            logProbe(pkg, "getPackageInfo OK, versionName=${info.versionName}")
            // 包在、只是没写 versionName：算已装（空串），不再误报未安装
            return info.versionName ?: ""
        } catch (e: PackageManager.NameNotFoundException) {
            logProbe(pkg, "getPackageInfo NameNotFound: ${e.message}")
        } catch (t: Throwable) {
            logProbe(pkg, "getPackageInfo 异常 ${t.javaClass.name}: ${t.message}")
        }
        // 印证通道：启动入口查得到 = 包装着，只是 getPackageInfo 通道看不见
        val launchable = runCatching { pm.getLaunchIntentForPackage(pkg) != null }
            .getOrDefault(false)
        if (launchable) {
            logProbe(pkg, "getLaunchIntentForPackage 有入口（与 getPackageInfo 结论不一致）")
            return ""
        }
        return null
    }

    /** 候选包名里第一个装了的版本号（多包来源按登记顺序探）。 */
    fun installedVersionAny(context: Context, source: SourceInfo): String? {
        for (pkg in source.packageNames) {
            probeVersion(context, pkg)?.let { return it }
        }
        return null
    }

    fun isInstalled(context: Context, pkg: String): Boolean =
        probeVersion(context, pkg) != null

    /** 宿主私有目录阶段日志的读取结果（来源页状态用）。 */
    data class StageLogInfo(
        val pkg: String,
        val lastModified: Long,
        val lineCount: Int,
    )

    /**
     * 读模块写在宿主私有目录的 rm_stage.log（见 common/StageLog）：
     * 候选包逐个看，取最近修改的一份。这份文件出现 = 模块确实在
     * 宿主进程里跑过；始终不出现 = 模块没被注入。管理器靠全部文件
     * 访问读它，没授权时读不到、按没收到处理（通道卡另有授权状态行）。
     */
    /** 已接入来源的全部候选包（阶段日志可能写在任一宿主包名下）。 */
    private fun stageLogPackages(): List<String> =
        SOURCES.filter { it.supported }.flatMap { it.packageNames }.distinct()

    fun readStageLogInfo(): StageLogInfo? {
        var best: StageLogInfo? = null
        for (pkg in stageLogPackages()) {
            val f = Channel.hostStageLogFile(pkg)
            runCatching {
                if (f.isFile) {
                    val info = StageLogInfo(
                        pkg = pkg,
                        lastModified = f.lastModified(),
                        lineCount = f.readLines().size,
                    )
                    if (best == null || info.lastModified > best!!.lastModified) best = info
                }
            }
        }
        return best
    }

    /** 导出用：把存在的 rm_stage.log 原文拼出来（注明来自哪个宿主包）。 */
    fun readStageLogText(): String? {
        val parts = ArrayList<String>()
        for (pkg in stageLogPackages()) {
            val f = Channel.hostStageLogFile(pkg)
            runCatching {
                if (f.isFile) parts += "[$pkg] ${f.absolutePath}\n" + f.readText()
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString("\n")
    }

    /** 逐来源读书架快照（每来源一份通道文件；读不到/未接入的来源跳过）。 */
    fun loadSnapshots(context: Context): List<ShelfSnapshot> {
        val out = ArrayList<ShelfSnapshot>()
        for (source in SOURCES) {
            if (!source.supported) continue
            val text = Channel.readChannel(context, Channel.shelfFile(source.id)) ?: continue
            runCatching { ShelfSnapshot.fromJson(JSONObject(text)) }
                .onSuccess { out += it }
                .onFailure { RmLog.w(TAG, "shelf[${source.id}] 解析失败: ${it.message}") }
        }
        return out
    }

    /**
     * 合并书架（书架页用）：各来源快照的书目并到一份、按最后阅读
     * 时间倒序；单本书的来源看 BookEntry.source。没有任何快照时
     * 返回 null（UI 走未同步状态）。
     */
    fun loadShelf(context: Context): ShelfSnapshot? {
        val snaps = loadSnapshots(context)
        if (snaps.isEmpty()) return null
        if (snaps.size == 1) return snaps.first()
        val books = snaps.flatMap { it.books }.sortedByDescending { it.lastReadTime }
        return ShelfSnapshot(
            source = "merged",
            packageName = "",
            syncedAt = snaps.maxOf { it.syncedAt },
            books = books,
        )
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
        sb.append("--- rm_stage.log（宿主私有目录，模块自证） ---\n")
        // 这份不经 Download 通道：模块写在宿主自己的 Android/data 里，
        // 出现 = 模块在宿主里跑过（卡点在 Download 写入），不出现 =
        // 模块根本没被注入（转 LSPosed 注入层定案）
        val stageLog = readStageLogText()
        if (stageLog != null) sb.append(stageLog).append('\n')
        else sb.append("（没有 rm_stage.log：模块还没在任何宿主进程里留下记录）\n")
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
