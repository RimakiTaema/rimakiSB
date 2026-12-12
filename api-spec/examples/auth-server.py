#!/usr/bin/env python3
"""Local test server for the RimakiSB Hosted Provider API (v1 & v1.1 auth).

Serves:
  GET /rimakisb/manifest.json   (always reachable or auth-gated with --protect-manifest)
  GET /rimakisb/sounds.json     (catalog from --catalog, or default sample list)
  GET /files/<name>             (serves real files from --files-dir, or generates clean sine WAVs)

Examples:
  python3 api-spec/examples/auth-server.py --auth bearer --token dev-secret-123
  python3 api-spec/examples/auth-server.py --auth api-key --token my-key --header X-API-Key
  python3 api-spec/examples/auth-server.py --auth basic --token user:pass
"""
import argparse
import base64
import hmac
import http.server
import io
import json
import math
import os
import struct
import urllib.parse
import wave


def make_sine_wav(duration_sec=1.5, freq=440.0, sample_rate=48000):
    frames = max(1, int(duration_sec * sample_rate))
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(sample_rate)
        samples = bytearray()
        for i in range(frames):
            env = min(1.0, i / 480.0, (frames - i) / 480.0)
            val = int(10000 * env * math.sin(2.0 * math.pi * freq * i / sample_rate))
            samples.extend(struct.pack("<h", val))
        wav.writeframes(bytes(samples))
    return buf.getvalue()


def main():
    parser = argparse.ArgumentParser(description="Run a local RimakiSB test provider.")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--name", default="RimakiSB Test Provider")
    parser.add_argument("--auth", choices=["none", "bearer", "api-key", "basic"], default="none")
    parser.add_argument("--token", default="dev-secret-123", help="Token, API key, or user:pass for basic auth")
    parser.add_argument("--header", default="", help="Custom header name (defaults to Authorization or X-API-Key)")
    parser.add_argument("--protect-manifest", action="store_true", help="Also require auth on /rimakisb/manifest.json")
    parser.add_argument("--catalog", default="api-spec/examples/lists/memes-and-sfx.json")
    parser.add_argument("--files-dir", default="", help="Optional directory of real audio files")
    args = parser.parse_args()

    auth_type = "api_key" if args.auth == "api-key" else args.auth
    header_name = args.header or ("X-API-Key" if auth_type == "api_key" else "Authorization")

    manifest = {
        "rimakisb": True,
        "provider": "rimakisb",
        "name": args.name,
        "version": "1.1" if auth_type != "none" else "1.0",
        "sounds": "/rimakisb/sounds.json",
    }
    if auth_type != "none":
        manifest["auth"] = {
            "required": True,
            "type": auth_type,
            "header": header_name,
            "hint": f"Enter your {auth_type} credential for {header_name}.",
        }

    with open(args.catalog, encoding="utf-8") as f:
        catalog_data = json.load(f)

    def expected_header_value():
        if auth_type == "bearer":
            return f"Bearer {args.token}"
        if auth_type == "basic":
            encoded = base64.b64encode(args.token.encode("utf-8")).decode("ascii")
            return f"Basic {encoded}"
        return args.token

    def is_authorized(headers):
        if auth_type == "none":
            return True
        got = headers.get(header_name, "")
        return hmac.compare_digest(got, expected_header_value())

    class Handler(http.server.BaseHTTPRequestHandler):
        def send_json(self, code, payload, extra_headers=None):
            body = json.dumps(payload, indent=2).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            if extra_headers:
                for k, v in extra_headers.items():
                    self.send_header(k, v)
            self.end_headers()
            self.wfile.write(body)

        def send_unauthorized(self):
            extra = {}
            if auth_type == "bearer":
                extra["WWW-Authenticate"] = 'Bearer realm="RimakiSB"'
            elif auth_type == "basic":
                extra["WWW-Authenticate"] = 'Basic realm="RimakiSB"'
            self.send_json(401, {
                "error": "Authentication required",
                "auth": manifest.get("auth", {"type": auth_type, "header": header_name}),
            }, extra)

        def do_GET(self):
            path = urllib.parse.urlparse(self.path).path
            if path in ("/rimakisb/manifest.json", "/.well-known/rimakisb", "/rimakisb.json"):
                if args.protect_manifest and not is_authorized(self.headers):
                    self.send_unauthorized()
                    return
                self.send_json(200, manifest)
                return

            if path in ("/rimakisb/sounds.json", "/rimakisb/catalog.json", "/rimakisb/sounds"):
                if not is_authorized(self.headers):
                    self.send_unauthorized()
                    return
                self.send_json(200, catalog_data)
                return

            if path.startswith("/files/"):
                if not is_authorized(self.headers):
                    self.send_unauthorized()
                    return
                filename = os.path.basename(urllib.parse.unquote(path[len("/files/"):]))
                if args.files_dir:
                    candidate = os.path.join(os.path.abspath(args.files_dir), filename)
                    if os.path.isfile(candidate):
                        with open(candidate, "rb") as f:
                            data = f.read()
                        self.send_response(200)
                        self.send_header("Content-Type", "application/octet-stream")
                        self.send_header("Content-Length", str(len(data)))
                        self.end_headers()
                        self.wfile.write(data)
                        return
                freq = 330.0 + (sum(ord(c) for c in filename) % 7) * 55.0
                wav_bytes = make_sine_wav(duration_sec=1.5, freq=freq)
                self.send_response(200)
                self.send_header("Content-Type", "audio/wav")
                self.send_header("Content-Length", str(len(wav_bytes)))
                self.end_headers()
                self.wfile.write(wav_bytes)
                return

            self.send_json(404, {"error": "Not found"})

        def log_message(self, fmt, *log_args):
            print(f"[provider] {self.address_string()} - {fmt % log_args}")

    server = http.server.ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"Serving RimakiSB provider at http://{args.host}:{args.port} (auth={auth_type})")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nstopped")


if __name__ == "__main__":
    main()
