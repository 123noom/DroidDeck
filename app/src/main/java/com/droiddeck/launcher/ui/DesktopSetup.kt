package com.droiddeck.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.BuildConfig
import com.droiddeck.launcher.core.CpuCores
import com.droiddeck.launcher.core.DesktopPrefs
import com.droiddeck.launcher.core.DeviceIdentity
import java.io.File

/**
 * 桌面办公版设置页（cn34）。
 *
 * 替代原来的 FrontEndSetup.SetupPanel —— 原版有 176 项设置，其中 160 多项是 Steam/Epic/GOG/
 * FEX/帧生成/游戏分辨率/美术图/AI 宠物/无线调试配对等游戏相关项，办公用户完全用不到。
 *
 * 这里只保留 8 组：显示 / 性能 / 输入 / 显示输出 / 折叠屏 / 系统 / 排障 / 关于。
 * 函数签名与原 SetupPanel 一致，便于在 FrontEndContent 里直接替换。
 */
@Composable
internal fun DesktopSetup(
    s: FrontEndState,
    a: FrontEndActions,
    onOpenDeveloperOptions: () -> Unit,
    onRequestWirelessAdb: (Boolean) -> Unit,
    onPairWirelessDebugging: () -> Unit,
) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme

    var showCpu by remember { mutableStateOf(false) }
    var showMem by remember { mutableStateOf(false) }
    var cpuMode by remember { mutableStateOf(DesktopPrefs.cpuMode(ctx)) }
    var memMb by remember { mutableStateOf(DesktopPrefs.memoryLimitMb(ctx)) }
    var vkOn by remember { mutableStateOf(DesktopPrefs.virtualKeyboard(ctx)) }
    var castOn by remember { mutableStateOf(DesktopPrefs.castToExternal(ctx)) }
    var foldOn by remember { mutableStateOf(DesktopPrefs.foldWorkMode(ctx)) }
    var diagOn by remember { mutableStateOf(DesktopPrefs.diagnosticChannel(ctx)) }

    if (showCpu) {
        PickerDialog(
            title = "CPU 核心",
            options = listOf(
                DesktopPrefs.CPU_ALL to "全部 ${CpuCores.all.size} 核（性能最好）",
                DesktopPrefs.CPU_BIG to "只用大核（省电，日常够用）",
                DesktopPrefs.CPU_LITTLE to "只用小核（最省电，会卡）",
            ),
            current = cpuMode,
            onPick = { picked -> val m = picked as String; cpuMode = m; DesktopPrefs.setCpuMode(ctx, m); showCpu = false },
            onDismiss = { showCpu = false },
        )
    }
    if (showMem) {
        PickerDialog(
            title = "内存上限",
            options = listOf(
                0 to "不限制（推荐）",
                2048 to "2 GB",
                4096 to "4 GB",
                6144 to "6 GB",
                8192 to "8 GB",
            ),
            current = memMb,
            onPick = { picked -> val m = picked as Int; memMb = m; DesktopPrefs.setMemoryLimitMb(ctx, m); showMem = false },
            onDismiss = { showMem = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GroupLabel("显示")
        Card2 {
            Row2("分辨率", "跟随屏幕", null)
            Row2("界面缩放", "100%", null)
        }

        GroupLabel("性能")
        Card2 {
            Row2("CPU 核心", cpuModeText(cpuMode), { showCpu = true })
            Row2("内存上限", if (memMb <= 0) "不限制" else "$memMb MB", { showMem = true })
            Row2("设备内存", memoryReadout(), null)
        }

        GroupLabel("输入")
        Card2 {
            SwitchRow("虚拟键盘", "允许弹出手机软键盘打字", vkOn) {
                vkOn = it
                DesktopPrefs.setVirtualKeyboard(ctx, it)
            }
            Row2("输入法状态", inputMethodState(), null)
        }

        GroupLabel("显示输出")
        Card2 {
            SwitchRow("投屏到外接屏", "功能验证中，先记住你的选择", castOn) {
                castOn = it
                DesktopPrefs.setCastToExternal(ctx, it)
            }
        }

        GroupLabel("折叠屏")
        Card2 {
            SwitchRow("折叠开工（笔记本形态）", "功能开发中，先记住你的选择", foldOn) {
                foldOn = it
                DesktopPrefs.setFoldWorkMode(ctx, it)
            }
        }

        GroupLabel("系统")
        Card2 {
            Row2("组件版本", s.installed ?: "未安装", null)
            Row2("可用更新", s.available ?: "已是最新", null)
            Row2("占用空间", diskUsage(), null)
        }

        GroupLabel("远程排障")
        Card2 {
            SwitchRow("局域网诊断通道", "让我远程看日志、查问题（仅家里 WiFi）", diagOn) {
                diagOn = it
                DesktopPrefs.setDiagnosticChannel(ctx, it)
            }
            Row2("本机标识", "${DeviceIdentity.name(ctx)} · ${DeviceIdentity.id(ctx)}", null)
            Row2("通道地址", diagnosticAddress(), null)
        }

        GroupLabel("关于")
        Card2 {
            Row2("版本", BuildConfig.VERSION_NAME, null)
            Row2("导出日志", "点击复制日志路径", onOpenDeveloperOptions)
        }

        Box(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun GroupLabel(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
    ) {
        Text(
            text.uppercase(),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(modifier = Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    }
}

@Composable
private fun Card2(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)),
    ) { content() }
}

@Composable
private fun Row2(label: String, value: String, onClick: (() -> Unit)?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Text(
            value,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
        if (onClick != null) Text(" ›", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(label: String, detail: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!on) }
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(
            modifier = Modifier
                .height(24.dp)
                .background(
                    if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 10.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (on) "开" else "关", fontSize = 11.sp, color = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun PickerDialog(
    title: String,
    options: List<Pair<Any, String>>,
    current: Any,
    onPick: (Any) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (value, text) ->
                    val selected = value == current
                    Text(
                        (if (selected) "✓ " else "    ") + text,
                        fontSize = 14.sp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(value) }
                            .padding(vertical = 11.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

private fun cpuModeText(mode: String): String = when (mode) {
    DesktopPrefs.CPU_BIG -> "只用大核"
    DesktopPrefs.CPU_LITTLE -> "只用小核"
    else -> "全部 ${CpuCores.all.size} 核"
}

private fun memoryReadout(): String = try {
    val lines = File("/proc/meminfo").readLines()
    fun kb(key: String): Long = lines.firstOrNull { it.startsWith(key) }
        ?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull() ?: 0L
    val total = kb("MemTotal")
    val avail = kb("MemAvailable")
    if (total <= 0) "—" else String.format(java.util.Locale.US, "%.1f / %.0f GB", (total - avail) / 1048576.0, total / 1048576.0)
} catch (e: Exception) {
    "—"
}

private fun diskUsage(): String = try {
    val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
    val used = (stat.blockCountLong - stat.availableBlocksLong) * stat.blockSizeLong
    String.format(java.util.Locale.US, "%.1f GB", used / 1073741824.0)
} catch (e: Exception) {
    "—"
}

private fun inputMethodState(): String = "进桌面后可用"

private fun diagnosticAddress(): String {
    return try {
        val ifaces = java.net.NetworkInterface.getNetworkInterfaces().toList()
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback) continue
            for (addr in iface.inetAddresses.toList()) {
                val host = addr.hostAddress ?: continue
                if (host.startsWith("192.168.") || host.startsWith("10.")) return "$host:8911"
            }
        }
        "等待联网"
    } catch (e: Exception) {
        "等待联网"
    }
}
