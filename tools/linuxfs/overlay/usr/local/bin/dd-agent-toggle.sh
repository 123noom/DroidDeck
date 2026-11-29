#!/bin/bash
# dd-agent-toggle.sh —— 远程命令通道的开关（主人点的那个图标，a1 负责）
# 点一下弹一个小窗：开启 / 关闭 / 看最近执行的命令
SW="$HOME/.config/dd-agent.on"
RUNLOG="$HOME/.config/dd-agent-runs.log"

state() { [ -f "$SW" ] && echo 已开启 || echo 已关闭; }
set_on()  { : >"$SW"; }
set_off() { rm -f "$SW"; }

# 统一的弹窗出口（kdialog → zenity → yad）
if command -v kdialog >/dev/null 2>&1; then
  TOOL=kdialog
elif command -v zenity >/dev/null 2>&1; then
  TOOL=zenity
elif command -v yad >/dev/null 2>&1; then
  TOOL=yad
else
  echo "没有弹窗工具（kdialog/zenity/yad）"; exit 2
fi

msg() { # 一句话提示
  case "$TOOL" in
    kdialog) kdialog --title "远程通道" --msgbox "$1" --ok-label "知道了" ;;
    zenity)  zenity --info --title="远程通道" --text="$1" ;;
    yad)     yad --info --title="远程通道" --button="知道了:0" --text="$1" ;;
  esac
}

menu() { # 输出所选项：on / off / log / 空（取消）
  case "$TOOL" in
    kdialog) kdialog --title "远程通道（当前：$(state)）" --menu "$2" --default "log" \
                on "开启：让电脑能在手机终端里执行命令" \
                off "关闭：电脑发的任何命令都不执行" \
                log "查看最近执行过的命令" 2>/dev/null ;;
    zenity)  zenity --list --title="远程通道（当前：$(state)）" --text="$1" \
                --column=动作 --column=说明 --hide-header \
                on "开启：让电脑能在手机终端里执行命令" \
                off "关闭：电脑发的任何命令都不执行" \
                log "查看最近执行过的命令" \
                --print-column=1 2>/dev/null ;;
    yad)     yad --list --title="远程通道（当前：$(state)）" --text="$1" \
                --column=动作 --column=说明 --hide-header \
                on "开启：让电脑能在手机终端里执行命令" \
                off "关闭：电脑发的任何命令都不执行" \
                log "查看最近执行过的命令" --print-column=1 2>/dev/null | cut -d'|' -f1 ;;
  esac
}

hint="远程通道当前状态：$(state)。

开着：电脑能在这个 Linux 里执行命令（我帮你跑，你不用敲）。
关着：电脑发什么都不会执行。"
choice=$(menu "$hint" "$hint") || exit 0
choice=$(printf '%s' "$choice" | tr -d '\r\n ')

case "$choice" in
  on)  set_on;  msg "已开启远程通道。

现在电脑发来的命令会被执行（每条都记在 /root/.config/dd-agent-runs.log）。" ;;
  off) set_off; msg "已关闭远程通道。

电脑发的命令一律不执行。" ;;
  log)
    if [ -s "$RUNLOG" ]; then
      body=$(tail -n 20 "$RUNLOG")
    else
      body="(还没有执行过命令)"
    fi
    case "$TOOL" in
      kdialog) kdialog --title "最近执行的远程命令" --textbox <(printf '%s\n' "$body") 500 700 2>/dev/null || \
               kdialog --title "最近执行的远程命令" --msgbox "$body" --ok-label "知道了" ;;
      zenity)  zenity --info --title="最近执行的远程命令" --text="$body" ;;
      yad)     yad --text="$body" --title="最近执行的远程命令" --button="知道了:0" ;;
    esac ;;
  *) exit 0 ;;
esac
