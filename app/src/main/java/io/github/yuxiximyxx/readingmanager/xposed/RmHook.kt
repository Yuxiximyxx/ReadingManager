package io.github.yuxiximyxx.readingmanager.xposed

import android.app.Application
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import io.github.yuxiximyxx.readingmanager.common.Channel
import io.github.yuxiximyxx.readingmanager.common.RmLog
import io.github.yuxiximyxx.readingmanager.common.StageLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 模块入口（assets/xposed_init 指向本类）。作用域按来源分发：
 * 独立版阅读 Legado 系（io.legato.kazusa 为主、io.legado.app 同源
 * 一并认）走 [LegadoAdapter]，番茄小说谷歌版
 * （com.dragon.read.oversea.gp）走 [FanqieAdapter]：都在宿主
 * Application.onCreate 后把对应适配装进宿主进程，之后抓取/跳转
 * 全在宿主进程内完成（数据与入口都是宿主自己的，不跨进程调
 * 管理器）。
 */
class RmHook : IXposedHookLoadPackage {

    /** module.log 写失败只报一次（诊断路自己坏掉时也要留痕）。 */
    private val moduleLogFailNoted = AtomicBoolean(false)

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val isLegado = Channel.isLegadoPackage(lpparam.packageName)
        val isFanqie = Channel.isFanqiePackage(lpparam.packageName)
        if (!isLegado && !isFanqie) return
        try {
            XposedHelpers.findAndHookMethod(
                Application::class.java,
                "onCreate",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val app = param.thisObject as? Application ?: return
                        // 阶段自证通道先落地：写宿主自己 Android/data 里
                        // 的 rm_stage.log（不需要任何权限），缓冲里攒的
                        // hook installed 行一并落盘
                        StageLog.init(app)
                        // 阶段证据第一行：无条件进 LSPosed 日志——不依赖
                        // RmLog 初始化、不依赖文件可写、不受 diag 门控，
                        // 先证明「包命中了、onCreate 钩子触发了、跑在哪个进程」
                        XposedBridge.log(
                            "[ReadingManager] [stage] onCreate fired: pkg=${app.packageName} " +
                                "process=${Application.getProcessName()}",
                        )
                        StageLog.write(
                            "onCreate fired: pkg=${app.packageName} " +
                                "process=${Application.getProcessName()}",
                        )
                        // 日志出口：通道 module.log + LSPosed 日志双写；
                        // module.log 写不进去时降级为只进 LSPosed 日志，
                        // 并把「写失败」本身报一次（旧版静默吞，最难查）
                        val checkedSink =
                            RmLog.fileSinkChecked(Channel.file(Channel.MODULE_LOG_FILE))
                        RmLog.init { line ->
                            if (!checkedSink(line) &&
                                moduleLogFailNoted.compareAndSet(false, true)
                            ) {
                                XposedBridge.log(
                                    "[ReadingManager] [stage] module.log 写入失败：" +
                                        "宿主进程写不了 Download/ReadingManager 目录，" +
                                        "后续日志只进 LSPosed 日志",
                                )
                                StageLog.write(
                                    "module.log 写入失败：宿主进程写不了 " +
                                        "Download/ReadingManager 目录",
                                )
                            }
                            XposedBridge.log("[ReadingManager] $line")
                        }
                        if (isLegado) LegadoAdapter.init(app) else FanqieAdapter.init(app)
                    }
                },
            )
            XposedBridge.log(
                "[ReadingManager] [stage] hook installed: pkg=${lpparam.packageName} " +
                    "process=${lpparam.processName}",
            )
            // 此时还没有 Context，先进 StageLog 缓冲，onCreate 里 init 时落盘
            StageLog.write(
                "hook installed: pkg=${lpparam.packageName} " +
                    "process=${lpparam.processName}",
            )
        } catch (t: Throwable) {
            XposedBridge.log(
                "[ReadingManager] hook install FAILED: ${t.javaClass.name}: ${t.message}",
            )
            StageLog.write("hook install FAILED: ${t.javaClass.name}: ${t.message}")
        }
    }
}
