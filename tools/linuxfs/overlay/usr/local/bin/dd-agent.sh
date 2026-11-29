#!/bin/bash
# dd-agent.sh —— 远程命令通道（手机侧跑腿的，a1 负责）
# 原理：手机每 3 秒去电脑取一条命令 → 执行 → 输出回传电脑。
# 需要才干活：开关文件 /root/.config/dd-agent.on 存在才去取命令。
# 开关由桌面图标「远程通道」控制，装好默认是【关】的，主人点了才开。
BASE="${DD_BASE:-http://192.168.1.8:8899}"
SWITCH="$HOME/.config/dd-agent.on"
DONE="$HOME/.config/dd-agent-done"
RUNLOG="$HOME/.config/dd-agent-runs.log"
LOG="$HOME/.dd-agent.log"
INTERVAL="${DD_AGENT_INTERVAL:-3}"
MAXOUT=200

say() { printf '%s  %s\n' "$(date '+%F %T')" "$*" >>"$LOG" 2>/dev/null; }
say "agent 启动，BASE=$BASE 当前开关=$( [ -f "$SWITCH" ] && echo 开 || echo 关)"

while true; do
  # 开关关着就完全不去取命令，电脑发什么都不理
  if [ ! -f "$SWITCH" ]; then sleep "$INTERVAL"; continue; fi

  body=$(curl -sf --max-time 6 "$BASE/cmd.txt" 2>/dev/null)
  if [ -z "$body" ]; then sleep "$INTERVAL"; continue; fi

  id=$(printf '%s\n' "$body" | sed -n 's/^#ID=//p' | head -1)
  if [ -z "$id" ]; then sleep "$INTERVAL"; continue; fi

  # 同一条命令只跑一次（电脑那边改 ID 才代表新命令）
  if [ -f "$DONE" ] && grep -qxF "$id" "$DONE" 2>/dev/null; then sleep "$INTERVAL"; continue; fi

  cmd=$(printf '%s\n' "$body" | grep -v '^#ID=')
  say "执行 $id: $cmd"
  out=$(cd "$HOME" && timeout 120 bash -c "$cmd" 2>&1 | tail -n "$MAXOUT")
  rc=$?
  say "完成 $id (rc=$rc)，输出 ${#out} 字节"
  printf '%s  [%s] rc=%s  %s\n' "$(date '+%F %T')" "$id" "$rc" "$cmd" >>"$RUNLOG" 2>/dev/null

  {
    printf '#ID=%s\n#RC=%s\n' "$id" "$rc"
    printf '%s\n' "$out"
  } >"/tmp/.dd-agent-res.$$" 2>/dev/null
  curl -sf --max-time 30 -X POST --data-binary @"/tmp/.dd-agent-res.$$" "$BASE/cmdres" >/dev/null 2>&1
  rm -f "/tmp/.dd-agent-res.$$"

  printf '%s\n' "$id" >>"$DONE"
  # 只留最近 200 条 ID，防止文件无限长
  tail -n 200 "$DONE" >"$DONE.tmp" 2>/dev/null && mv "$DONE.tmp" "$DONE"
  sleep "$INTERVAL"
done
