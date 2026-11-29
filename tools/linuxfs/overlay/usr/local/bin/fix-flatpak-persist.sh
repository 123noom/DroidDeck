#!/bin/bash
# 每次开机纠正 flatpak 应用的持久化与文件访问配置（幂等，跑多少次都一样）
# 背景 1：droiddeck-bwrap 每次 flatpak run 都新建空沙盒根 → 应用写 $HOME 的数据全丢。
#         唯一可靠解法：启动器用 flatpak 的 --env=HOME 指到宿主持久目录（linuxfs/root）。
# 背景 2（2026-11-30 查清，微信发不出文件的根因）：
#         flatpak 的 filesystem=host 默认【排除用户主目录】。这台机器用户是 root，
#         主目录就是 /root，而用户所有文件都在 /root 下 → 微信在沙盒里完全看不到这些文件，
#         文件选择框返回 /root/xxx 后微信读不到 → 静默失败（页面收到"取消"）。
#         解药是额外给 filesystem=home（实测沙盒 /root 条目从 0 变 19）。
# 注意：override 文件里键名就是复数 filesystems，必须用 flatpak override 命令写，别手写。
LOG=/tmp/dd-persist.log
echo "=== $(date '+%F %T') 开始 ===" >> "$LOG"

# ---- 0. 微信的 flatpak 权限（文件访问 + 不走 portal 文件对话框）----
if command -v flatpak >/dev/null 2>&1; then
    flatpak override --user --filesystem=host  com.tencent.WeChat 2>>"$LOG"
    flatpak override --user --filesystem=home  com.tencent.WeChat 2>>"$LOG"
    flatpak override --user --talk-name=org.freedesktop.portal.Desktop com.tencent.WeChat 2>>"$LOG"
    flatpak override --user --env=GTK_USE_PORTAL=0 com.tencent.WeChat 2>>"$LOG"
    echo "微信 flatpak 权限已写（home+host，portal 对话框关闭）" >> "$LOG"
fi

# ---- 1. 启动器写死（防止被旧版本/其他补丁覆盖）----
# --xdg-portal-required-version=999：让 Electron 放弃 portal 文件对话框改走 GTK
cat > /usr/local/bin/wechat1 <<'EOS'
#!/bin/bash
exec flatpak run --env=HOME=/data/data/com.droiddeck.launcher/files/linuxfs/root/wxdata com.tencent.WeChat --xdg-portal-required-version=999 "$@"
EOS
chmod +x /usr/local/bin/wechat1
echo "启动器已写: /usr/local/bin/wechat1" >> "$LOG"

# 微信2（双开用；数据目录 wxdata2，不复制主号数据）
cat > /usr/local/bin/wechat2 <<'EOS'
#!/bin/bash
exec flatpak run --env=HOME=/data/data/com.droiddeck.launcher/files/linuxfs/root/wxdata2 com.tencent.WeChat --xdg-portal-required-version=999 "$@"
EOS
chmod +x /usr/local/bin/wechat2
echo "启动器已写: /usr/local/bin/wechat2" >> "$LOG"

# ---- 2. 首次迁移旧数据（只在目标没有时做，绝不覆盖用户新数据）----
SRC=/root/.var/app/com.tencent.WeChat
DST=/root/wxdata          # proot 内的同一层（= 沙盒里的 .../linuxfs/root/wxdata）
if [ ! -d "$DST/.xwechat" ] && [ -d "$SRC/.xwechat" ]; then
    mkdir -p "$DST/Documents"
    cp -a "$SRC/.xwechat" "$DST/" 2>>"$LOG"
    cp -a "$SRC/xwechat_files" "$DST/Documents/" 2>>"$LOG"
    echo "旧数据已迁移到 $DST" >> "$LOG"
fi

# ---- 3. 所有微信入口指向启动器（桌面图标由 App 生成，每次纠正）----
CNT=0
for f in $(find /root /usr/share/applications /root/.local/share/applications \
                /var/lib/flatpak/exports/share/applications \
                /root/.local/share/flatpak/exports/share/applications \
                -maxdepth 3 -name "*eChat*.desktop" 2>/dev/null); do
    case "$f" in *droiddeck*) continue ;; esac      # 跳过自己的自启文件
    grep -q "wechat1" "$f" 2>/dev/null && continue
    [ -f "$f.bak" ] || cp -a "$f" "$f.bak" 2>/dev/null
    sed -i -E 's|^Exec=.*|Exec=/usr/local/bin/wechat1 %U|' "$f" 2>/dev/null
    CNT=$((CNT + 1))
done
echo "入口已纠正: $CNT 个" >> "$LOG"

# ---- 4. 微信2 的桌面图标（有就纠正，没有就建）----
W2=/root/Desktop/com.tencent.wechat2.desktop
if [ ! -f "$W2" ]; then
    printf '[Desktop Entry]\nType=Application\nName=微信2\nExec=/usr/local/bin/wechat2\nIcon=com.tencent.WeChat\nTerminal=false\nCategories=Network;InstantMessaging;\n' > "$W2"
    chmod +x "$W2"
    echo "已创建微信2图标" >> "$LOG"
fi

echo "=== $(date '+%F %T') 结束 ===" >> "$LOG"
