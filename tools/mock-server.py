#!/usr/bin/env python3
"""
Mock Mihomo API，用于生成功能演示截图。

返回的数据全是通用示例，不包含任何真实环境信息。
启动：python3 tools/mock-server.py 8899
"""

import json
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import unquote, urlparse

GROUPS = {
    "🚀 节点选择": {
        "type": "Selector",
        "now": "🇭🇰 香港 01",
        "all": [
            "🇭🇰 香港 01", "🇭🇰 香港 02", "🇭🇰 香港 03",
            "🇯🇵 日本 01", "🇯🇵 日本 02",
            "🇸🇬 新加坡 01",
            "🇺🇸 美国 01", "🇺🇸 美国 02",
            "🇹🇼 台湾 01",
            "DIRECT", "REJECT",
        ],
    },
    "📺 流媒体": {
        "type": "Selector",
        "now": "🚀 节点选择",
        "all": ["🚀 节点选择", "🇭🇰 香港 01", "🇯🇵 日本 01", "DIRECT"],
    },
    "🌍 全球流量": {
        "type": "Selector",
        "now": "🚀 节点选择",
        "all": ["🚀 节点选择", "DIRECT"],
    },
    "🏠 国内网站": {
        "type": "Selector",
        "now": "DIRECT",
        "all": ["DIRECT", "🚀 节点选择"],
    },
    "🛑 广告拦截": {
        "type": "Selector",
        "now": "REJECT",
        "all": ["REJECT", "DIRECT"],
    },
    "♻️ 自动选择": {
        "type": "URLTest",
        "now": "🇭🇰 香港 02",
        "all": ["🇭🇰 香港 01", "🇭🇰 香港 02", "🇯🇵 日本 01"],
    },
}

DELAYS = {
    "🇭🇰 香港 01": 42,
    "🇭🇰 香港 02": 58,
    "🇭🇰 香港 03": 76,
    "🇯🇵 日本 01": 118,
    "🇯🇵 日本 02": 156,
    "🇸🇬 新加坡 01": 203,
    "🇺🇸 美国 01": 312,
    "🇺🇸 美国 02": 389,
    "🇹🇼 台湾 01": 94,
}

CONNECTIONS = {
    "downloadTotal": 48_200_000_000,
    "uploadTotal": 3_900_000_000,
    "connections": [
        {
            "id": "c1",
            "metadata": {
                "host": "example.com",
                "destinationIP": "93.184.216.34",
                "destinationPort": "443",
                "network": "tcp",
                "type": "HTTPS",
            },
            "rule": "DomainSuffix",
            "rulePayload": "example.com",
            "chains": ["🇭🇰 香港 01", "🚀 节点选择", "PROXY"],
            "upload": 1_200_000,
            "download": 48_000_000,
            "start": "2026-12-25T10:00:00Z",
        },
        {
            "id": "c2",
            "metadata": {
                "host": "api.github.com",
                "destinationIP": "140.82.112.6",
                "destinationPort": "443",
                "network": "tcp",
                "type": "HTTPS",
            },
            "rule": "DomainKeyword",
            "rulePayload": "github",
            "chains": ["🇭🇰 香港 01", "🚀 节点选择", "PROXY"],
            "upload": 320_000,
            "download": 4_500_000,
            "start": "2026-12-25T10:02:00Z",
        },
        {
            "id": "c3",
            "metadata": {
                "host": "cdn.example.net",
                "destinationIP": "104.16.0.1",
                "destinationPort": "443",
                "network": "tcp",
                "type": "HTTPS",
            },
            "rule": "DomainSuffix",
            "rulePayload": "example.net",
            "chains": ["🇯🇵 日本 01", "🚀 节点选择", "PROXY"],
            "upload": 890_000,
            "download": 12_300_000,
            "start": "2026-12-25T10:05:00Z",
        },
    ],
}

RULES = [
    {"type": "Domain", "payload": "example.com", "proxy": "🚀 节点选择", "size": 1},
    {"type": "DomainSuffix", "payload": "example.net", "proxy": "🚀 节点选择", "size": 1},
    {"type": "DomainKeyword", "payload": "github", "proxy": "🚀 节点选择", "size": 1},
    {"type": "DomainSuffix", "payload": "apple.com", "proxy": "DIRECT", "size": 1},
    {"type": "DomainSuffix", "payload": "cn", "proxy": "DIRECT", "size": 1},
    {"type": "GeoIP", "payload": "CN", "proxy": "DIRECT", "size": 1},
    {"type": "Match", "payload": "", "proxy": "🚀 节点选择", "size": 1},
]


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type")
        self.send_header("Access-Control-Allow-Methods", "GET, PUT, PATCH, DELETE, OPTIONS")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self):
        self.send_response(200)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type")
        self.send_header("Access-Control-Allow-Methods", "GET, PUT, PATCH, DELETE, OPTIONS")
        self.end_headers()

    def do_GET(self):
        path = unquote(urlparse(self.path).path)

        if path == "/version":
            self._send(200, {"meta": True, "version": "v1.19.35"})
            return

        if path == "/proxies":
            self._send(200, {"proxies": GROUPS})
            return

        if path.startswith("/proxies/"):
            rest = path[len("/proxies/"):]
            if rest.endswith("/delay"):
                node = rest[:-len("/delay")]
                d = DELAYS.get(node)
                if d is None:
                    self._send(200, {"message": "timeout"})
                else:
                    self._send(200, {"delay": d})
                return
            g = GROUPS.get(rest)
            if g:
                self._send(200, g)
            else:
                self._send(404, {"message": "not found"})
            return

        if path == "/connections":
            self._send(200, CONNECTIONS)
            return

        if path == "/rules":
            self._send(200, {"rules": RULES})
            return

        if path == "/configs":
            self._send(200, {"mode": "rule", "logLevel": "info"})
            return

        self._send(404, {"message": "not found"})

    def do_PUT(self):
        self._send(204, {})

    def do_PATCH(self):
        self._send(204, {})

    def do_DELETE(self):
        self._send(204, {})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8899
    server = HTTPServer(("127.0.0.1", port), Handler)
    print(f"mock server on http://127.0.0.1:{port}")
    server.serve_forever()
