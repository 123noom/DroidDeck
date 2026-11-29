package com.droiddeck.launcher.core

import android.content.Context

/**
 * 桌面办公版（cn34）新增的设置项存储。
 *
 * 设计原则：只存用户的选择，不在这里执行业务逻辑。
 * 每一项的「是否真的生效」由各自的功能实现负责，UI 不假装。
 */
object DesktopPrefs {
    private const val FILE = "desktop-settings"

    // CPU 核心：all = 全部核心；big = 只用大核（省电）；little = 只用小核
    const val CPU_ALL = "all"
    const val CPU_BIG = "big"
    const val CPU_LITTLE = "little"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun cpuMode(c: Context): String = prefs(c).getString("cpuMode", CPU_ALL) ?: CPU_ALL
    fun setCpuMode(c: Context, mode: String) = prefs(c).edit().putString("cpuMode", mode).apply()

    /** 内存上限（MB）。0 = 不限制。 */
    fun memoryLimitMb(c: Context): Int = prefs(c).getInt("memoryLimitMb", 0)
    fun setMemoryLimitMb(c: Context, mb: Int) = prefs(c).edit().putInt("memoryLimitMb", mb).apply()

    /** 虚拟键盘：进桌面时是否允许弹出软键盘 */
    fun virtualKeyboard(c: Context): Boolean = prefs(c).getBoolean("virtualKeyboard", true)
    fun setVirtualKeyboard(c: Context, on: Boolean) = prefs(c).edit().putBoolean("virtualKeyboard", on).apply()

    /** 投屏到外接屏（功能待验证，先存开关状态） */
    fun castToExternal(c: Context): Boolean = prefs(c).getBoolean("castToExternal", false)
    fun setCastToExternal(c: Context, on: Boolean) = prefs(c).edit().putBoolean("castToExternal", on).apply()

    /** 折叠开工（功能待开发，先存开关状态） */
    fun foldWorkMode(c: Context): Boolean = prefs(c).getBoolean("foldWorkMode", false)
    fun setFoldWorkMode(c: Context, on: Boolean) = prefs(c).edit().putBoolean("foldWorkMode", on).apply()

    /** App 层诊断通道（局域网，给远程排障用） */
    fun diagnosticChannel(c: Context): Boolean = prefs(c).getBoolean("diagnosticChannel", true)
    fun setDiagnosticChannel(c: Context, on: Boolean) = prefs(c).edit().putBoolean("diagnosticChannel", on).apply()

    fun cpuModeLabel(c: Context): String = when (cpuMode(c)) {
        CPU_BIG -> "只用大核（省电）"
        CPU_LITTLE -> "只用小核（更省）"
        else -> "全部 ${com.droiddeck.launcher.core.CpuCores.all.size} 核"
    }

    fun memoryLimitLabel(c: Context): String {
        val mb = memoryLimitMb(c)
        return if (mb <= 0) "不限制" else "${mb} MB"
    }
}
