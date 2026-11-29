#!/usr/bin/env python3
"""ddcontrol —— 手机 Linux 上的常驻控制服务（a1 做）
用法: python3 ddcontrol.py [端口]   默认 8910

接口（都要带 token）:
  GET  /ping                  -> ddcontrol ok
  POST /run   body=shell命令   -> 执行并回传输出（默认超时 120s，可用 ?t=秒 覆盖）
  GET  /shot                  -> 现场截图 PNG
  GET  /info                  -> 基本信息（桌面、窗口数、负载）

鉴权: /root/.config/ddcontrol.token 第一行；请求头 X-DD-Token 或 ?token= 都可以
"""
import os, subprocess, sys, time, json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8910
TOKEN_FILE = os.path.expanduser("~/.config/ddcontrol.token")
SHOT = "/tmp/.ddcontrol-shot.png"


def token():
    try:
        return open(TOKEN_FILE).read().strip()
    except Exception:
        t = os.urandom(16).hex()
        os.makedirs(os.path.dirname(TOKEN_FILE), exist_ok=True)
        open(TOKEN_FILE, "w").write(t + "\n")
        os.chmod(TOKEN_FILE, 0o600)
        return t


TOKEN = token()


def sh(cmd, timeout=120):
    try:
        p = subprocess.run(["bash", "-lc", cmd], capture_output=True, timeout=timeout)
        out = p.stdout + p.stderr
        return p.returncode, out.decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        return 124, "超时（%ss）" % timeout
    except Exception as e:
        return 1, "执行失败: %r" % (e,)


class H(BaseHTTPRequestHandler):
    server_version = "ddcontrol/1.0"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s  %s\n" % (time.strftime("%F %T"), fmt % args))

    def _auth(self):
        t = self.headers.get("X-DD-Token")
        if not t:
            q = self.path.split("?", 1)[1] if "?" in self.path else ""
            for kv in q.split("&"):
                if kv.startswith("token="):
                    t = kv[6:]
        return t == TOKEN

    def _send(self, code, body, ctype="text/plain; charset=utf-8"):
        if isinstance(body, str):
            body = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except Exception:
            pass

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        if path == "/ping":
            return self._send(200, "ddcontrol ok")
        if not self._auth():
            return self._send(403, "token 不对")
        if path == "/shot":
            rc, out = sh("spectacle -b -n -f -o %s >/dev/null 2>&1; ls -l %s" % (SHOT, SHOT), 60)
            try:
                data = open(SHOT, "rb").read()
            except Exception:
                return self._send(500, "截图失败: " + out)
            return self._send(200, data, "image/png")
        if path == "/info":
            # cn35：身份放最前面，多台设备时一眼看出是哪台。
            # /root/.dd-device 由 App 侧 DeviceIdentity.sync() 写入（型号 / 自定义名 / 8 位ID）
            rc, ident = sh("sed -n '1,3p' /root/.dd-device 2>/dev/null", 5)
            ident = (ident or "").strip()
            rc, out = sh("echo 桌面=$(qdbus6 org.kde.KWin /KWin org.kde.KWin.currentDesktop 2>/dev/null); "
                        "echo 负载=$(cut -d' ' -f1-3 /proc/loadavg); "
                        "echo 根盘=$(df -h / | tail -1 | awk '{print $4\" 可用\"}'); "
                        "echo 微信进程=$(pgrep -c -f /app/extra/wechat/wechat)", 30)
            if ident:
                out = "设备=" + " · ".join(ident.splitlines()) + "\n" + out
            return self._send(200, out)
        return self._send(404, "no such endpoint")

    def do_POST(self):
        if not self._auth():
            return self._send(403, "token 不对")
        path = self.path.split("?", 1)[0]
        n = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(n).decode("utf-8", "replace") if n else ""
        if path == "/run":
            timeout = 120
            if "t=" in self.path:
                for kv in self.path.split("?", 1)[1].split("&"):
                    if kv.startswith("t="):
                        try:
                            timeout = int(kv[2:])
                        except Exception:
                            pass
            rc, out = sh(body, timeout)
            return self._send(200, "#RC=%s\n%s" % (rc, out))
        return self._send(404, "no such endpoint")


if __name__ == "__main__":
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), H)
    sys.stderr.write("ddcontrol 监听 0.0.0.0:%d  token 文件 %s\n" % (PORT, TOKEN_FILE))
    srv.serve_forever()
