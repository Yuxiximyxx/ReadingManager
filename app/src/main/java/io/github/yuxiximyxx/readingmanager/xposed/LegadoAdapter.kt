package io.github.yuxiximyxx.readingmanager.xposed

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.XposedBridge
import io.github.yuxiximyxx.readingmanager.common.BookEntry
import io.github.yuxiximyxx.readingmanager.common.Channel
import io.github.yuxiximyxx.readingmanager.common.OpenCommand
import io.github.yuxiximyxx.readingmanager.common.RmLog
import io.github.yuxiximyxx.readingmanager.common.ShelfSnapshot
import io.github.yuxiximyxx.readingmanager.common.StageLog
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Legado 适配（跑在 Legado 进程内）。侦察结论（recon/RECON.md 第一节）：
 *
 * - 书架与进度都在 Room 库 legado.db 的 books 表一行里，字段公开稳定，
 *   抓取不需要 hook 任何方法，直接按表读；
 * - 打开指定章的官方机制就是「books 行的 durChapterIndex/durChapterPos
 *   是阅读会话的唯一真相源」（ReadBook 装载时从该行取），所以跳转 =
 *   把目标进度落回 books 行 + 按宿主自己的意图契约拉起阅读页。
 *   MD3 fork 已没有 ReadBookActivity（v0.2.x 按上游契约直拉该类，
 *   真机只能落到宿主首页——根因）：阅读是 MainActivity 内的
 *   Compose 路由，官方入口是 MainIntent.createReadBookIntent 的契约
 *   ——启动宿主 launcher 组件（MainActivity，singleTask），带
 *   extra startRoute="book/read" + bookUrl + readAloud=false +
 *   inBookshelf=true + chapterChanged=false，MainActivity 在
 *   onCreate/onNewIntent 里 resolveStartRoute 压入阅读路由。
 *   v0.4.0 起投递方式换内部路径：外部 startActivity 真机无效，
 *   改对活着的 MainActivity 在进程内直调 onNewIntent（3.26.33
 *   tag 源码实核：onNewIntent → resolveStartRoute → routeEvents →
 *   MainNavigator.navigateToRoute，与书架点书同一终点），外部
 *   startActivity 只留冷启/失败兜底。
 *
 * 本类只读它的数据、调它的公开入口，不引用 Legado 的任何类
 * （GPL 边界：不搬代码进本项目），DB 走 Android SQLite API 按表名/
 * 列名访问，列集合先 PRAGMA 探明再查，宿主改版删列时降级不崩。
 */
object LegadoAdapter {

    private const val TAG = "legado"
    private const val DB_NAME = "legado.db"

    // 宿主阅读页启动契约（MD3 fork MainIntent.createReadBookIntent 实核，
    // 只拼 Intent 字符串、不引用宿主类，GPL 边界不变）
    private const val MAIN_ACTIVITY = "io.legado.app.ui.main.MainActivity"
    private const val EXTRA_START_ROUTE = "startRoute"
    private const val ROUTE_READ_BOOK = "book/read"
    private const val EXTRA_BOOK_URL = "bookUrl"
    private const val EXTRA_READ_ALOUD = "readAloud"
    private const val EXTRA_IN_BOOKSHELF = "inBookshelf"
    private const val EXTRA_CHAPTER_CHANGED = "chapterChanged"
    private const val CMD_MAX_AGE_MS = 10 * 60 * 1000L

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "rm-legado-io").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inited = AtomicBoolean(false)

    @Volatile
    private var app: Application? = null

    @Volatile
    private var currentActivity: Activity? = null

    /**
     * 活着的 MainActivity 实例（v0.4.0 内部路径用）：MD3 fork 是单
     * Activity 架构，书架点书走 MainNavigator.navigateToRoute 压
     * MainRouteReadBook；外部 startActivity 的路由投递真机无效
     * （v0.3.0 教训），改在进程内对活着的 MainActivity 直接调它
     * 自己的 onNewIntent ——那正是 fork 处理外部路由意图的入口
     * （resolveStartRoute → routeEvents → navigateToRoute）。
     */
    @Volatile
    private var mainActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var lastFingerprint: String = ""

    @Volatile
    private var lastDumpAt: Long = 0L

    private var cmdObserver: FileObserver? = null

    private val dbStageLogged = AtomicBoolean(false)
    private val shelfStageLogged = AtomicBoolean(false)

    /**
     * 阶段证据：无条件三写（LSPosed 日志 + module.log + 宿主私有
     * 目录的 rm_stage.log），不受 diag 开关门控、不依赖 Download
     * 可写——同步链每一环到底走没走到，先有证据再谈修。rm_stage.log
     * 那份是绕不开的自证：宿主写自己的 Android/data 不需要权限，
     * 它在不在直接区分「没注入」与「注入了但通道写不出」。只用于
     * 里程碑与失败，常驻轮询不走这里防刷屏。
     */
    private fun stage(msg: String) {
        XposedBridge.log("[ReadingManager] [stage] $msg")
        RmLog.always(TAG, "[stage] $msg")
        StageLog.write(msg)
    }

    fun init(application: Application) {
        if (!inited.compareAndSet(false, true)) return
        app = application
        // 只在主进程干活（Legado 的其他进程不碰）：主进程名 == 宿主包名
        // （kazusa / app 两包都按实际宿主包名判，不写死某一个）。
        // 判据的两个取值无条件打出来：真对不上时日志里直接见分晓，
        // 不再靠猜（v0.1.1 审过：比的就是这一对，跳过分支本身也留痕）
        val process = Application.getProcessName()
        stage(
            "adapter init: pkg=${application.packageName} process=$process " +
                "main=${process == application.packageName}",
        )
        if (process != application.packageName) {
            RmLog.i(TAG, "skip non-main process: $process")
            return
        }
        RmLog.enabled = Channel.readDiagEnabled(true)
        RmLog.i(TAG, "adapter init, diag=${RmLog.enabled}")

        application.registerActivityLifecycleCallbacks(object :
            Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                currentActivity = activity
                if (activity.javaClass.name == MAIN_ACTIVITY) {
                    mainActivityRef = WeakReference(activity)
                }
                // 回到前台是消费指令与刷新书架的最佳时机
                io.execute {
                    checkOpenCommand()
                    if (System.currentTimeMillis() - lastDumpAt > 20_000) dumpShelf(false)
                }
            }

            override fun onActivityPaused(activity: Activity) {
                if (currentActivity === activity) currentActivity = null
                // 离开阅读页时宿主刚把进度落盘，顺手抓一份最新书架
                io.execute { dumpShelf(false) }
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) {
                if (a.javaClass.name == MAIN_ACTIVITY) {
                    mainActivityRef = WeakReference(a)
                }
            }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {
                if (mainActivityRef?.get() === a) mainActivityRef = null
            }
        })

        stage("adapter ready: pkg=${application.packageName}")
        startCmdObserver()
        // 初次抓取稍等宿主把库打开完
        mainHandler.postDelayed({ io.execute { dumpShelf(true) } }, 2500)
        // 常驻轻轮询：进度指纹变了才写文件，静止时零写入
        mainHandler.post(object : Runnable {
            override fun run() {
                io.execute {
                    RmLog.enabled = Channel.readDiagEnabled(RmLog.enabled)
                    dumpShelf(false)
                }
                mainHandler.postDelayed(this, 30_000)
            }
        })
        RmLog.i(TAG, "adapter ready")
    }

    // ---------------- 抓取 ----------------

    private fun dbFile(): File? {
        val ctx = app ?: return null
        return runCatching { ctx.getDatabasePath(DB_NAME) }.getOrNull()
    }

    /** 读 books 表全量；列先 PRAGMA 探明，缺列降级默认值。 */
    private fun readBooks(): List<BookEntry>? {
        val path = dbFile() ?: run {
            stage("legado.db 打开失败： getDatabasePath 抛异常/无 Context")
            RmLog.w(TAG, "dbFile 不可用")
            return null
        }
        // 打开 db 是同步链的阶段证据：路径与在不在只报第一次，
        // 文件压根不存在则每次都报（那是硬故障不是刷屏）
        if (dbStageLogged.compareAndSet(false, true) || !path.isFile) {
            stage("legado.db: path=${path.absolutePath} exists=${path.isFile}")
        }
        if (!path.isFile) {
            RmLog.w(TAG, "legado.db 不存在: ${path.absolutePath}")
            return null
        }
        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.openDatabase(
                path.absolutePath, null, SQLiteDatabase.OPEN_READONLY,
            )
            val cols = HashSet<String>()
            db.rawQuery("PRAGMA table_info(books)", null)?.use { c ->
                val nameIdx = c.getColumnIndex("name")
                while (c.moveToNext()) cols += c.getString(nameIdx)
            }
            if (cols.isEmpty()) {
                RmLog.w(TAG, "books 表读不到列信息")
                return null
            }
            fun col(name: String, alias: String): String =
                if (name in cols) "$name AS $alias" else "'' AS $alias"
            fun colInt(name: String, alias: String): String =
                if (name in cols) "$name AS $alias" else "0 AS $alias"
            val sql = "SELECT bookUrl AS k, " +
                col("name", "n") + ", " + col("author", "a") + ", " +
                col("coverUrl", "cov") + ", " + colInt("durChapterIndex", "dci") + ", " +
                col("durChapterTitle", "dct") + ", " + colInt("durChapterPos", "dcp") + ", " +
                colInt("durChapterTime", "dctime") + ", " +
                colInt("totalChapterNum", "tcn") + ", " +
                col("latestChapterTitle", "lct") + ", " + col("originName", "oname") +
                " FROM books"
            val out = ArrayList<BookEntry>()
            db.rawQuery(sql, null)?.use { c ->
                while (c.moveToNext()) {
                    out += BookEntry(
                        source = Channel.SOURCE_LEGADO,
                        bookKey = c.getString(0) ?: continue,
                        name = c.getString(1) ?: "",
                        author = c.getString(2) ?: "",
                        coverUrl = c.getString(3) ?: "",
                        chapterIndex = c.getInt(4),
                        chapterTitle = c.getString(5) ?: "",
                        chapterPos = c.getInt(6),
                        totalChapters = c.getInt(8),
                        latestChapterTitle = c.getString(9) ?: "",
                        lastReadTime = c.getLong(7),
                        originName = c.getString(10) ?: "",
                    )
                }
            }
            out
        } catch (t: Throwable) {
            stage("readBooks 失败: ${t.javaClass.name}: ${t.message}")
            RmLog.e(TAG, "readBooks 失败", t)
            null
        } finally {
            runCatching { db?.close() }
        }
    }

    private fun fingerprint(books: List<BookEntry>): String {
        var h = books.size
        for (b in books) {
            h = 31 * h + b.bookKey.hashCode()
            h = 31 * h + b.chapterIndex
            h = 31 * h + b.chapterPos
            h = 31 * h + (b.lastReadTime xor (b.lastReadTime ushr 32)).toInt()
        }
        return h.toString()
    }

    /** 抓一份书架写进通道；指纹没变且非强制时跳过。 */
    private fun dumpShelf(force: Boolean) {
        val books = readBooks() ?: return
        val fp = fingerprint(books)
        if (!force && fp == lastFingerprint) return
        val snapshot = ShelfSnapshot(
            source = Channel.SOURCE_LEGADO,
            packageName = app?.packageName ?: Channel.LEGADO_PACKAGE_KAZUSA,
            syncedAt = System.currentTimeMillis(),
            books = books.sortedByDescending { it.lastReadTime },
        )
        val bytes = snapshot.toJson().toString().toByteArray(Charsets.UTF_8)
        var ok = Channel.writeVerifiedPlain(Channel.shelfFile(Channel.SOURCE_LEGADO)) { bytes }
        if (!ok) {
            // 普通文件 IO 写不动（宿主没给存储权限）时退 MediaStore，
            // owner 变宿主，管理器有全部文件访问时照样读得到
            val ctx = app
            if (ctx != null) {
                ok = Channel.writeVerifiedMediaStore(ctx, Channel.shelfFile(Channel.SOURCE_LEGADO), bytes)
            }
        }
        if (ok) {
            lastFingerprint = fp
            lastDumpAt = System.currentTimeMillis()
            RmLog.i(TAG, "shelf dumped: ${books.size} books")
            // 第一份快照落盘是端到端打通的阶段证据，只报一次
            if (shelfStageLogged.compareAndSet(false, true)) {
                stage("first shelf snapshot written: ${books.size} books")
            }
        } else {
            stage(
                "shelf dump 写入失败： ${books.size} books，" +
                    "普通文件 IO 与 MediaStore 两条路都没写进去（通道不可写）",
            )
            RmLog.e(TAG, "shelf dump 写入失败（通道不可写）")
        }
    }

    // ---------------- 跳转 ----------------

    private fun startCmdObserver() {
        runCatching {
            val dir = Channel.baseDir
            dir.mkdirs()
            @Suppress("DEPRECATION")
            cmdObserver = object : FileObserver(dir.absolutePath, MOVED_TO or CLOSE_WRITE) {
                override fun onEvent(event: Int, path: String?) {
                    if (path == Channel.CMD_FILE) io.execute { checkOpenCommand() }
                }
            }.also { it.startWatching() }
            RmLog.d(TAG, "cmd observer started")
        }.onFailure { RmLog.w(TAG, "cmd observer 启动失败（靠前台轮询兜底）: ${it.message}") }
    }

    private fun consumedFile(): File? =
        app?.let { File(it.filesDir, "rm_consumed_nonces.txt") }

    private fun loadConsumed(): MutableList<String> {
        val f = consumedFile() ?: return ArrayList()
        return runCatching {
            if (f.isFile) f.readLines().filter { it.isNotBlank() }.toMutableList()
            else ArrayList()
        }.getOrDefault(ArrayList())
    }

    private fun markConsumed(nonce: String) {
        val f = consumedFile() ?: return
        runCatching {
            val list = loadConsumed()
            list += nonce
            while (list.size > 32) list.removeAt(0)
            f.writeText(list.joinToString("\n"))
        }
    }

    private fun checkOpenCommand() {
        val text = Channel.readPlain(Channel.CMD_FILE) ?: return
        val cmd = runCatching { OpenCommand.fromJson(JSONObject(text)) }.getOrElse {
            RmLog.w(TAG, "open_cmd 解析失败，删除: ${it.message}")
            Channel.deletePlain(Channel.CMD_FILE)
            return
        }
        if (cmd.source != Channel.SOURCE_LEGADO || cmd.bookKey.isBlank()) return
        val now = System.currentTimeMillis()
        if (cmd.ts <= 0 || now - cmd.ts > CMD_MAX_AGE_MS || cmd.ts - now > 60_000) {
            // 过期是异常路径（正常点书秒级消费），留 stage 证据便于定案
            stage(
                "open_cmd 已过期丢弃: nonce=${cmd.nonce} age=${now - cmd.ts}ms " +
                    "book=${cmd.bookKey}",
            )
            RmLog.w(TAG, "open_cmd 已过期，丢弃 nonce=${cmd.nonce}")
            Channel.deletePlain(Channel.CMD_FILE)
            return
        }
        if (cmd.nonce.isNotBlank() && loadConsumed().contains(cmd.nonce)) {
            Channel.deletePlain(Channel.CMD_FILE)
            return
        }
        // 段一证据：指令被消费（触发点可能是回前台或 FileObserver，
        // 能走到这里即消费链成立）；执行失败不删文件，下次触发重试
        stage(
            "open_cmd consumed: nonce=${cmd.nonce} book=${cmd.bookKey} " +
                "chapter=${cmd.chapterIndex} pos=${cmd.chapterPos}",
        )
        RmLog.i(
            TAG,
            "open_cmd 命中: book=${cmd.bookKey} chapter=${cmd.chapterIndex} pos=${cmd.chapterPos}",
        )
        if (executeOpen(cmd)) {
            markConsumed(cmd.nonce)
            Channel.deletePlain(Channel.CMD_FILE)
        }
    }

    /**
     * 执行打开：先把目标进度落回 books 行，再按宿主契约拉阅读页。
     * 指令里的进度本就来自 books 行（管理器记录 = 宿主最新），正常
     * 情况下这次 UPDATE 是同值落盘，作用是把宿主内存会话可能还没
     * 刷盘的进度口径与打开动作对齐；不改成任何外部值。
     */
    private fun executeOpen(cmd: OpenCommand): Boolean {
        val ctx = app ?: return false
        val path = dbFile() ?: return false
        var db: SQLiteDatabase? = null
        try {
            db = SQLiteDatabase.openDatabase(
                path.absolutePath, null, SQLiteDatabase.OPEN_READWRITE,
            )
            db.beginTransaction()
            try {
                val stmt = db.compileStatement(
                    "UPDATE books SET durChapterIndex = ?, durChapterPos = ? WHERE bookUrl = ?",
                )
                stmt.bindLong(1, cmd.chapterIndex.toLong())
                stmt.bindLong(2, cmd.chapterPos.toLong())
                stmt.bindString(3, cmd.bookKey)
                val rows = stmt.executeUpdateDelete()
                stmt.close()
                db.setTransactionSuccessful()
                // 段二证据：UPDATE 真执行了、命中几行，无条件留痕
                stage(
                    "progress landed: rows=$rows book=${cmd.bookKey} " +
                        "chapter=${cmd.chapterIndex} pos=${cmd.chapterPos}",
                )
                RmLog.i(TAG, "progress landed: rows=$rows")
                if (rows <= 0) {
                    RmLog.w(TAG, "books 里找不到这本书，仍尝试拉起阅读页")
                }
            } finally {
                db.endTransaction()
            }
        } catch (t: Throwable) {
            stage("progress 落盘失败: ${t.javaClass.name}: ${t.message}")
            RmLog.e(TAG, "progress 落盘失败", t)
            return false
        } finally {
            runCatching { db?.close() }
        }

        // 段三（v0.4.0 换路线）：v0.3.0 的外部 startActivity 路由投递
        // 真机无效（意图到了、路由没压进 Nav3 栈，只落到阅读首页）。
        // 本版主路走进程内投递：对活着的 MainActivity 直接调它自己的
        // onNewIntent —— 3.26.33 源码实核，onNewIntent 里
        // resolveStartRoute(intent) 把 book/read 解析成
        // MainRouteReadBook，再经 routeEvents（extraBufferCapacity=1）
        // 交给组合内的收集器调 MainNavigator.navigateToRoute 压栈，
        // 与书架点书的终点是同一条内部路径。宿主没活着的
        // MainActivity（冷启场景）或内部投递失败时，才退回
        // startActivity 外部投递兜底（冷启时 Content 的 remember
        // startRoutes 会读这份意图，同样成立）。
        val intent = buildReadBookIntent(ctx, cmd)
        if (deliverViaMainActivity(intent, cmd)) {
            mainHandler.postDelayed({ io.execute { dumpShelf(true) } }, 1500)
            return true
        }
        return try {
            ctx.startActivity(intent)
            stage(
                "read route launched (fallback intent): " +
                    "component=${intent.component?.className} book=${cmd.bookKey}",
            )
            RmLog.i(TAG, "read route launched (fallback intent)")
            // 打开后宿主进度可能随会话初始化再变，补抓一份
            mainHandler.postDelayed({ io.execute { dumpShelf(true) } }, 1500)
            true
        } catch (t: Throwable) {
            // 启动异常不许静默吞：原文进 stage 日志，下次凭它定案
            stage("拉起阅读页失败: ${t.javaClass.name}: ${t.message}")
            RmLog.e(TAG, "拉起阅读页失败", t)
            false
        }
    }

    /** 按 MainIntent.createReadBookIntent 契约拼路由意图（3.26.33 实核）。 */
    private fun buildReadBookIntent(ctx: android.content.Context, cmd: OpenCommand): Intent =
        Intent().apply {
            val comp = runCatching {
                ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.component
            }.getOrNull()
            if (comp != null) setComponent(comp)
            else setClassName(ctx.packageName, MAIN_ACTIVITY)
            putExtra(EXTRA_START_ROUTE, ROUTE_READ_BOOK)
            putExtra(EXTRA_BOOK_URL, cmd.bookKey)
            putExtra(EXTRA_READ_ALOUD, false)
            putExtra(EXTRA_IN_BOOKSHELF, true)
            putExtra(EXTRA_CHAPTER_CHANGED, false)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }

    /**
     * 进程内投递：主线程上对活着的 MainActivity 反射调 onNewIntent。
     * 成功/失败都留 stage 原文；没有活实例、实例已结束、反射打不中
     * 都返回 false 让调用方走外部投递兜底（fail-open）。
     */
    private fun deliverViaMainActivity(intent: Intent, cmd: OpenCommand): Boolean {
        val activity = mainActivityRef?.get()
        if (activity == null) {
            stage("internal route skipped: 没有活着的 MainActivity 实例，走外部投递兜底")
            return false
        }
        if (activity.isFinishing || activity.isDestroyed) {
            stage("internal route skipped: MainActivity 正在结束/已销毁，走外部投递兜底")
            return false
        }
        val latch = CountDownLatch(1)
        val delivered = AtomicBoolean(false)
        activity.runOnUiThread {
            try {
                findOnNewIntent(activity.javaClass).invoke(activity, intent)
                delivered.set(true)
            } catch (t: Throwable) {
                val cause = (t as? java.lang.reflect.InvocationTargetException)
                    ?.targetException ?: t
                stage(
                    "internal route failed: ${cause.javaClass.name}: ${cause.message}",
                )
                RmLog.e(TAG, "internal route 投递失败", cause)
            } finally {
                latch.countDown()
            }
        }
        val finished = runCatching { latch.await(2, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!finished) {
            stage("internal route timeout: 主线程 2 秒内没执行完，走外部投递兜底")
            return false
        }
        if (delivered.get()) {
            stage(
                "internal route delivered: MainActivity.onNewIntent -> " +
                    "MainRouteReadBook(book=${cmd.bookKey})",
            )
            RmLog.i(TAG, "internal route delivered")
        }
        return delivered.get()
    }

    /** 沿类层次找 onNewIntent(Intent)（MainActivity 自己覆写的那份）。 */
    private fun findOnNewIntent(cls: Class<*>): Method {
        var c: Class<*>? = cls
        while (c != null) {
            try {
                return c.getDeclaredMethod("onNewIntent", Intent::class.java)
                    .apply { isAccessible = true }
            } catch (e: NoSuchMethodException) {
                c = c.superclass
            }
        }
        throw NoSuchMethodException("onNewIntent not found in ${cls.name} hierarchy")
    }
}
