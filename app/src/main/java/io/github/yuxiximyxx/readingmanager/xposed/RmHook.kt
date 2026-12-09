package io.github.yuxiximyxx.readingmanager.xposed

import android.app.Application
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import io.github.yuxiximyxx.readingmanager.common.Channel
import io.github.yuxiximyxx.readingmanager.common.RmLog

/**
 * 模块入口（assets/xposed_init 指向本类）。第一期作用域只有
 * 独立版阅读 Legado 系（io.legado.kazusa 为主、io.legado.app 同源
 * 一并认）：在宿主 Application.onCreate 后把 [LegadoAdapter] 装进
 * 宿主进程，之后抓取/跳转全在宿主进程内完成（数据与入口都是宿主
 * 自己的，不跨进程调管理器）。
 */
class RmHook : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (!Channel.isLegadoPackage(lpparam.packageName)) return
        try {
            XposedHelpers.findAndHookMethod(
                Application::class.java,
                "onCreate",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val app = param.thisObject as? Application ?: return
                        // 日志出口：通道 module.log + LSPosed 日志双写
                        RmLog.init { line ->
                            RmLog.fileSink(Channel.file(Channel.MODULE_LOG_FILE)).invoke(line)
                            XposedBridge.log("[ReadingManager] $line")
                        }
                        LegadoAdapter.init(app)
                    }
                },
            )
            XposedBridge.log(
                "[ReadingManager] hook installed: Application.onCreate (${lpparam.packageName})",
            )
        } catch (t: Throwable) {
            XposedBridge.log("[ReadingManager] hook install FAILED: ${t.message}")
        }
    }
}
