#!/usr/bin/env python3
"""把 adb logcat 里分片输出的测试结果拼回一整包 JSON。

为什么需要它：测试结果是一整包 JSON（26 个 cmd 的回包断言），塞不进 logcat
单行（约 4000 字符），注入的 JS 会切成 3000 字符一片发出来：

    chromium: [INFO:CONSOLE:1] "OCCT-PART 1/3 {...", source: (1)

本脚本从 stdin 读 logcat，只保留**完整且能通过 JSON 解析**的那一轮分片，
原样输出到 stdout。拼不出来就什么都不输出（调用方据此判定超时）。

用法：adb logcat -d -s chromium | python3 tools/bridge-logcat-parse.py
"""
import json
import re
import sys

PART = re.compile(r"OCCT-PART (\d+)/(\d+) (.*)")
# logcat 会在行尾补 `", source: (N)`；JSON 正文里没有未转义的 `", source:`，
# 直接切掉即可。只切一次，避免误伤正文。
TAIL = re.compile(r'", source: .*$')


def main() -> int:
    parts: dict[int, str] = {}
    total: int | None = None
    for line in sys.stdin:
        m = PART.search(line)
        if not m:
            continue
        idx, tot, body = int(m.group(1)), int(m.group(2)), m.group(3)
        parts[idx] = TAIL.sub("", body)
        total = tot
    if not total or len(parts) != total:
        return 1
    text = "".join(parts[i] for i in range(1, total + 1))
    try:
        json.loads(text)
    except Exception:
        return 1
    sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
