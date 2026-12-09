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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 番茄小说谷歌版适配（跑在番茄进程内）。静态摸底结论
 * （fanqie-sample/RECON-FANQIE-GP.md，样本 7.4.3.32 / vc74332 实测）：
 *
 * - 本地存储是两套 Room 库，按账号分目录放在 files/<uid>/ 下：
 *   reading_db_<uid>（DBManager）有 t_bookshelf（书架成员，
 *   is_delete=0 在架）、t_book（书名/作者/封面/serial_count 总章数/
 *   last_chapter_title）、t_book_record（阅读记录，元数据兜底）、
 *   t_book_progress（进度兜底）、t_local_book（本地导入书）；
 *   reader_db_<uid>（ReaderDBManager）有 reader_book_progress
 *   （阅读器自己的进度真相：chapter_index/chapter_title/page_index/
 *   ms_timestamp，主键 book_id）。
 * - 打开通路：阅读器是独立 Activity
 *   com.dragon.read.reader.ui.ReaderActivity，onCreate 只认 bookId
 *   决定装载哪本书（另收 book_type / book_filepath 等），打开后
 *   阅读器按 reader_book_progress 自行续读——落点不需要回写，
 *   管理器记录与宿主真相源同源。
 *
 * 本类只按表名/列名读它的数据、按它的 Activity 契约发 Intent，
 * 不引用番茄的任何类；列集合先 PRAGMA 探明，宿主小版本改表时
 * 降级不崩（fail-open）。
 */
object FanqieAdapter {

    private const val TAG = "fanqie"
    private const val READER_ACTIVITY = "com.dragon.read.reader.ui.ReaderActivity"
    private const val CMD_MAX_AGE_MS = 10 * 60 * 1000L

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "rm-fanqie-io").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inited = AtomicBoolean(false)

    @Volatile
    private var app: Application? = null

    @Volatile
    private var lastFingerprint: String = ""

    @Volatile
    private var lastDumpAt: Long = 0L

    private var cmdObserver: FileObserver? = null

    private val dbStageLogged = AtomicBoolean(false)
    private val shelfStageLogged = AtomicBoolean(false)

    /** 阶段证据三写，与 LegadoAdapter 同纪律（见那边的注释）。 */
    private fun stage(msg: String) {
        XposedBridge.log("[ReadingManager] [stage] $msg")
        RmLog.always(TAG, "[stage] $msg")
        StageLog.write(msg)
    }

    fun init(application: Application) {
        if (!inited.compareAndSet(false, true)) return
        app = application
        // 只在主进程干活（番茄的推送等子进程不碰）：主进程名 == 包名
        val process = Application.getProcessName()
        stage(
            "adapter init (fanqie): pkg=${application.packageName} process=$process " +
                "main=${process == application.packageName}",
        )
        if (process != application.packageName) {
            RmLog.i(TAG, "skip non-main process: $process")
            return
        }
        RmLog.enabled = Channel.readDiagEnabled(true)
        RmLog.i(TAG, "fanqie adapter init, diag=${RmLog.enabled}")

        application.registerActivityLifecycleCallbacks(object :
            Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                io.execute {
                    checkOpenCommand()
                    if (System.currentTimeMillis() - lastDumpAt > 20_000) dumpShelf(false)
                }
            }

            override fun onActivityPaused(activity: Activity) {
                // 离开阅读页时宿主刚把进度落盘，顺手抓一份最新书架
                io.execute { dumpShelf(false) }
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })

        stage("adapter ready (fanqie): pkg=${application.packageName}")
        startCmdObserver()
        mainHandler.postDelayed({ io.execute { dumpShelf(true) } }, 2500)
        mainHandler.post(object : Runnable {
            override fun run() {
                io.execute {
                    RmLog.enabled = Channel.readDiagEnabled(RmLog.enabled)
                    dumpShelf(false)
                }
                mainHandler.postDelayed(this, 30_000)
            }
        })
        RmLog.i(TAG, "fanqie adapter ready")
    }

    // ---------------- 库文件发现 ----------------

    /**
     * 两套 Room 库按账号分目录：files/<uid>/reading_db_<uid> 与
     * reader_db_<uid>。不猜 uid：枚举 filesDir 与其一级子目录，
     * 按文件名前缀认库（排除 -wal/-shm/-journal 附属文件）。
     */
    private data class DbSet(val readingDb: File?, val readerDb: File?)

    private fun findDbSets(): List<DbSet> {
        val ctx = app ?: return emptyList()
        val filesDir = runCatching { ctx.filesDir }.getOrNull() ?: return emptyList()
        val dirs = ArrayList<File>()
        dirs += filesDir
        filesDir.listFiles()?.forEach { if (it.isDirectory) dirs += it }
        val out = ArrayList<DbSet>()
        for (dir in dirs) {
            val reading = dir.listFiles()?.firstOrNull {
                it.isFile && it.name.startsWith("reading_db_") &&
                    !it.name.contains("-")
            }
            val reader = dir.listFiles()?.firstOrNull {
                it.isFile && it.name.startsWith("reader_db_") &&
                    !it.name.contains("-")
            }
            if (reading != null || reader != null) out += DbSet(reading, reader)
        }
        if (dbStageLogged.compareAndSet(false, true) || out.isEmpty()) {
            stage(
                "fanqie db 发现: ${out.size} 套 " +
                    out.joinToString("; ") {
                        "[reading=${it.readingDb?.name} reader=${it.readerDb?.name}]"
                    },
            )
        }
        return out
    }

    // ---------------- 抓取 ----------------

    private fun openRo(file: File): SQLiteDatabase? = runCatching {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
    }.getOrElse {
        RmLog.w(TAG, "打开 ${file.name} 失败: ${it.message}")
        null
    }

    private fun tableCols(db: SQLiteDatabase, table: String): Set<String> {
        val cols = HashSet<String>()
        runCatching {
            db.rawQuery("PRAGMA table_info($table)", null)?.use { c ->
                val nameIdx = c.getColumnIndex("name")
                while (c.moveToNext()) cols += c.getString(nameIdx)
            }
        }
        return cols
    }

    /** 时间戳归一：秒级（< 1e11）放大到毫秒，毫秒级原样。 */
    private fun normTs(v: Long): Long = if (v in 1 until 100_000_000_000L) v * 1000 else v

    private class ProgressRow(
        val chapterIndex: Int,
        val chapterTitle: String,
        val pageIndex: Int,
        val ts: Long,
    )

    private class MetaRow(
        val name: String,
        val author: String,
        val cover: String,
        val totalChapters: Int,
        val latestChapterTitle: String,
    )

    /** 读一套库（一个账号目录）出全部书目；多账号时由上层按 bookKey 合并。 */
    private fun readOneSet(set: DbSet): List<BookEntry> {
        val out = LinkedHashMap<String, BookEntry>()

        // 阅读器进度（reader_db.reader_book_progress）：进度第一真相源
        val readerProgress = HashMap<String, ProgressRow>()
        set.readerDb?.let { f ->
            openRo(f)?.let { db ->
                try {
                    val cols = tableCols(db, "reader_book_progress")
                    if (cols.isNotEmpty()) {
                        fun col(name: String, alias: String, dflt: String): String =
                            if (name in cols) "$name AS $alias" else "$dflt AS $alias"
                        val sql = "SELECT book_id AS k, " +
                            col("chapter_index", "ci", "0") + ", " +
                            col("chapter_title", "ct", "''") + ", " +
                            col("page_index", "pi", "0") + ", " +
                            col("ms_timestamp", "ts", "0") +
                            " FROM reader_book_progress"
                        db.rawQuery(sql, null)?.use { c ->
                            while (c.moveToNext()) {
                                val k = c.getString(0) ?: continue
                                readerProgress[k] = ProgressRow(
                                    chapterIndex = c.getInt(1),
                                    chapterTitle = c.getString(2) ?: "",
                                    pageIndex = c.getInt(3),
                                    ts = normTs(c.getLong(4)),
                                )
                            }
                        }
                    }
                } catch (t: Throwable) {
                    RmLog.w(TAG, "reader_book_progress 读取失败: ${t.message}")
                } finally {
                    runCatching { db.close() }
                }
            }
        }

        set.readingDb?.let { f ->
            openRo(f)?.let { db ->
                try {
                    // 书目元数据 t_book
                    val meta = HashMap<String, MetaRow>()
                    val bookCols = tableCols(db, "t_book")
                    if (bookCols.isNotEmpty()) {
                        fun col(name: String, alias: String): String =
                            if (name in bookCols) "$name AS $alias" else "'' AS $alias"
                        val sql = "SELECT book_id AS k, " +
                            col("name", "n") + ", " + col("author", "a") + ", " +
                            col("cover_url", "cov") + ", " + col("serial_count", "sc") + ", " +
                            col("last_chapter_title", "lct") + " FROM t_book"
                        db.rawQuery(sql, null)?.use { c ->
                            while (c.moveToNext()) {
                                val k = c.getString(0) ?: continue
                                meta[k] = MetaRow(
                                    name = c.getString(1) ?: "",
                                    author = c.getString(2) ?: "",
                                    cover = c.getString(3) ?: "",
                                    totalChapters = (c.getString(4) ?: "")
                                        .trim().toIntOrNull() ?: 0,
                                    latestChapterTitle = c.getString(5) ?: "",
                                )
                            }
                        }
                    }
                    // 元数据兜底 t_book_record（有些书只在阅读记录里有名字）
                    val recCols = tableCols(db, "t_book_record")
                    if (recCols.isNotEmpty()) {
                        fun col(name: String, alias: String): String =
                            if (name in recCols) "$name AS $alias" else "'' AS $alias"
                        val delFilter =
                            if ("is_delete" in recCols) " WHERE is_delete = 0" else ""
                        val sql = "SELECT book_id AS k, " +
                            col("book_name", "n") + ", " + col("author_name", "a") + ", " +
                            col("cover_url", "cov") + " FROM t_book_record" + delFilter
                        runCatching {
                            db.rawQuery(sql, null)?.use { c ->
                                while (c.moveToNext()) {
                                    val k = c.getString(0) ?: continue
                                    if (k !in meta) {
                                        meta[k] = MetaRow(
                                            name = c.getString(1) ?: "",
                                            author = c.getString(2) ?: "",
                                            cover = c.getString(3) ?: "",
                                            totalChapters = 0,
                                            latestChapterTitle = "",
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // 进度兜底 t_book_progress（阅读器表没有时用）
                    val fallbackProgress = HashMap<String, ProgressRow>()
                    val progCols = tableCols(db, "t_book_progress")
                    if (progCols.isNotEmpty()) {
                        fun col(name: String, alias: String, dflt: String): String =
                            if (name in progCols) "$name AS $alias" else "$dflt AS $alias"
                        val sql = "SELECT book_id AS k, " +
                            col("chapter_index", "ci", "0") + ", " +
                            col("chapter_title", "ct", "''") + ", " +
                            col("page_index", "pi", "0") + ", " +
                            col("update_time", "ts", "0") + " FROM t_book_progress"
                        runCatching {
                            db.rawQuery(sql, null)?.use { c ->
                                while (c.moveToNext()) {
                                    val k = c.getString(0) ?: continue
                                    fallbackProgress[k] = ProgressRow(
                                        chapterIndex = c.getInt(1),
                                        chapterTitle = c.getString(2) ?: "",
                                        pageIndex = c.getInt(3),
                                        ts = normTs(c.getLong(4)),
                                    )
                                }
                            }
                        }
                    }
                    // 书架成员 t_bookshelf（is_delete=0 才在架）
                    val shelfCols = tableCols(db, "t_bookshelf")
                    if (shelfCols.isNotEmpty()) {
                        fun col(name: String, alias: String, dflt: String): String =
                            if (name in shelfCols) "$name AS $alias" else "$dflt AS $alias"
                        val delFilter =
                            if ("is_delete" in shelfCols) " WHERE is_delete = 0" else ""
                        val sql = "SELECT book_id AS k, " +
                            col("update_time", "ut", "0") +
                            " FROM t_bookshelf" + delFilter
                        db.rawQuery(sql, null)?.use { c ->
                            while (c.moveToNext()) {
                                val k = c.getString(0) ?: continue
                                val m = meta[k] ?: MetaRow("", "", "", 0, "")
                                val p = readerProgress[k] ?: fallbackProgress[k]
                                out[k] = BookEntry(
                                    source = Channel.SOURCE_FANQIE,
                                    bookKey = k,
                                    name = m.name,
                                    author = m.author,
                                    coverUrl = m.cover,
                                    chapterIndex = p?.chapterIndex ?: -1,
                                    chapterTitle = p?.chapterTitle ?: "",
                                    chapterPos = p?.pageIndex ?: 0,
                                    totalChapters = m.totalChapters,
                                    latestChapterTitle = m.latestChapterTitle,
                                    lastReadTime = p?.ts
                                        ?: normTs(c.getLong(1)),
                                    originName = "",
                                )
                            }
                        }
                    }
                    // 本地导入书 t_local_book（自成书架，不在 t_bookshelf 里）
                    val localCols = tableCols(db, "t_local_book")
                    if (localCols.isNotEmpty()) {
                        fun col(name: String, alias: String, dflt: String): String =
                            if (name in localCols) "$name AS $alias" else "$dflt AS $alias"
                        val sql = "SELECT book_id AS k, " +
                            col("book_name", "n", "''") + ", " +
                            col("cover_url", "cov", "''") + ", " +
                            col("last_chapter_title", "lct", "''") + ", " +
                            col("progress_rate", "pr", "0") + ", " +
                            col("progress_update_time", "put", "0") + ", " +
                            col("bookshelf_update_time", "sut", "0") +
                            " FROM t_local_book"
                        runCatching {
                            db.rawQuery(sql, null)?.use { c ->
                                while (c.moveToNext()) {
                                    val k = c.getString(0) ?: continue
                                    if (k in out) continue
                                    val rate = c.getDouble(4)
                                    // 本地书没有章节序：进度率折算成章内
                                    // 位置标记（>0 即已开读），分组判据
                                    // 据此落「在读」而不是「未读」
                                    val pos = if (rate > 0) {
                                        (rate * 10_000).toInt().coerceAtLeast(1)
                                    } else 0
                                    val put = normTs(c.getLong(5))
                                    out[k] = BookEntry(
                                        source = Channel.SOURCE_FANQIE,
                                        bookKey = k,
                                        name = c.getString(1) ?: "",
                                        author = "",
                                        coverUrl = c.getString(2) ?: "",
                                        chapterIndex = -1,
                                        chapterTitle = c.getString(3) ?: "",
                                        chapterPos = pos,
                                        totalChapters = 0,
                                        latestChapterTitle = "",
                                        lastReadTime = if (put > 0) put
                                        else normTs(c.getLong(6)),
                                        originName = "本地导入",
                                    )
                                }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    stage("fanqie reading_db 读取失败: ${t.javaClass.name}: ${t.message}")
                    RmLog.e(TAG, "reading_db 读取失败", t)
                } finally {
                    runCatching { db.close() }
                }
            }
        }
        return out.values.toList()
    }

    private fun readBooks(): List<BookEntry>? {
        val sets = findDbSets()
        if (sets.isEmpty()) {
            RmLog.w(TAG, "没找到番茄的 reading_db/reader_db（宿主还没建库？）")
            return null
        }
        val merged = LinkedHashMap<String, BookEntry>()
        for (set in sets) {
            for (b in readOneSet(set)) {
                val old = merged[b.bookKey]
                if (old == null || b.lastReadTime >= old.lastReadTime) {
                    merged[b.bookKey] = b
                }
            }
        }
        return merged.values.toList()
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

    private fun dumpShelf(force: Boolean) {
        val books = readBooks() ?: return
        val fp = fingerprint(books)
        if (!force && fp == lastFingerprint) return
        val snapshot = ShelfSnapshot(
            source = Channel.SOURCE_FANQIE,
            packageName = app?.packageName ?: Channel.FANQIE_PACKAGE,
            syncedAt = System.currentTimeMillis(),
            books = books.sortedByDescending { it.lastReadTime },
        )
        val bytes = snapshot.toJson().toString().toByteArray(Charsets.UTF_8)
        var ok = Channel.writeVerifiedPlain(Channel.shelfFile(Channel.SOURCE_FANQIE)) { bytes }
        if (!ok) {
            val ctx = app
            if (ctx != null) {
                ok = Channel.writeVerifiedMediaStore(
                    ctx, Channel.shelfFile(Channel.SOURCE_FANQIE), bytes,
                )
            }
        }
        if (ok) {
            lastFingerprint = fp
            lastDumpAt = System.currentTimeMillis()
            RmLog.i(TAG, "fanqie shelf dumped: ${books.size} books")
            if (shelfStageLogged.compareAndSet(false, true)) {
                stage("first shelf snapshot written (fanqie): ${books.size} books")
            }
        } else {
            stage(
                "fanqie shelf dump 写入失败： ${books.size} books，" +
                    "普通文件 IO 与 MediaStore 两条路都没写进去（通道不可写）",
            )
            RmLog.e(TAG, "fanqie shelf dump 写入失败（通道不可写）")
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
        if (cmd.source != Channel.SOURCE_FANQIE || cmd.bookKey.isBlank()) return
        val now = System.currentTimeMillis()
        if (cmd.ts <= 0 || now - cmd.ts > CMD_MAX_AGE_MS || cmd.ts - now > 60_000) {
            stage(
                "open_cmd 已过期丢弃 (fanqie): nonce=${cmd.nonce} age=${now - cmd.ts}ms " +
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
        stage(
            "open_cmd consumed (fanqie): nonce=${cmd.nonce} book=${cmd.bookKey} " +
                "chapter=${cmd.chapterIndex} pos=${cmd.chapterPos}",
        )
        RmLog.i(
            TAG,
            "open_cmd 命中 (fanqie): book=${cmd.bookKey} chapter=${cmd.chapterIndex}",
        )
        if (executeOpen(cmd)) {
            markConsumed(cmd.nonce)
            Channel.deletePlain(Channel.CMD_FILE)
        }
    }

    /** 打开参数：book_type 与本地书文件路径（开书时现查，不进快照）。 */
    private class OpenInfo(val bookType: Int?, val filePath: String?)

    private fun lookupOpenInfo(bookId: String): OpenInfo? {
        for (set in findDbSets()) {
            val f = set.readingDb ?: continue
            val db = openRo(f) ?: continue
            try {
                var bookType: Int? = null
                var filePath: String? = null
                val shelfCols = tableCols(db, "t_bookshelf")
                if ("book_type" in shelfCols) {
                    runCatching {
                        db.rawQuery(
                            "SELECT book_type FROM t_bookshelf WHERE book_id = ? LIMIT 1",
                            arrayOf(bookId),
                        )?.use { c -> if (c.moveToFirst()) bookType = c.getInt(0) }
                    }
                }
                val localCols = tableCols(db, "t_local_book")
                if ("file_path" in localCols) {
                    val typeCol = if ("book_type" in localCols) "book_type" else "-1"
                    runCatching {
                        db.rawQuery(
                            "SELECT file_path, $typeCol FROM t_local_book " +
                                "WHERE book_id = ? LIMIT 1",
                            arrayOf(bookId),
                        )?.use { c ->
                            if (c.moveToFirst()) {
                                filePath = c.getString(0)
                                if (bookType == null && c.getInt(1) >= 0) {
                                    bookType = c.getInt(1)
                                }
                            }
                        }
                    }
                }
                if (bookType != null || filePath != null) return OpenInfo(bookType, filePath)
            } catch (t: Throwable) {
                RmLog.w(TAG, "lookupOpenInfo 失败: ${t.message}")
            } finally {
                runCatching { db.close() }
            }
        }
        return null
    }

    /**
     * 执行打开：不需要回写进度——ReaderActivity 打开书后按
     * reader_book_progress 自行续读，管理器手里的记录正是从那张表
     * 抓的（单向真相源同源）。这里只按宿主契约把阅读器拉起来：
     * bookId 决定装载哪本书，book_type / book_filepath 按库存值带上。
     */
    private fun executeOpen(cmd: OpenCommand): Boolean {
        val ctx = app ?: return false
        val info = lookupOpenInfo(cmd.bookKey)
        stage(
            "progress landing (fanqie): 无需回写，阅读器按 reader_book_progress " +
                "自行续读到记录章; book_type=${info?.bookType} local=${info?.filePath != null}",
        )
        return try {
            val intent = Intent().apply {
                setClassName(ctx.packageName, READER_ACTIVITY)
                putExtra("bookId", cmd.bookKey)
                info?.bookType?.let { putExtra("book_type", it) }
                if (!info?.filePath.isNullOrBlank()) {
                    putExtra("book_filepath", info?.filePath)
                }
                putExtra("from", "ReadingManager")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            stage(
                "reader launched (fanqie): bookId=${cmd.bookKey} " +
                    "chapter(记录)=${cmd.chapterIndex}",
            )
            RmLog.i(TAG, "reader launched (fanqie): book=${cmd.bookKey}")
            mainHandler.postDelayed({ io.execute { dumpShelf(true) } }, 1500)
            true
        } catch (t: Throwable) {
            stage("打开番茄阅读页失败: ${t.javaClass.name}: ${t.message}")
            RmLog.e(TAG, "打开番茄阅读页失败", t)
            false
        }
    }
}
