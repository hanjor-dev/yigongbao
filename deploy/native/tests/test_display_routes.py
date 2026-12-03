"""Smoke-test native public file and viewer routes against a loopback fixture."""
import http.client
import http.server
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import threading
import time
import unittest


class Upstream(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        payload = json.dumps([self.path, self.headers["Host"], self.headers["X-Forwarded-Proto"]]).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, *args):
        pass


def request(port, path):
    client = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
    try:
        client.request("GET", path)
        response = client.getresponse()
        return response.status, response.read()
    finally:
        client.close()


class NativeDisplayRoutesTest(unittest.TestCase):
    def test_native_prefixes_and_forwarded_origin(self):
        nginx = os.environ.get("YGB_NGINX_BIN") or shutil.which("nginx")
        if not nginx:
            self.skipTest("nginx is unavailable")
        native = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as sandbox, http.server.ThreadingHTTPServer(("127.0.0.1", 0), Upstream) as upstream:
            root = Path(sandbox).resolve()
            for folder in ("temp", "logs"):
                (root / folder).mkdir()
            with socket.socket() as reserved:
                reserved.bind(("127.0.0.1", 0))
                port = reserved.getsockname()[1]
            proxy = root / "proxy.inc"
            shutil.copyfile(native / "proxy.inc", proxy)
            routes = (native / "routes.inc").read_text().replace(
                "/etc/nginx/snippets/yigongbao-native-proxy.inc", f'"{proxy.as_posix()}"'
            ).replace("127.0.0.1:8081", f"127.0.0.1:{upstream.server_port}")
            connection_map = (native / "nginx.conf").read_text().split("server {", 1)[0]
            (root / "nginx.conf").write_text(
                f"daemon off; master_process off; events {{ worker_connections 128; }} http {{ {connection_map} "
                f"server {{ listen 127.0.0.1:{port}; {routes} }} }}"
            )
            cmd = [nginx, "-p", root.as_posix() + "/", "-c", "nginx.conf"]
            flags = subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0
            checked = subprocess.run(cmd + ["-t"], cwd=root, capture_output=True, creationflags=flags)
            self.assertEqual(0, checked.returncode, checked.stderr.decode(errors="replace"))
            proc = subprocess.Popen(cmd, cwd=root, creationflags=flags)
            thread = threading.Thread(target=upstream.serve_forever, daemon=True)
            thread.start()
            try:
                for attempt in range(40):
                    try:
                        with socket.create_connection(("127.0.0.1", port), timeout=0.1):
                            break
                    except OSError:
                        if attempt == 39:
                            raise
                        time.sleep(0.05)
                for path, target in (
                    ("/yi/imaging/v1/config?orderId=7", "/api/imaging/v1/config?orderId=7"),
                    ("/api/imaging/v1/stl-list?orderId=7", "/api/imaging/v1/stl-list?orderId=7"),
                    ("/api/files/public/order-display/sample", "/api/files/public/order-display/sample"),
                ):
                    status, body = request(port, path)
                    self.assertEqual(200, status)
                    self.assertEqual([target, f"127.0.0.1:{port}", "http"], json.loads(body))
            finally:
                proc.terminate()
                proc.wait(timeout=5)
                upstream.shutdown()
                thread.join(timeout=2)


if __name__ == "__main__":
    unittest.main()
