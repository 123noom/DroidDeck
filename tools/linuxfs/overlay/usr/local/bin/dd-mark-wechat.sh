#!/bin/bash
# dd-mark-wechat.sh —— 给“微信2”的窗口加一个当场能看出区别的标记（半透明），a1 负责
# 只调 KWin 的窗口透明度，不改微信、不改任务栏。
OPACITY="${1:-0.6}"
P2=$(for p in $(pgrep -f "/app/extra/wechat/wechat"); do
       h=$(tr '\0' '\n' < /proc/$p/environ 2>/dev/null | grep '^HOME=' | cut -d= -f2)
       case "$h" in *wxdata2) echo -n "$p,";; esac
     done)
cat > /tmp/_ddmark.js <<JS
(function(){
  var pids="$P2".split(",").filter(function(x){return x.length>0;}).map(function(x){return parseInt(x);});
  var ws=workspace.windowList?workspace.windowList():workspace.clientList();
  for(var i=0;i<ws.length;i++){var w=ws[i];
    if(pids.indexOf(w.pid)>=0){ try{ w.opacity=$OPACITY; }catch(e){} }
  }
})();
JS
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript /tmp/_ddmark.js >/dev/null 2>&1
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.start >/dev/null 2>&1
echo "已给微信2打标记（透明度 $OPACITY），涉及进程：${P2:-无}"
