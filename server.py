#!/usr/bin/env python3
"""Android (Termux) uzerinde calisan yerel SMS sunucusu.

Sadece standart kutuphane kullanir. Ayni Wi-Fi veya hotspot uzerinden
iPhone Safari ile http://<android-ip>:8080/?key=<TOKEN> adresinden okunur.
"""
import hmac
import json
import os
import secrets
import socket
import subprocess
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

PORT = int(os.environ.get("SMS_PORT", "8080"))
LIMIT = int(os.environ.get("SMS_LIMIT", "50"))
TOKEN_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".token")


def load_token():
    if os.path.exists(TOKEN_FILE):
        with open(TOKEN_FILE, encoding="utf-8") as f:
            return f.read().strip()
    token = secrets.token_urlsafe(12)
    with open(TOKEN_FILE, "w", encoding="utf-8") as f:
        f.write(token)
    return token


TOKEN = load_token()


def read_sms():
    """termux-sms-list ile gelen kutusunu okur."""
    out = subprocess.run(
        ["termux-sms-list", "-l", str(LIMIT), "-t", "inbox"],
        capture_output=True, text=True, timeout=20, check=True,
    ).stdout
    items = json.loads(out or "[]")
    return [
        {
            "id": m.get("_id"),
            "from": m.get("sender") or m.get("number") or "?",
            "body": m.get("body", ""),
            "date": m.get("received", ""),
        }
        for m in items
    ]


PAGE = """<!doctype html>
<html lang="tr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="apple-mobile-web-app-capable" content="yes">
<title>SMS</title>
<style>
body{font-family:-apple-system,sans-serif;margin:0;background:#f2f2f7}
h1{font-size:18px;margin:0;padding:14px;background:#fff;position:sticky;top:0}
.m{background:#fff;margin:8px;padding:10px 12px;border-radius:12px}
.f{font-weight:600}.d{color:#8e8e93;font-size:12px}.b{margin-top:4px;white-space:pre-wrap}
</style></head><body>
<h1>Gelen SMS <span id="s" class="d"></span></h1><div id="l"></div>
<script>
const key = new URLSearchParams(location.search).get("key") || "";
const esc = t => t.replace(/[&<>]/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;"}[c]));
async function load(){
  try{
    const r = await fetch("/api/messages?key=" + encodeURIComponent(key));
    if(!r.ok) throw 0;
    const j = await r.json();
    document.getElementById("l").innerHTML = j.map(m =>
      `<div class="m"><div class="f">${esc(m.from)}</div><div class="d">${esc(String(m.date))}</div><div class="b">${esc(m.body)}</div></div>`).join("");
    document.getElementById("s").textContent = "• " + new Date().toLocaleTimeString();
  }catch(e){ document.getElementById("s").textContent = "• baglanti yok"; }
}
load(); setInterval(load, 3000);
</script></body></html>"""


class Handler(BaseHTTPRequestHandler):
    def _send(self, code, body, ctype):
        data = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        url = urlparse(self.path)
        key = parse_qs(url.query).get("key", [""])[0]
        if not hmac.compare_digest(key, TOKEN):
            return self._send(403, "Yetkisiz", "text/plain; charset=utf-8")
        if url.path == "/":
            return self._send(200, PAGE, "text/html; charset=utf-8")
        if url.path == "/api/messages":
            try:
                body = json.dumps(read_sms(), ensure_ascii=False)
                return self._send(200, body, "application/json; charset=utf-8")
            except Exception as e:  # termux-api yok, izin yok vb.
                return self._send(500, json.dumps({"error": str(e)}), "application/json")
        self._send(404, "Bulunamadi", "text/plain; charset=utf-8")

    def log_message(self, *args):
        pass


def local_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))  # paket gonderilmez, sadece rota secilir
        return s.getsockname()[0]
    except OSError:
        return "<android-ip>"
    finally:
        s.close()


if __name__ == "__main__":
    print("iPhone Safari'de ac:")
    print(f"  http://{local_ip()}:{PORT}/?key={TOKEN}")
    print("Durdurmak icin Ctrl+C")
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
