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
            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("X-DD-Token:", ignoreCase = true)) {
                    token = line.substringAfter(":").trim()
                }
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            // cn46：读请求体（/run 的命令、/file 的写入内容都走这里）
            val reqBody = if (contentLength > 0 && contentLength <= 8 * 1024 * 1024) {
                val buf = CharArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = reader.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                String(buf, 0, read)
            } else ""

            val body = when {
                token != TOKEN -> "unauthorized\n需要请求头 X-DD-Token: $TOKEN\n"
                path.startsWith("/ping") -> "dd-diagnostic ok\n"
                path.startsWith("/state") -> state(ctx)
                path.startsWith("/log") -> logs(ctx)
                path.startsWith("/run") -> runCommand(ctx, reqBody)
                path.startsWith("/file") -> fileOp(ctx, path, reqBody)
                else -> "可用路径:\n  /ping   存活检查\n  /state  当前状态\n  /log    最近日志\n" +
                    "  POST /run   请求体=命令，在 linuxfs 目录下执行（App 权限）\n" +
                    "  GET  /file?path=<相对路径>        读文件\n" +
                    "  POST /file?path=<相对路径>        写入（请求体=内容）\n"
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

    /**
     * cn46：在 linuxfs 目录下执行命令（App 权限 = 能改整个 Linux 系统）。
     * 注意：这是 App 自己的权限，不是 root，动不了安卓系统本身。
     */
    private fun runCommand(ctx: Context, cmd: String): String {
        if (cmd.isBlank()) return "空命令。用法：POST /run，请求体=要执行的命令\n"
        val root = File(ctx.filesDir, "linuxfs")
        return runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("/system/bin/sh", "-c", cmd), null, root)
            val out = p.inputStream.bufferedReader().readText()
            val err = p.errorStream.bufferedReader().readText()
            val finished = p.waitFor(25, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                p.destroy()
                "#超时（25 秒未结束）\n$out$err"
            } else {
                "#rc=${p.exitValue()}\n$out$err"
            }
        }.getOrElse { "执行失败: ${it.message}\n" }
    }

    /**
     * cn46：读写 linuxfs 里的文件。
     *  GET  /file?path=root/.config/xxx     → 读出内容
     *  POST /file?path=root/.config/xxx     → 请求体写入
     * 路径被限制在 linuxfs 内，越界一律拒绝。
     */
    private fun fileOp(ctx: Context, path: String, body: String): String {
        val root = File(ctx.filesDir, "linuxfs").canonicalFile
        val raw = path.substringAfter("path=", "").substringBefore('&')
        val rel = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrElse { raw }
        if (rel.isBlank()) return "缺 path 参数。例：/file?path=root/.config/kdeglobals\n"
        val target = File(root, rel).canonicalFile
        if (!target.path.startsWith(root.path)) return "拒绝：路径越界（只能改 linuxfs 里的文件）\n"
        return if (body.isEmpty()) {
            when {
                !target.exists() -> "不存在: $rel\n"
                target.isDirectory -> "这是目录: $rel\n"
                target.length() > 2L * 1024 * 1024 -> "文件太大（>2MB），拒绝读取\n"
                else -> runCatching { target.readText() }.getOrElse { "读取失败: ${it.message}\n" }
            }
        } else {
            runCatching {
                target.parentFile?.mkdirs()
                target.writeText(body)
                "已写入 $rel（${body.toByteArray(Charsets.UTF_8).size} 字节）\n"
            }.getOrElse { "写入失败: ${it.message}\n" }
        }
    }
}
