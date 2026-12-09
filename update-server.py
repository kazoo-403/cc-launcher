# dist\ を家のLANに配る（update-server.ps1 のタスクが pythonw で起動する）
# pythonw は標準エラーが無く、http.server がアクセスのログを書こうとして接続ごと落ちるので、ログはファイルへ回す
import functools
import http.server
import os
import sys

root = os.path.dirname(os.path.abspath(__file__))
log_dir = os.path.join(os.environ.get("LOCALAPPDATA", root), "cc-launcher")
os.makedirs(log_dir, exist_ok=True)
sys.stdout = sys.stderr = open(os.path.join(log_dir, "update-server.log"), "a", buffering=1, encoding="utf-8")

port = int(sys.argv[1]) if len(sys.argv) > 1 else 8766
handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=os.path.join(root, "dist"))
http.server.ThreadingHTTPServer(("", port), handler).serve_forever()