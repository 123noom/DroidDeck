#!/bin/bash
# 给「微信2」的窗口换 WM_CLASS（instance + class，两个 NUL 分隔字符串），
# 让任务栏把它当成独立应用，不再和「微信1」合并成一个图标。
# 区分依据：_NET_WM_PID -> /proc/<pid>/environ 里的 HOME 含 wxdata2。
# 用法：reclass-wechat2.sh [--once|--daemon|--restore] [--interval N] [--dry-run] [--verbose]

set -u

PROC_ROOT="${PROC_ROOT:-/proc}"
BACKUP_DIR="${BACKUP_DIR:-/tmp/reclass-wechat2-backup}"
LOG_FILE="${LOG_FILE:-/tmp/reclass-wechat2.log}"
XDOTOOL_BIN="${XDOTOOL_BIN:-xdotool}"

NEW_INSTANCE="wechat2"
NEW_CLASS="WeChat2"

MODE="once"
INTERVAL="3"
DRY_RUN=0
VERBOSE=0

FOUND_WEIXIN=0
FOUND_W2=0
CHANGED=0
ALREADY=0
FAILED=0
WOULD_CHANGE=0

WM_INSTANCE=""
WM_CLASS_VAL=""

log() {
  printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >>"$LOG_FILE" 2>/dev/null || true
}

vlog() {
  [ "$VERBOSE" -eq 1 ] && printf '%s\n' "$*"
}

die() {
  local code="$1" msg="$2"
  [ -n "$msg" ] && printf '%s\n' "$msg" >&2
  exit "$code"
}

usage() {
  cat <<'EOF'
用法: reclass-wechat2.sh [模式] [选项]

模式:
  --once       只跑一次（默认）
  --daemon     持续守护，新出现的微信2窗口会自动打标
  --restore    把打标过的窗口恢复成备份的原 WM_CLASS

选项:
  --interval N 守护轮询间隔秒数（默认 3，需正整数）
  --dry-run    只判断不修改（也不写备份）
  --verbose    打印每个窗口的详细信息
  -h, --help   显示本帮助

说明:
  写入 WM_CLASS 需要 xdotool（sudo apt install xdotool）；xprop 只能读。

退出码:
  0 成功（已打标，或无需改动/恢复）
  1 参数/用法错误
  2 找不到 xprop
  3 无法连接 X 显示
  4 没找到微信窗口
  6 写入/恢复失败
  7 找不到 xdotool
EOF
}

is_wechat() {
  local s lower
  for s in "$@"; do
    [ -z "$s" ] && continue
    lower=$(printf '%s' "$s" | tr '[:upper:]' '[:lower:]')
    case "$lower" in
      *wechat*|*weixin*) return 0 ;;
    esac
  done
  return 1
}

contains_wxdata2() {
  case "$1" in
    *wxdata2*) return 0 ;;
  esac
  return 1
}

is_tagged() {
  if [ "$WM_INSTANCE" = "$NEW_INSTANCE" ] && [ "$WM_CLASS_VAL" = "$NEW_CLASS" ]; then
    return 0
  fi
  if [ "$WM_INSTANCE" = "$NEW_CLASS" ] && [ "$WM_CLASS_VAL" = "$NEW_INSTANCE" ]; then
    return 0
  fi
  return 1
}

read_home() {
  local pid="$1" envfile="$PROC_ROOT/$pid/environ" line=""
  [ -r "$envfile" ] || { printf ''; return 0; }
  line=$(tr '\0' '\n' <"$envfile" 2>/dev/null | grep '^HOME=' | head -n 1)
  printf '%s' "${line#HOME=}"
}

parse_wmclass() {
  local raw="$1" tmp
  raw=${raw#\"}
  if [[ "$raw" == *\",* ]]; then
    WM_INSTANCE=${raw%%\",*}
    tmp=${raw#*\", }
    tmp=${tmp#\"}
    WM_CLASS_VAL=${tmp%\"}
  else
    WM_INSTANCE=${raw%\"}
    WM_CLASS_VAL=""
  fi
}

get_wmclass() {
  local out raw
  out=$(xprop -id "$1" WM_CLASS 2>/dev/null) || return 1
  raw=${out#*=}
  [ "$raw" = "$out" ] && return 1
  raw=${raw# }
  parse_wmclass "$raw"
  return 0
}

set_wmclass() {
  local wid="$1" inst="$2" cls="$3" out rc
  out=$("$XDOTOOL_BIN" set_window --classname "$inst" --class "$cls" "$wid" 2>&1)
  rc=$?
  if [ "$rc" -eq 0 ]; then
    return 0
  fi
  log "xdotool 写入失败 rc=$rc: $out"
  return 1
}

backup_wmclass() {
  local wid="$1" inst="$2" cls="$3" f="$BACKUP_DIR/${wid}.wmclass"
  mkdir -p "$BACKUP_DIR" 2>/dev/null || return 1
  [ -e "$f" ] && return 0
  printf '%s\t%s\n' "$inst" "$cls" >"$f" 2>/dev/null || return 1
  return 0
}

window_exists() {
  xprop -id "$1" WM_CLASS >/dev/null 2>&1
}

process_window() {
  local wid="$1" pid_out pid home
  pid_out=$(xprop -id "$wid" _NET_WM_PID 2>/dev/null) || { vlog "跳过（无 _NET_WM_PID）: $wid"; return 0; }
  pid=$(printf '%s\n' "$pid_out" | grep -oE '[0-9]+$' | tail -n 1)
  [ -z "$pid" ] && { vlog "跳过（读不到 PID）: $wid"; return 0; }

  if ! get_wmclass "$wid"; then
    vlog "跳过（无 WM_CLASS）: $wid"
    return 0
  fi

  if ! is_wechat "$WM_INSTANCE" "$WM_CLASS_VAL"; then
    return 0
  fi

  FOUND_WEIXIN=$((FOUND_WEIXIN + 1))
  home=$(read_home "$pid")
  vlog "窗口 $wid pid=$pid HOME=${home:-?} WM_CLASS=${WM_INSTANCE},${WM_CLASS_VAL}"

  if ! contains_wxdata2 "$home"; then
    vlog "  是微信1，跳过"
    return 0
  fi

  FOUND_W2=$((FOUND_W2 + 1))
  if is_tagged; then
    ALREADY=$((ALREADY + 1))
    vlog "  已打标，跳过"
    return 0
  fi

  if [ "$DRY_RUN" -eq 1 ]; then
    WOULD_CHANGE=$((WOULD_CHANGE + 1))
    vlog "  预演：将打标为 ${NEW_INSTANCE},${NEW_CLASS}"
    return 0
  fi

  if ! backup_wmclass "$wid" "$WM_INSTANCE" "$WM_CLASS_VAL"; then
    FAILED=$((FAILED + 1))
    log "备份失败: $wid"
    vlog "  备份失败: $wid"
    return 0
  fi

  if set_wmclass "$wid" "$NEW_INSTANCE" "$NEW_CLASS"; then
    CHANGED=$((CHANGED + 1))
    log "已打标 $wid (原 ${WM_INSTANCE},${WM_CLASS_VAL})"
    vlog "  已打标: ${NEW_INSTANCE},${NEW_CLASS}"
  else
    FAILED=$((FAILED + 1))
    log "打标失败: $wid"
    vlog "  打标失败: $wid"
  fi
  return 0
}

scan_once() {
  local root_out rc w
  FOUND_WEIXIN=0; FOUND_W2=0; CHANGED=0; ALREADY=0; FAILED=0; WOULD_CHANGE=0

  root_out=$(xprop -root _NET_CLIENT_LIST 2>&1)
  rc=$?
  if [ "$rc" -ne 0 ]; then
    log "xprop 连接 X 失败: $root_out"
    printf '无法连接 X 显示（请确认桌面/X11 已启动）：%s\n' "$root_out" >&2
    return 3
  fi

  while IFS= read -r w; do
    [ -n "$w" ] && process_window "$w"
  done < <(printf '%s\n' "$root_out" | grep -oE '0x[0-9a-fA-F]+' || true)
  return 0
}

print_scan_summary() {
  if [ "$FAILED" -gt 0 ]; then
    printf '本轮 %s 个窗口写入失败（详见 %s）\n' "$FAILED" "$LOG_FILE"
  elif [ "$DRY_RUN" -eq 1 ] && [ "$WOULD_CHANGE" -gt 0 ]; then
    printf '预演：发现 %s 个待打标的微信2窗口\n' "$WOULD_CHANGE"
  elif [ "$CHANGED" -gt 0 ]; then
    printf '本轮打标 %s 个微信2窗口\n' "$CHANGED"
  elif [ "$FOUND_WEIXIN" -eq 0 ]; then
    printf '本轮没找到微信窗口\n'
  elif [ "$FOUND_W2" -eq 0 ]; then
    printf '本轮找到微信窗口但无微信2\n'
  else
    printf '本轮微信2窗口已就绪（%s 个）\n' "$FOUND_W2"
  fi
}

once_exit_code() {
  if [ "$FAILED" -gt 0 ]; then
    printf '有 %s 个窗口写入失败（详见 %s）\n' "$FAILED" "$LOG_FILE"
    return 6
  fi
  if [ "$DRY_RUN" -eq 1 ] && [ "$WOULD_CHANGE" -gt 0 ]; then
    printf '预演：找到 %s 个微信2窗口（未修改）\n' "$WOULD_CHANGE"
    return 0
  fi
  if [ "$CHANGED" -gt 0 ]; then
    printf '已打标 %s 个微信2窗口\n' "$CHANGED"
    return 0
  fi
  if [ "$FOUND_WEIXIN" -eq 0 ]; then
    printf '没找到微信窗口 —— 请先打开微信\n'
    return 4
  fi
  if [ "$FOUND_W2" -eq 0 ]; then
    printf '找到 %s 个微信窗口，但没有微信2（HOME 不含 wxdata2）\n' "$FOUND_WEIXIN"
    return 0
  fi
  printf '微信2窗口已就绪（%s 个，无需改动）\n' "$FOUND_W2"
  return 0
}

once_mode() {
  scan_once || exit $?
  once_exit_code
  exit $?
}

daemon_mode() {
  printf '守护已启动（间隔 %ss，Ctrl-C 停止）\n' "$INTERVAL"
  log "daemon 启动 interval=$INTERVAL dry_run=$DRY_RUN"
  trap 'printf "守护已停止\n"; log "daemon 停止"; exit 0' INT TERM
  while :; do
    scan_once
    if [ "$?" -ne 0 ]; then
      printf '扫描失败，守护退出（详见 %s）\n' "$LOG_FILE" >&2
      exit $?
    fi
    print_scan_summary
    sleep "$INTERVAL"
  done
}

restore_mode() {
  local f wid inst cls restored=0 gone=0 failed=0 files=()
  mkdir -p "$BACKUP_DIR" 2>/dev/null
  shopt -s nullglob
  files=("$BACKUP_DIR"/*.wmclass)
  shopt -u nullglob

  if [ "${#files[@]}" -eq 0 ]; then
    printf '没有需要恢复的窗口（%s 为空）\n' "$BACKUP_DIR"
    exit 0
  fi

  for f in "${files[@]}"; do
    wid=${f##*/}
    wid=${wid%.wmclass}
    IFS=$'\t' read -r inst cls <"$f" || { log "备份读取失败: $f"; failed=$((failed + 1)); continue; }

    if ! window_exists "$wid"; then
      log "窗口已不存在，丢弃备份: $wid"
      rm -f "$f"
      gone=$((gone + 1))
      continue
    fi

    WM_INSTANCE=""; WM_CLASS_VAL=""
    get_wmclass "$wid" || true
    if [ "$WM_INSTANCE" = "$inst" ] && [ "$WM_CLASS_VAL" = "$cls" ]; then
      vlog "已是原值，跳过: $wid"
      rm -f "$f"
      continue
    fi

    if [ "$DRY_RUN" -eq 1 ]; then
      vlog "预演恢复: $wid -> ${inst},${cls}"
      continue
    fi

    if set_wmclass "$wid" "$inst" "$cls"; then
      restored=$((restored + 1))
      log "已恢复 $wid"
      vlog "已恢复: $wid -> ${inst},${cls}"
      rm -f "$f"
    else
      failed=$((failed + 1))
      log "恢复失败: $wid"
    fi
  done

  if [ "$failed" -gt 0 ]; then
    printf '有 %s 个窗口恢复失败（详见 %s）\n' "$failed" "$LOG_FILE"
    exit 6
  fi

  if [ "$DRY_RUN" -eq 1 ]; then
    printf '预演：%s 个窗口可恢复（未修改）\n' "${#files[@]}"
  elif [ "$restored" -gt 0 ]; then
    printf '已恢复 %s 个窗口\n' "$restored"
  else
    printf '没有需要恢复的窗口\n'
  fi
  [ "$gone" -gt 0 ] && printf '（%s 个窗口已不存在，已清理备份）\n' "$gone"
  exit 0
}

# --- 参数解析 ---
while [ $# -gt 0 ]; do
  case "$1" in
    --once) MODE="once" ;;
    --daemon) MODE="daemon" ;;
    --restore) MODE="restore" ;;
    --interval)
      [ $# -ge 2 ] || die 1 "缺少 --interval 的值"
      INTERVAL="$2"
      shift
      ;;
    --interval=*)
      INTERVAL="${1#*=}" ;;
    --dry-run) DRY_RUN=1 ;;
    --verbose|-v) VERBOSE=1 ;;
    -h|--help) usage; exit 0 ;;
    *) die 1 "未知参数: $1" ;;
  esac
  shift
done

case "$INTERVAL" in
  ''|*[!0-9]*) die 1 "interval 需为正整数（当前: $INTERVAL）" ;;
esac
[ "$INTERVAL" -gt 0 ] 2>/dev/null || die 1 "interval 需为正整数（当前: $INTERVAL）"

command -v xprop >/dev/null 2>&1 || {
  printf '没找到 xprop —— 请先安装（sudo apt install x11-utils）\n' >&2
  exit 2
}

if [ "$DRY_RUN" -eq 0 ]; then
  command -v "$XDOTOOL_BIN" >/dev/null 2>&1 || {
    printf '没找到 xdotool —— 写入需要 xdotool（xprop 只能读），请先安装（sudo apt install xdotool）\n' >&2
    exit 7
  }
fi

[ -d "$(dirname "$LOG_FILE")" ] || mkdir -p "$(dirname "$LOG_FILE")" 2>/dev/null
log "启动 mode=$MODE dry_run=$DRY_RUN interval=$INTERVAL"

case "$MODE" in
  once) once_mode ;;
  daemon) daemon_mode ;;
  restore) restore_mode ;;
esac
