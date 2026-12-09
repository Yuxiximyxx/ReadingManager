package io.github.yuxiximyxx.readingmanager.common

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File

/**
 * 跨软件同步通道：公共 Download 目录下的文件通道（不用 Provider 直连
 * 当唯一通道——MagicOS 会挡未运行应用的 Provider 解析，小星线已有教训）。
 *
 * 目录 /sdcard/Download/ReadingManager/：
 * - legado_shelf.json —— 模块在 Legado 进程内抓 books 表后整份写入，
 *   管理器整份读（抓取是单向真相源）；
 * - open_cmd.json —— 管理器点书后写入的打开指令，模块消费后删除，
 *   nonce 防重复执行；
 * - config.json —— 管理器写的配置（第一期只有诊断日志开关），模块读；
 * - module.log —— 模块侧诊断日志（管理器导出时一并带上，能读则读）。
 *
 * 写入纪律照魔方 ShadeClock v1.12.1 的定案：进程内串行锁、删旧候选
 * →写→回读校验、最多 3 轮、轮间退避；普通文件 IO 走 tmp+rename 原子
 * 落盘。两侧进程都能直接跑本文件：模块侧只用普通文件 IO（宿主有存
 * 储权限时）并带 MediaStore 兜底，管理器侧有全部文件访问时走普通
 * 文件 IO、没有时走 MediaStore 写自己名下的文件。
 */
object Channel {

    const val REL_DIR = "Download/ReadingManager"
    const val SHELF_FILE = "legado_shelf.json"
    const val CMD_FILE = "open_cmd.json"
    const val CONFIG_FILE = "config.json"
    const val MODULE_LOG_FILE = "module.log"
    const val NOMEDIA = ".nomedia"

    const val SOURCE_LEGADO = "legado"
    const val SOURCE_FANQIE = "fanqie"

    /** 番茄小说谷歌版（GP）包名，与国内版 com.dragon.read 是两个包。 */
    const val FANQIE_PACKAGE = "com.dragon.read.oversea.gp"

    fun isFanqiePackage(pkg: String?): Boolean = pkg == FANQIE_PACKAGE

    /** 每来源一份书架快照文件：<source>_shelf.json（legado 与旧名一致）。 */
    fun shelfFile(source: String): String = "${source}_shelf.json"

    /** 小乐在用的阅读是 MD3 版（kazusa 构建），这是主目标包。 */
    const val LEGADO_PACKAGE_KAZUSA = "io.legato.kazusa"

    /** 上游原版包名，同源（类名仍 io.legado.app.*、legado.db 同构），一并可认。 */
    const val LEGADO_PACKAGE = "io.legado.app"

    /** 适配层认的 Legado 系包名集合：hook 入口与作用域都按这个判。 */
    val LEGADO_PACKAGES: Set<String> = setOf(LEGADO_PACKAGE_KAZUSA, LEGADO_PACKAGE)

    fun isLegadoPackage(pkg: String?): Boolean = pkg != null && pkg in LEGADO_PACKAGES

    val baseDir: File
        get() = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "ReadingManager",
        )

    fun file(name: String): File = File(baseDir, name)

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    /** 阶段自证日志文件名（模块写在宿主私有外部目录，见 StageLog）。 */
    const val STAGE_LOG_FILE = "rm_stage.log"

    /**
     * 某宿主包私有外部目录里的阶段日志路径：
     * /sdcard/Android/data/<宿主包名>/files/rm_stage.log。宿主写自己
     * 的 Android/data 不需要任何权限；管理器读它靠全部文件访问。
     */
    fun hostStageLogFile(pkg: String): File = File(
        Environment.getExternalStorageDirectory(),
        "Android/data/$pkg/files/$STAGE_LOG_FILE",
    )

    // ---------- 普通文件 IO ----------

    fun readPlain(name: String): String? = runCatching {
        val f = file(name)
        if (f.isFile) f.readText(Charsets.UTF_8) else null
    }.getOrNull()

    /** tmp + rename 原子写，写完回读比对。 */
    fun writePlainAtomic(name: String, bytes: ByteArray): Boolean {
        val dir = baseDir
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, name)
        val tmp = File(dir, "$name.tmp-${android.os.Process.myPid()}")
        return runCatching {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                // rename 失败（跨卷/目标被占用）时退化为直接覆盖
                target.writeBytes(bytes)
                tmp.delete()
            }
            val back = target.readBytes()
            back.contentEquals(bytes)
        }.getOrElse {
            RmLog.w("channel", "writePlainAtomic $name 失败: ${it.message}")
            false
        }
    }

    fun deletePlain(name: String): Boolean = runCatching {
        val f = file(name)
        !f.exists() || f.delete()
    }.getOrDefault(false)

    // ---------- 校验写入（串行 + 重试，照魔方 v1.12.1） ----------

    private val verifiedLock = Any()

    /**
     * 普通文件 IO 版校验写入：每轮重新生成内容（带新时间戳防旧内容
     * 冒充）→原子写→回读校验，最多 3 轮。模块侧与管理器侧（有全部
     * 文件访问时）共用。
     */
    fun writeVerifiedPlain(name: String, content: () -> ByteArray): Boolean =
        synchronized(verifiedLock) {
            ensureNomedia()
            for (attempt in 1..3) {
                val bytes = content()
                if (writePlainAtomic(name, bytes)) return@synchronized true
                RmLog.w("channel", "writeVerifiedPlain $name 第 $attempt 轮未过校验")
                if (attempt < 3) sleep(if (attempt == 1) 200L else 500L)
            }
            RmLog.e("channel", "writeVerifiedPlain $name：3 轮均失败")
            false
        }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun ensureNomedia() {
        runCatching {
            val dir = baseDir
            if (!dir.exists()) dir.mkdirs()
            val nm = File(dir, NOMEDIA)
            if (!nm.exists()) nm.createNewFile()
        }
    }

    // ---------- MediaStore 兜底（写自己名下的文件） ----------

    private fun nameRegex(name: String): Regex {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        return Regex("""${Regex.escape(base)}( \(\d+\))?${Regex.escape(ext)}""")
    }

    private data class OwnFile(val uri: Uri, val displayName: String)

    private fun listOwnFiles(context: Context, regex: Regex): List<OwnFile> {
        val out = ArrayList<OwnFile>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
        )
        val selection = MediaStore.Files.FileColumns.RELATIVE_PATH + " = ?"
        val args = arrayOf("$REL_DIR/")
        runCatching {
            context.contentResolver.query(collection, projection, selection, args, null)
                ?.use { c ->
                    val idIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val nameIdx =
                        c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    while (c.moveToNext()) {
                        val dn = c.getString(nameIdx) ?: continue
                        if (regex.matches(dn)) {
                            out += OwnFile(
                                Uri.withAppendedPath(collection, c.getLong(idIdx).toString()),
                                dn,
                            )
                        }
                    }
                }
        }.onFailure { RmLog.w("channel", "listOwnFiles 失败: ${it.message}") }
        return out
    }

    private fun readOwn(context: Context, uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull()

    private fun deleteOwn(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.delete(uri, null, null) > 0
    }.getOrDefault(false)

    /**
     * MediaStore 版校验写入：删尽本应用名下同名候选 → insert 一份 →
     * 回读校验。管理器未拿到全部文件访问时写指令/配置走这条；模块侧
     * 普通文件 IO 失败时也走这条（owner 变成宿主，管理器有全部文件
     * 访问时照样能读）。
     */
    fun writeVerifiedMediaStore(context: Context, name: String, bytes: ByteArray): Boolean =
        synchronized(verifiedLock) {
            val regex = nameRegex(name)
            for (attempt in 1..3) {
                for (f in listOwnFiles(context, regex)) deleteOwn(context, f.uri)
                val uri = insertMediaStore(context, name, bytes)
                if (uri != null) {
                    val back = readOwn(context, uri)
                    if (back != null && back.contentEquals(bytes)) return@synchronized true
                    RmLog.w("channel", "writeVerifiedMediaStore $name 第 $attempt 轮回读未过")
                } else {
                    RmLog.w("channel", "writeVerifiedMediaStore $name 第 $attempt 轮 insert 失败")
                }
                if (attempt < 3) sleep(if (attempt == 1) 200L else 500L)
            }
            RmLog.e("channel", "writeVerifiedMediaStore $name：3 轮均失败")
            false
        }

    private fun insertMediaStore(context: Context, name: String, bytes: ByteArray): Uri? {
        val collection = MediaStore.Files.getContentUri("external")
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, "$REL_DIR/")
            put(MediaStore.Files.FileColumns.MIME_TYPE, "application/octet-stream")
        }
        return runCatching {
            val uri = context.contentResolver.insert(collection, values) ?: return null
            val ok = context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(bytes)
                true
            } ?: false
            if (ok) uri else {
                deleteOwn(context, uri)
                null
            }
        }.getOrElse {
            RmLog.w("channel", "insertMediaStore $name 失败: ${it.message}")
            null
        }
    }

    /** 读通道文件：普通文件 IO 优先，其次 MediaStore 查本应用名下候选（按修改时间新者先）。 */
    fun readChannel(context: Context, name: String): String? {
        readPlain(name)?.let { return it }
        val regex = nameRegex(name)
        val files = listOwnFiles(context, regex)
        for (f in files) {
            val data = readOwn(context, f.uri) ?: continue
            return data.toString(Charsets.UTF_8)
        }
        return null
    }

    // ---------- 配置（诊断开关） ----------

    /** 读诊断开关：config.json 的 diag 字段，读不到按 [fallback]。 */
    fun readDiagEnabled(fallback: Boolean): Boolean {
        val text = readPlain(CONFIG_FILE) ?: return fallback
        return runCatching { JSONObject(text).optBoolean("diag", fallback) }
            .getOrDefault(fallback)
    }

    fun configJson(diag: Boolean): ByteArray =
        JSONObject().put("version", 1).put("diag", diag).put("ts", System.currentTimeMillis())
            .toString().toByteArray(Charsets.UTF_8)
}
