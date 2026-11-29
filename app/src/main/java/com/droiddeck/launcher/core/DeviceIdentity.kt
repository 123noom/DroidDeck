package com.droiddeck.launcher.core

import android.content.Context
import android.os.Build
import java.io.File
import java.util.UUID

/**
 * 设备身份（cn35）。
 *
 * 用户会有多台设备（折叠屏主力、一加测试机、以后还有别的），所有设备共用一个口令时，
 * 助手连上去分不清是哪台。这里给每台设备一个稳定的短标识，并且让两个通道
 * （App 层 8911、Linux 层 8910）报同一个名字 —— 这样一看就知道是哪台机器。
 *
 * 组成：
 *  - deviceId：首次启动生成 8 位随机码，永久保存（卸载才会变）
 *  - deviceName：用户可自定义（默认取 Build.MODEL），写在设置里
 *  - 同步到 Linux 侧的文件：<filesDir>/linuxfs/root/.dd-device
 *    ddcontrol.py 的 /info 读它，保证两边一致
 */
object DeviceIdentity {
    private const val FILE = "desktop-settings"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun id(c: Context): String {
        val p = prefs(c)
        val existing = p.getString("deviceId", null)
        if (existing != null && existing.length >= 6) return existing
        val fresh = UUID.randomUUID().toString().replace("-", "").take(8)
        p.edit().putString("deviceId", fresh).apply()
        return fresh
    }

    fun model(c: Context): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    fun name(c: Context): String =
        prefs(c).getString("deviceName", null)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    fun setName(c: Context, name: String) {
        prefs(c).edit().putString("deviceName", name.trim()).apply()
        sync(c)
    }

    /** 一行式身份，给 /state 用：OnePlus IN2020 · 一加测试机 · a3f2b1c9 */
    fun describe(c: Context): String = "${model(c)} · ${name(c)} · ${id(c)}"

    /**
     * 把身份写到 Linux 侧，供 ddcontrol.py 的 /info 读取。
     * 内容三行：型号 / 自定义名 / ID
     */
    fun sync(c: Context) {
        runCatching {
            val root = File(c.filesDir, "linuxfs/root")
            if (!root.isDirectory) return
            File(root, ".dd-device").writeText(
                "${model(c)}\n${name(c)}\n${id(c)}\n"
            )
        }
    }
}
