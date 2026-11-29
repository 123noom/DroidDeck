# tools/prebuilts — 编进 APK 的预置文件

这里的文件会在编译时**注入到 APK 的系统目录**（`app/src/main/assets/linuxfs/`），
让每版 APK 装出来就自带这些定制，不需要事后打补丁。

注入逻辑在 `.github/workflows/build.yml` 的 **`Inject the Chinese runtime`** 步骤。

---

## ⚠️ 硬性约束（违反会导致编译失败）

1. **不允许符号链接**。项目校验脚本会报
   `ValueError: Symlink in prepared components: <path>`。
   - 原因：APK 里的 symlink 会变成死链
   - 处理：同目录别名 → 复制成实体文件；指向不存在的 → 删除
   - 检查：`find tools/prebuilts -type l`（必须为空）

2. **KDE 配置文件必须逐字节照抄能用的机器**。
   `key = value`（等号两侧带空格）会让 KConfig 解析异常，
   实测导致 Dolphin「运行一两分钟后静默死亡」。必须是 `key=value`。

3. **不要用 shell 脚本替换 ELF 二进制**。脚本需要额外的 `sh` 解释器，
   反而制造僵尸进程（详见 `droiddeck-desktop-chinese` 技能的手册第七节）。

---

## zh-cn/ — 中文环境（三件套）

| 文件 | 大小 | 注入到 | 作用 |
|---|---|---|---|
| `libintl.so.8` | 75,560 B | `usr/local/lib/` | **治 C++ 程序（Dolphin/系统设置）英文**。DroidDeck 的 libc 把 gettext 挖空了，需要这个库用 `LD_PRELOAD` 顶掉 |
| `locale-archive` | 3,654,480 B | `usr/lib/locale/` | 完整语言库。系统包自带的是 103,860 B 残版（只有英文） |
| `zh-cn-full.tgz` | 2.1 MB | `usr/share/locale/` | 377 个 zh_CN 翻译（425 个文件，0 软链） |

**来源**：全部从三星 Galaxy Z Fold7 实机导出（那台中文正常，是已验证的样板）。

---

## dd-extras/ — 功能脚本与配置

### 生效中的（会注入 APK）

| 文件 | 注入到 | 作用 |
|---|---|---|
| `dolphinrc` | `root/.config/` | 禁用缩略图（glycin 解码器在 proot 里崩 → 带崩 KIO worker → Dolphin 死） |
| `dd-wx.sh` | `usr/local/bin/` | 按号码打开第 1/2 个微信窗口 |
| `dd-mark-wechat.sh` | `usr/local/bin/` | 微信窗口标记 |
| `reclass-wechat2-v2.sh` | `usr/local/bin/` | 微信2 归类 |
| `dd-chrome-launch` | `usr/local/bin/` | Chrome 启动器（带日志轮转，卡死可回溯） |
| `dd-more-cores` | `usr/local/bin/` | 把桌面进程从「只用大核」放开到全部核心 |
| `dd-agent.sh` | `usr/local/bin/` | agent 服务 |
| `dd-agent-toggle.sh` | `usr/local/bin/` | agent 开关 |
| `droiddeck-agent` | `usr/local/bin/` | agent 主程序 |
| `ddcontrol.py` | `usr/local/bin/` | 远程命令通道（8910 端口） |
| `ddcontrol.desktop` | `root/.config/autostart/` | 进桌面自动启动远程通道（用户不用手动开终端） |

### 注意：testparm / net 不是用文件替换的

修复 Dolphin 崩溃靠的是 **build.yml 里把 `/usr/bin/testparm` 和 `/usr/bin/net` 改成同名空目录**，
不是往这里放替身文件。原因：`QStandardPaths::findExecutable()` 要求「普通文件+可执行」，
目录不满足 → KIO 直接 return → 不创建 QProcess → 没有 pipe 可泄漏。

---

## 已废弃（不要再用）

| 文件 | 为什么废弃 |
|---|---|
| ~~`dd-samba-stub`~~ | 早期错误方案：用 `#!/bin/sh\nexit 0` 冒充 `testparm`。**脚本本身需要 sh 解释器**，每次调用都多起一个 `sh` 进程 → 制造僵尸 sh，反而让问题更复杂。已改用「空目录让 findExecutable 找不到」的正解。 |

---

## 校验清单（每次改动后跑）

```bash
find tools/prebuilts -type l                     # 必须为空（无软链）
tar tvzf tools/prebuilts/zh-cn/zh-cn-full.tgz | grep -c '^l'   # 必须是 0
grep -c 'cp tools/prebuilts' .github/workflows/build.yml        # 注入项数量
```
