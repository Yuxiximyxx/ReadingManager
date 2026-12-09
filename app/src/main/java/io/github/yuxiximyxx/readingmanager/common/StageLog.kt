package io.github.yuxiximyxx.readingmanager.common

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 阶段自证日志：模块在宿主进程内把 [stage] 阶段行再同步写一份到
 * 宿主自己的外部文件目录（/sdcard/Android/data/<宿主包名>/files/
 * rm_stage.log）。
 *
 * 为什么需要这条绕不开的通道：原有 module.log 走公共 Download
 * 目录，宿主进程写权限始终存疑——模块到底是「没被注入」还是
 * 「注入了但写不出日志」，靠 module.log 永远分不清。而应用写自己
 * 的 Android/data 目录不需要任何权限，这条路堵不上：
 * - 这份文件出现 = 模块确实在宿主里跑过，卡点在 Download 写入；
 * - 始终不出现 = 模块根本没被注入，定案转 LSPosed 注入层。
 *
 * 管理器侧（有全部文件访问）从 Channel.hostStageLogFile 读它，
 * 进来源页状态与日志导出。本类只在宿主进程内被 init；管理器进程
 * 不碰它（init 永远不会在管理器侧调用，write 也不）。
 */
object StageLog {

    private const val MAX_BYTES = 256 * 1024

    private val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var file: File? = null

    /** init 之前（handleLoadPackage 阶段，还没有 Context）的行先攒着。 */
    private val pending = ArrayList<String>()

    /** 在宿主 Application.onCreate 里调用：定位文件并把攒着的行落盘。 */
    fun init(context: Context) {
        val dir = runCatching { context.getExternalFilesDir(null) }.getOrNull() ?: return
        val target = File(dir, Channel.STAGE_LOG_FILE)
        synchronized(pending) {
            file = target
            trimIfHuge(target)
            val lines = pending.toList()
            pending.clear()
            lines.forEach { append(target, it) }
        }
    }

    /** 记一行阶段证据；未 init 时先进缓冲（上限 64 行，够启动期用）。 */
    fun write(msg: String) {
        val line = "${timeFmt.format(Date())} [stage] $msg"
        val current = file
        if (current != null) {
            append(current, line)
        } else {
            synchronized(pending) {
                if (pending.size < 64) pending += line
            }
        }
    }

    private fun append(target: File, line: String) {
        runCatching {
            target.parentFile?.mkdirs()
            target.appendText(line + "\n", Charsets.UTF_8)
        }
    }

    /** 防无界增长：超上限时只留最后 100 行（init 时查一次即可）。 */
    private fun trimIfHuge(target: File) {
        runCatching {
            if (target.isFile && target.length() > MAX_BYTES) {
                val tail = target.readLines().takeLast(100)
                target.writeText(tail.joinToString("\n") + "\n", Charsets.UTF_8)
            }
        }
    }
}
