package com.droiddeck.launcher.core

import android.content.Context
import java.io.File
import java.net.ServerSocket
import java.net.Socket

/**
 * App 层局域网诊断通道（cn34）。
 *
 * 和 Linux 桌面里的 ddcontrol（8910）的区别：
 *  - ddcontrol 跑在 proot 里，**桌面没起来就完全连不上**
 *  - 这个跑在 App 自己的进程里，App 一启动就在听 → 加载页卡住、桌面崩溃时仍然能连
 *
 * 只读：能看状态、看日志，不能装应用、不能改系统（安卓权限限制）。
 * 仅监听局域网，带口令，用户可在设置里关闭。
 */
object DiagnosticChannel {
    const val PORT = 8911
    const val TOKEN = "droiddeck2026"

    @Volatile private var running = false
    private var server: ServerSocket? = null
    private var thread: Thread? = null

    fun start(context: Context) {
        if (running) return
        if (!DesktopPrefs.diagnosticChannel(context)) return
        running = true
        val app = context.applicationContext
        // cn35：确保本机身份已生成，并同步给 Linux 侧（ddcontrol 的 /info 读同一个文件）
        runCatching {
            DeviceIdentity.id(app)
            DeviceIdentity.sync(app)
        }
        thread = Thread({
            try {
                val s = ServerSocket(PORT)
                s.reuseAddress = true
                server = s
                while (running) {
                    val client = try {
                        s.accept()
                    } catch (e: Exception) {
                        break
                    }
                    Thread { handle(client, app) }.apply { isDaemon = true }.start()
                }
            } catch (e: Exception) {
                // 端口占用或权限问题：静默失败，不影响 App 正常使用
            }
        }, "dd-diagnostic").apply { isDaemon = true }
        thread?.start()
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
    }

    fun running(): Boolean = running

    private fun handle(socket: Socket, ctx: Context) {
        try {
            socket.soTimeout = 5000
            val reader = socket.getInputStream().bufferedReader()
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(" ").getOrNull(1) ?: "/"

            var token = ""
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("X-DD-Token:", ignoreCase = true)) {
                    token = line.substringAfter(":").trim()
                }
            }

            val body = when {
                token != TOKEN -> "unauthorized\n需要请求头 X-DD-Token: $TOKEN\n"
                path.startsWith("/ping") -> "dd-diagnostic ok\n"
                path.startsWith("/state") -> state(ctx)
                path.startsWith("/log") -> logs(ctx)
                else -> "可用路径:\n  /ping   存活检查\n  /state  当前状态\n  /log    最近日志\n"
            }
            write(socket, body)
        } catch (e: Exception) {
            // 单个请求失败不影响通道
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun write(socket: Socket, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = socket.getOutputStream()
        out.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8)
        )
        out.write(bytes)
        out.flush()
    }

    private fun state(ctx: Context): String {
        val sb = StringBuilder()
        val root = File(ctx.filesDir, "linuxfs")
        // 身份放最前面：多台设备时一眼看出是哪台
        sb.appendLine("device.model=${DeviceIdentity.model(ctx)}")
        sb.appendLine("device.name=${DeviceIdentity.name(ctx)}")
        sb.appendLine("device.id=${DeviceIdentity.id(ctx)}")
        sb.appendLine("app=com.droiddeck.launcher")
        sb.appendLine("version=${com.droiddeck.launcher.BuildConfig.VERSION_NAME}")
        sb.appendLine("versionCode=${com.droiddeck.launcher.BuildConfig.VERSION_CODE}")
        sb.appendLine("linuxfs=${if (root.isDirectory) "present" else "missing"}")
        sb.appendLine("steam=${if (File(root, "root/.local/share/Steam/steam.sh").exists()) "yes" else "no"}")
        sb.appendLine("session.running=${com.droiddeck.launcher.session.SessionState.running}")
        sb.appendLine("session.mode=${com.droiddeck.launcher.session.SessionState.mode}")
        sb.appendLine("session.phase=${com.droiddeck.launcher.session.SessionState.phase}")
        sb.appendLine("desktop.settings.cpu=${DesktopPrefs.cpuMode(ctx)}")
        sb.appendLine("desktop.settings.memMb=${DesktopPrefs.memoryLimitMb(ctx)}")
        return sb.toString()
    }

    private fun logs(ctx: Context): String {
        val out = StringBuilder()
        val root = File(ctx.filesDir, "linuxfs")
        val candidates = listOf(
            File(root, "tmp/droiddeck-session.log"),
            File(root, "tmp/dd-test.log"),
            File(root, "tmp/dd2.log"),
            File(root, "root/.dd-agent.log"),
        )
        for (f in candidates) {
            if (f.isFile && f.length() > 0) {
                out.appendLine("=== ${f.name} (${f.length()} bytes) ===")
                runCatching { out.appendLine(f.readLines().takeLast(120).joinToString("\n")) }
                out.appendLine()
            }
        }
        if (out.isEmpty()) out.append("没有找到日志文件。\n桌面启动后日志会出现在 linuxfs/tmp/ 下。\n")
        return out.toString()
    }
}
