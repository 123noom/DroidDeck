#!/bin/bash
# dd-wx.sh N —— 打开第 N 个微信（1 或 2）的窗口（a1 负责）
# 原理：微信挂在系统托盘，托盘项的 D-Bus 名字里带进程号；按数据目录找到进程，再激活它的托盘项。
N="${1:-2}"
case "$N" in
  1) DIR=wxdata;;
  2) DIR=wxdata2;;
  *) echo "用法: $0 1|2"; exit 1;;
esac
PID=""
for p in $(pgrep -f "/app/extra/wechat/wechat"); do
  h=$(tr '\0' '\n' < /proc/$p/environ 2>/dev/null | grep '^HOME=' | cut -d= -f2)
  case "$h" in *"$DIR") PID="$p"; break;; esac
done
if [ -z "$PID" ]; then echo "没找到微信$N 的进程"; exit 1; fi
NAME="org.kde.StatusNotifierItem-$PID-2"
qdbus6 "$NAME" /StatusNotifierItem org.kde.StatusNotifierItem.Activate 0 0 2>/dev/null
echo "已激活微信$N（进程 $PID）"
