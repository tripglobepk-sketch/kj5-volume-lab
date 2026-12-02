#!/usr/bin/env python3
"""Run one shell command per HTTP request - a bridge for debugging a phone remotely.

Runs in Termux on the phone itself, so the command is a shell on the device. With
BRIDGE_ROOT=su (the default) it goes through KernelSU's su, which is what gives access to
`logcat`, `dumpsys activity services`, `settings put system ...` and friends.

    BRIDGE_KEY=$(openssl rand -hex 24) BRIDGE_ROOT=su python phone_bridge.py
    cloudflared tunnel --url http://127.0.0.1:8765

Then open https://<tunnel>.trycloudflare.com/openapi.json and add that URL in FreeMilk's
Integrations tab (web API, header X-Api-Key = BRIDGE_KEY). See ../docs/phone-access.md.

Nothing here is bound to anything but 127.0.0.1: the only way in is the tunnel, and every
request needs the key. Stop the tunnel when done - the URL is a root shell.
"""

import json
import os
import subprocess
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

KEY = os.environ.get("BRIDGE_KEY", "")
ROOT = os.environ.get("BRIDGE_ROOT", "su")
PORT = int(os.environ.get("BRIDGE_PORT", "8765"))
LIMIT = 20000
TIMEOUT = 120

SPEC = {
    "openapi": "3.0.3",
    "info": {
        "title": "Phone bridge",
        "version": "1.0",
        "description": "Runs one shell command on the phone and returns its output.",
    },
    "paths": {
        "/sh": {
            "post": {
                "operationId": "sh",
                "summary": "Run one shell command on the phone",
                "description": "Output is truncated to the last 20000 characters.",
                "requestBody": {
                    "required": True,
                    "content": {
                        "application/json": {
                            "schema": {
                                "type": "object",
                                "required": ["cmd"],
                                "properties": {
                                    "cmd": {"type": "string", "description": "Shell command"}
                                },
                            }
                        }
                    },
                },
                "responses": {
                    "200": {
                        "description": "The command ran",
                        "content": {
                            "application/json": {
                                "schema": {
                                    "type": "object",
                                    "properties": {
                                        "code": {"type": "integer"},
                                        "out": {"type": "string"},
                                        "err": {"type": "string"},
                                    },
                                }
                            }
                        },
                    }
                },
            }
        }
    },
}


def tail(text):
    text = text or ""
    if len(text) <= LIMIT:
        return text
    return "..." + text[-LIMIT:]


class Handler(BaseHTTPRequestHandler):
    server_version = "phone-bridge/1.0"

    def log_message(self, fmt, *args):
        pass  # keep Termux quiet; the answers come back in the JSON

    def send_json(self, code, payload):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.split("?")[0] == "/openapi.json":
            self.send_json(200, SPEC)
        else:
            self.send_json(404, {"error": "only /openapi.json and POST /sh"})

    def do_POST(self):
        if not KEY or self.headers.get("X-Api-Key") != KEY:
            self.send_json(401, {"error": "X-Api-Key missing or wrong"})
            return
        if self.path.split("?")[0] != "/sh":
            self.send_json(404, {"error": "only /openapi.json and POST /sh"})
            return
        try:
            length = int(self.headers.get("Content-Length") or 0)
            body = json.loads(self.rfile.read(length) or b"{}")
            cmd = body.get("cmd") or ""
        except Exception as exc:  # noqa: BLE001 - a bad body must not kill the bridge
            self.send_json(400, {"error": "bad body: %s" % exc})
            return
        if not cmd:
            self.send_json(400, {"error": "cmd is required"})
            return
        args = [ROOT, "-c", cmd] if ROOT == "su" else ["sh", "-c", cmd]
        try:
            done = subprocess.run(args, capture_output=True, text=True, timeout=TIMEOUT)
            self.send_json(
                200,
                {"code": done.returncode, "out": tail(done.stdout), "err": tail(done.stderr)},
            )
        except subprocess.TimeoutExpired:
            self.send_json(200, {"code": 124, "out": "", "err": "timed out"})
        except Exception as exc:  # noqa: BLE001 - e.g. su refused
            self.send_json(200, {"code": 127, "out": "", "err": str(exc)})


if __name__ == "__main__":
    if not KEY:
        raise SystemExit("set BRIDGE_KEY first, e.g. BRIDGE_KEY=$(openssl rand -hex 24) ...")
    if ROOT not in ("su", "sh"):
        raise SystemExit("BRIDGE_ROOT must be su or sh")
    print("phone bridge on http://127.0.0.1:%d (root: %s)" % (PORT, ROOT == "su"))
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
