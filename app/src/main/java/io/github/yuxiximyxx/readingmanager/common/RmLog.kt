package io.github.yuxiximyxx.readingmanager.common

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 诊断日志：管理器进程与宿主进程共用一份实现，出口由各自 init 注入。
 *
 * - 管理器进程：写 filesDir/logs/app.log（设置里可导出）+ logcat；
 * - 宿主进程（模块）：写通道目录 module.log + LSPosed 日志（sink 里接
 *   XposedBridge.log，本类不直接引用 Xposed API，保证管理器进程加载
 *   本类时不缺类）。
 *
 * 开关 [enabled]：管理器侧由设置开关控制并镜像到通道 config.json，
 * 模块侧每次抓取周期读 config 刷新。关了之后只保留 e 级（真故障）。
 */
object RmLog {

    const val TAG = "ReadingManager"

    @Volatile
    var enabled: Boolean = true

    @Volatile
    private var sink: ((String) -> Unit)? = null

    private val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(newSink: (String) -> Unit) {
        sink = newSink
    }

    fun d(tag: String, msg: String) {
        if (!enabled) return
        emit("D", tag, msg)
    }

    fun i(tag: String, msg: String) {
        if (!enabled) return
        emit("I", tag, msg)
    }

    /**
     * 无条件输出：启动期关键里程碑专用，不受 [enabled] 门控——诊断
     * 链本身不能被诊断开关关掉，否则「为什么没日志」永远查不清。
     */
    fun always(tag: String, msg: String) {
        emit("I", tag, msg)
    }

    fun w(tag: String, msg: String) {
        emit("W", tag, msg)
    }

    fun e(tag: String, msg: String, t: Throwable? = null) {
        val full = if (t != null) "$msg :: ${t.javaClass.simpleName}: ${t.message}" else msg
        emit("E", tag, full)
    }

    private fun emit(level: String, tag: String, msg: String) {
        val line = "${timeFmt.format(Date())} $level [$tag] $msg"
        when (level) {
            "E" -> Log.e(TAG, line)
            "W" -> Log.w(TAG, line)
            else -> Log.i(TAG, line)
        }
        runCatching { sink?.invoke(line) }
    }

    /** 给一个 File 做带轮转的追加 sink（超过 512KB 轮转成 .old）。 */
    fun fileSink(file: File): (String) -> Unit {
        val checked = fileSinkChecked(file)
        return { line -> checked(line) }
    }

    /**
     * 同 [fileSink]，但返回这一行是否真写进去了——宿主进程拿它判定
     * module.log 可不可写：写失败本身必须留痕，不能再像旧版那样被
     * runCatching 静默吞掉（诊断路盲掉就是这么来的）。
     */
    fun fileSinkChecked(file: File): (String) -> Boolean {
        return { line ->
            synchronized(file) {
                runCatching {
                    file.parentFile?.mkdirs()
                    if (file.exists() && file.length() > 512 * 1024) {
                        val old = File(file.parentFile, file.name + ".old")
                        old.delete()
                        file.renameTo(old)
                    }
                    file.appendText(line + "\n", Charsets.UTF_8)
                    true
                }.getOrDefault(false)
            }
        }
    }
}
