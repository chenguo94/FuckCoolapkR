package org.fuck.coolapk.hook

import org.fuck.coolapk.CoolContext
import org.fuck.coolapk.base.BaseHook
import org.fuck.coolapk.utils.OwnSP
import org.fuck.coolapk.utils.hookBeforeMethod
import org.fuck.coolapk.utils.log

/**
 * 屏蔽腾讯图灵盾（Turing / YAQ）风控 so 的动态加载，以缩短冷启动时间。
 *
 * 酷安在启动阶段会动态下载并加载以下 so（位于 app_e_qq_com_plugin 插件目录下）：
 *   libyaqpro.*.so / libyaqbasic.*.so / libturingau.*.so
 * 这些 so 由 Java 层通过 System.load(绝对路径) 加载，其 JNI_OnLoad 在主线程
 * 做大量风控初始化，是冷启动 Skipped frames / 主线程卡死的来源之一。
 *
 * 策略：在 System.load / System.loadLibrary 的 before 钩子里匹配 so 文件名，
 * 命中图灵盾特征时直接返回（param.result = null），使原加载不执行，
 * 从而跳过 so 映射与 JNI_OnLoad，达到加速目的。
 *
 * 默认关闭（key: disableTuring）。原因：全局 hook java.lang.System 的方法会干扰宿主
 * so 加载链路，实测触发酷安 16.7+ 反篡改检测并导致进程反复自杀。仅在明确知晓风险时开启。
 * 若开启后 so 仍被加载，或出现闪退，请关闭本开关。
 */
class DisableTuring : BaseHook() {

    // 图灵盾 so 的文件名特征（命中任意一个即拦截）
    private val turingMarkers = listOf(
        "libyaq",        // libyaqpro / libyaqbasic
        "libturing",     // libturingau
        "yaqpro",
        "yaqbasic",
        "turingau"
    )

    private fun isTuringSo(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        val lower = name.lowercase()
        return turingMarkers.any { lower.contains(it) }
    }

    override fun init() {
        // 默认关闭：System.load/loadLibrary 的全局 before 钩子会干扰宿主 so 加载链路，
        // 触发酷安 16.7+ 的反篡改检测并导致进程自杀（实测）。仅在用户明确开启时启用。
        val enabled = runCatching { OwnSP.ownSP.getBoolean("disableTuring", false) }
            .getOrDefault(false)

        if (!enabled) {
            log("DisableTuring: disabled by settings")
            return
        }

        runCatching {
            "java.lang.System".hookBeforeMethod(
                CoolContext.classLoader,
                "load",
                String::class.java
            ) { param ->
                val path = param.args[0] as? String
                if (isTuringSo(path)) {
                    log("DisableTuring: blocked System.load($path)")
                    param.result = null
                }
            }
        }.onFailure { log(it) }

        runCatching {
            "java.lang.System".hookBeforeMethod(
                CoolContext.classLoader,
                "loadLibrary",
                String::class.java
            ) { param ->
                val lib = param.args[0] as? String
                if (isTuringSo(lib)) {
                    log("DisableTuring: blocked System.loadLibrary($lib)")
                    param.result = null
                }
            }
        }.onFailure { log(it) }

        log("DisableTuring: hooks installed")
    }
}
