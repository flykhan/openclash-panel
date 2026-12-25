#!/usr/bin/env bash
# OC 面板 —— 端到端接口验证
#
# 验证 App 依赖的两条通道是否通：
#   1) Mihomo API : http://$ROUTER_HOST:$API_PORT  （Bearer secret 认证）
#   2) SSH        : $SSH_USER@$ROUTER_HOST          （免密登录）
#
# 用法：
#   API_SECRET=xxxx tools/e2e-test.sh
#   ROUTER_HOST=192.168.1.1 API_SECRET=xxxx SSH_KEY=~/.ssh/openclash_app tools/e2e-test.sh
#
# 可用环境变量：
#   ROUTER_HOST  路由器地址            默认 192.168.1.1
#   API_PORT     Mihomo API 端口       默认 9090
#   API_SECRET   Dashboard Secret      必填（从路由器读：见 README）
#   SSH_KEY      SSH 私钥路径          默认 ~/.ssh/openclash_app
#   SSH_USER     SSH 用户名            默认 root
#   SSH_PORT     SSH 端口              默认 22
#   GROUP        要测试的主策略组名     默认 "🔰 选择节点"
#   TIMEOUT      单次请求超时（秒）     默认 10
#
# 警告：测试项 4 会真的切换一次节点（切到同组另一个节点，然后切回原节点）。
#       脚本在 EXIT/INT/TERM 时都会尝试把节点切回原值。

set -u

# ---------------- 配置 ----------------
ROUTER_HOST="${ROUTER_HOST:-192.168.1.1}"
API_PORT="${API_PORT:-9090}"
API_SECRET="${API_SECRET:-}"
SSH_KEY="${SSH_KEY:-$HOME/.ssh/openclash_app}"
SSH_USER="${SSH_USER:-root}"
SSH_PORT="${SSH_PORT:-22}"
GROUP="${GROUP:-🔰 选择节点}"
TIMEOUT="${TIMEOUT:-10}"

PASS=0
FAIL=0
FAILED_NAMES=()

TMP="$(mktemp -d)" || { echo "无法创建临时目录" >&2; exit 1; }

# 测试项 4 的还原信息；只要开始切过节点就置 1，退出时兜底切回
NEED_RESTORE=0
ORIG_NODE=""

# ---------------- 输出 ----------------
if [ -t 1 ]; then
  C_GREEN=$'\033[32m'; C_RED=$'\033[31m'; C_BOLD=$'\033[1m'; C_DIM=$'\033[2m'; C_RST=$'\033[0m'
else
  C_GREEN=''; C_RED=''; C_BOLD=''; C_DIM=''; C_RST=''
fi

sec()  { printf '\n%s== %s ==%s\n' "$C_BOLD" "$*" "$C_RST"; }
ok()   { PASS=$((PASS + 1)); printf '  %s✅%s %s\n' "$C_GREEN" "$C_RST" "$*"; }
no()   { FAIL=$((FAIL + 1)); FAILED_NAMES+=("$1"); printf '  %s❌%s %s\n' "$C_RED" "$C_RST" "$*"; }
info() { printf '     %s%s%s\n' "$C_DIM" "$*" "$C_RST"; }

# ---------------- 工具 ----------------
# URL 编码（路径段用，"/" 也编码掉）
urlenc() {
  python3 -c 'import urllib.parse,sys; print(urllib.parse.quote(sys.argv[1], safe=""))' "$1"
}

# 发起 API 请求，结果写入 HTTP_CODE / HTTP_BODY
api_req() {
  local method="$1" path="$2" data="${3:-}"
  local url="http://${ROUTER_HOST}:${API_PORT}${path}"
  local -a args=(-sS -m "$TIMEOUT" -X "$method"
                 -H "Authorization: Bearer ${API_SECRET}"
                 -o "$TMP/body" -w '%{http_code}')
  rm -f "$TMP/body"
  if [ -n "$data" ]; then
    args+=(-H 'Content-Type: application/json' --data-binary "$data")
  fi
  HTTP_CODE="$(curl "${args[@]}" "$url" 2>"$TMP/curlerr")" || true
  HTTP_BODY="$(cat "$TMP/body" 2>/dev/null || true)"
  [ -n "$HTTP_CODE" ] || HTTP_CODE="000"
}

# 远端执行 SSH 命令，结果写入 SSH_OUT / SSH_CODE
ssh_run() {
  local cmd="$1"
  SSH_OUT="$(ssh -i "$SSH_KEY" -p "$SSH_PORT" \
    -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null \
    -o BatchMode=yes -o ConnectTimeout=8 \
    -o LogLevel=ERROR \
    "${SSH_USER}@${ROUTER_HOST}" "$cmd" 2>"$TMP/ssherr")"
  SSH_CODE=$?
}

# 从 proxies JSON 里取某组的当前节点，写入全局 NOW_NODE
NOW_NODE=""
read_group_now() {
  local group="$1"
  NOW_NODE="$(python3 - "$TMP/proxies.json" "$group" <<'PY'
import json, sys
path, group = sys.argv[1], sys.argv[2]
try:
    with open(path, encoding='utf-8') as f:
        proxies = json.load(f).get('proxies', {})
except Exception:
    sys.exit(1)
g = proxies.get(group)
if not g or g.get('now') is None:
    sys.exit(1)
print(g['now'])
PY
)"
}

# 从 proxies JSON 里挑一个不等于当前节点的候选，写入全局 ALT_NODE
ALT_NODE=""
pick_alt_node() {
  local group="$1"
  ALT_NODE="$(python3 - "$TMP/proxies.json" "$group" <<'PY'
import json, sys
path, group = sys.argv[1], sys.argv[2]
try:
    with open(path, encoding='utf-8') as f:
        proxies = json.load(f).get('proxies', {})
except Exception:
    sys.exit(1)
g = proxies.get(group) or {}
now = g.get('now')
for n in g.get('all') or []:
    if n != now:
        print(n)
        break
PY
)"
}

# ---------------- 退出兜底：把节点切回原值 ----------------
cleanup() {
  if [ "$NEED_RESTORE" = "1" ] && [ -n "$ORIG_NODE" ]; then
    local enc_g code
    enc_g="$(urlenc "$GROUP")"
    code="$(curl -sS -m "$TIMEOUT" -X PUT -o /dev/null -w '%{http_code}' \
      -H "Authorization: Bearer ${API_SECRET}" \
      -H 'Content-Type: application/json' \
      --data-binary "$(python3 -c 'import json,sys; print(json.dumps({"name": sys.argv[1]}))' "$ORIG_NODE")" \
      "http://${ROUTER_HOST}:${API_PORT}/proxies/${enc_g}" 2>/dev/null || echo 000)"
    printf '\n%s[兜底]%s 正在把「%s」切回「%s」…… HTTP %s\n' "$C_BOLD" "$C_RST" "$GROUP" "$ORIG_NODE" "$code"
    if [ "$code" = "204" ]; then
      printf '%s[兜底]%s 已切回原节点「%s」\n' "$C_GREEN" "$C_RST" "$ORIG_NODE"
    else
      printf '%s[兜底]%s 切回失败！请手动执行：\n' "$C_RED" "$C_RST"
      printf '  curl -X PUT -H "Authorization: Bearer $API_SECRET" -H "Content-Type: application/json" \\\n'
      printf '    -d %s "http://%s:%s/proxies/%s"\n' \
        "$(python3 -c 'import json,sys; print(json.dumps({"name": sys.argv[1]}))' "$ORIG_NODE")" \
        "$ROUTER_HOST" "$API_PORT" "$enc_g"
    fi
  fi
  rm -rf "$TMP"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ---------------- 前置检查 ----------------
printf '%sOC 面板端到端测试%s\n' "$C_BOLD" "$C_RST"
printf '  路由器    : %s:%s\n' "$ROUTER_HOST" "$API_PORT"
printf '  SSH       : %s@%s:%s\n' "$SSH_USER" "$ROUTER_HOST" "$SSH_PORT"
printf '  主策略组  : %s\n' "$GROUP"
printf '  私钥      : %s\n' "$SSH_KEY"

if ! command -v python3 >/dev/null 2>&1; then
  echo "缺少 python3，脚本需要它来解析 JSON。" >&2
  exit 1
fi
if ! command -v curl >/dev/null 2>&1; then
  echo "缺少 curl。" >&2
  exit 1
fi
if [ -z "$API_SECRET" ]; then
  echo "未设置 API_SECRET。用法：API_SECRET=xxxx $0" >&2
  exit 1
fi

# =========================================================
sec "1. GET /version —— 验证 Dashboard Secret"
# =========================================================
api_req GET /version
if [ "$HTTP_CODE" = "200" ]; then
  ok "HTTP 200"
  info "响应: $(python3 -c '
import json,sys
try:
    with open(sys.argv[1], encoding="utf-8") as f:
        d = json.load(f)
except Exception:
    print("(响应解析失败)"); raise SystemExit
print("core=%s meta=%s version=%s" % ("mihomo" if d.get("meta") else "clash", d.get("meta"), d.get("version")))
' "$TMP/body" 2>/dev/null || echo "$HTTP_BODY")"
else
  no "期望 HTTP 200，实际 ${HTTP_CODE}（secret 错误、IP 不对，或 9090 没开）"
  info "响应: ${HTTP_BODY:0:200}"
  [ -s "$TMP/curlerr" ] && info "curl: $(head -c 200 "$TMP/curlerr")"
fi

# 反向验证：不带密钥应该 401（证明密钥真的在起作用）
NOAUTH_CODE="$(curl -sS -m "$TIMEOUT" -o /dev/null -w '%{http_code}' \
  "http://${ROUTER_HOST}:${API_PORT}/version" 2>/dev/null || echo 000)"
if [ "$NOAUTH_CODE" = "401" ]; then
  info "反向验证：不带密钥返回 401，认证确实生效"
else
  info "反向验证：不带密钥返回 ${NOAUTH_CODE}（预期 401，若为 200 说明面板未设密钥）"
fi

# =========================================================
sec "2. GET /proxies —— 列出策略组"
# =========================================================
api_req GET /proxies
if [ "$HTTP_CODE" = "200" ]; then
  cp "$TMP/body" "$TMP/proxies.json"
  GROUPS_SUMMARY="$(python3 - "$TMP/proxies.json" <<'PY'
import json, sys
try:
    with open(sys.argv[1], encoding='utf-8') as f:
        proxies = json.load(f).get('proxies', {})
except Exception as e:
    print("解析失败: %s" % e); raise SystemExit
sel = [(n, v) for n, v in proxies.items() if v.get('all')]
print("共 %d 个策略组，其中 %d 个可选节点" % (len(proxies), len(sel)))
for n, v in sel:
    print("  %-24s %-9s now=%s (%d 节点)" % (n, v.get('type'), v.get('now'), len(v['all'])))
PY
)"
  ok "HTTP 200，拿到策略组"
  echo "$GROUPS_SUMMARY" | while IFS= read -r l; do info "$l"; done
else
  no "期望 HTTP 200，实际 ${HTTP_CODE}"
  info "响应: ${HTTP_BODY:0:200}"
fi

# =========================================================
sec "3. 读取主策略组「$GROUP」的当前节点"
# =========================================================
if [ ! -s "$TMP/proxies.json" ]; then
  no "跳过：第 2 步没拿到 /proxies 数据"
else
  if read_group_now "$GROUP"; then
    ok "当前节点: $NOW_NODE"
    ORIG_NODE="$NOW_NODE"
    info "组内节点数: $(python3 - "$TMP/proxies.json" "$GROUP" <<'PY'
import json, sys
with open(sys.argv[1], encoding='utf-8') as f:
    proxies = json.load(f).get('proxies', {})
print(len((proxies.get(sys.argv[2]) or {}).get('all') or []))
PY
)"
  else
    no "策略组「$GROUP」不存在，或没有 now 字段"
    info "可用组名见第 2 步输出；可用 GROUP='组名' $0 指定其它组"
  fi
fi

# =========================================================
sec "4. PUT /proxies/<组名> —— 切换节点（会自动切回）"
# =========================================================
ALT_NODE=""
if [ -n "$ORIG_NODE" ]; then pick_alt_node "$GROUP"; fi

if [ -z "$ORIG_NODE" ]; then
  no "跳过：第 3 步没拿到原节点，无法安全切换"
elif [ -z "$ALT_NODE" ]; then
  no "跳过：组内找不到与当前节点不同的候选节点"
else
  ENC_G="$(urlenc "$GROUP")"
  BODY_ALT="$(python3 -c 'import json,sys; print(json.dumps({"name": sys.argv[1]}))' "$ALT_NODE")"
  BODY_ORIG="$(python3 -c 'import json,sys; print(json.dumps({"name": sys.argv[1]}))' "$ORIG_NODE")"

  info "原节点: $ORIG_NODE"
  info "试探节点: $ALT_NODE"
  NEED_RESTORE=1

  # 4a. 切过去
  api_req PUT "/proxies/${ENC_G}" "$BODY_ALT"
  if [ "$HTTP_CODE" = "204" ]; then
    ok "切换到「$ALT_NODE」→ HTTP 204"
  else
    no "切换失败，期望 204，实际 ${HTTP_CODE}"
    info "响应: ${HTTP_BODY:0:200}"
  fi

  # 4b. 确认服务端真的变了
  api_req GET "/proxies/${ENC_G}"
  if [ "$HTTP_CODE" = "200" ]; then
    VERIFY_NODE="$(python3 -c '
import json,sys
try:
    with open(sys.argv[1], encoding="utf-8") as f:
        print(json.load(f).get("now") or "")
except Exception: print("")
' "$TMP/body")"
    if [ "$VERIFY_NODE" = "$ALT_NODE" ]; then
      ok "服务端确认已切换 → $VERIFY_NODE"
    else
      no "服务端当前节点是「$VERIFY_NODE」，不是期望的「$ALT_NODE」"
    fi
  else
    no "回读 /proxies/<组名> 失败，HTTP ${HTTP_CODE}"
  fi

  # 4c. 切回原节点（无论前面成功与否都要做）
  api_req PUT "/proxies/${ENC_G}" "$BODY_ORIG"
  if [ "$HTTP_CODE" = "204" ]; then
    ok "切回「$ORIG_NODE」→ HTTP 204"
    NEED_RESTORE=0
  else
    no "切回失败，期望 204，实际 ${HTTP_CODE}"
    info "响应: ${HTTP_BODY:0:200}"
    info "退出时兜底逻辑会再试一次"
  fi

  # 4d. 最终确认
  api_req GET "/proxies/${ENC_G}"
  FINAL_NODE="$(python3 -c '
import json,sys
try:
    with open(sys.argv[1], encoding="utf-8") as f:
        print(json.load(f).get("now") or "")
except Exception: print("")
' "$TMP/body")"
  if [ "$FINAL_NODE" = "$ORIG_NODE" ]; then
    ok "最终确认：当前节点已恢复为「$ORIG_NODE」"
  else
    no "最终确认失败：当前节点是「$FINAL_NODE」，原节点是「$ORIG_NODE」"
    NEED_RESTORE=1
  fi
fi

# =========================================================
sec "5. GET /connections —— 连接接口"
# =========================================================
api_req GET /connections
if [ "$HTTP_CODE" = "200" ]; then
  ok "HTTP 200"
  info "$(python3 -c '
import json,sys
try:
    with open(sys.argv[1], encoding="utf-8") as f:
        d = json.load(f)
except Exception: print("响应解析失败"); raise SystemExit
print("当前连接数: %d" % len(d.get("connections") or []))
' "$TMP/body" 2>/dev/null || echo "响应: ${HTTP_BODY:0:120}")"
else
  no "期望 HTTP 200，实际 ${HTTP_CODE}"
  info "响应: ${HTTP_BODY:0:200}"
fi

# =========================================================
sec "6. GET /rules —— 规则接口"
# =========================================================
api_req GET /rules
if [ "$HTTP_CODE" = "200" ]; then
  ok "HTTP 200"
  info "$(python3 -c '
import json,sys
try:
    with open(sys.argv[1], encoding="utf-8") as f:
        d = json.load(f)
except Exception: print("响应解析失败"); raise SystemExit
r = d.get("rules") or []
print("规则条数: %d" % len(r))
for x in r[:3]:
    print("  %s %s -> %s" % (x.get("type"), x.get("payload"), x.get("proxy")))
' "$TMP/body" 2>/dev/null || echo "响应: ${HTTP_BODY:0:120}")"
else
  no "期望 HTTP 200，实际 ${HTTP_CODE}"
  info "响应: ${HTTP_BODY:0:200}"
fi

# =========================================================
sec "7. SSH 免密登录"
# =========================================================
if [ ! -f "$SSH_KEY" ]; then
  no "私钥不存在: $SSH_KEY"
  info "生成：ssh-keygen -t ed25519 -f $SSH_KEY -N ''，然后 ssh-copy-id -i $SSH_KEY.pub root@$ROUTER_HOST"
else
  ssh_run 'echo OC_SSH_OK'
  if [ "$SSH_CODE" = "0" ] && [ "$SSH_OUT" = "OC_SSH_OK" ]; then
    ok "免密登录成功（BatchMode，无密码）"
    ssh_run 'uname -srm; cat /etc/openwrt_release 2>/dev/null | grep -E "DISTRIB_(ID|RELEASE)" | tr "\n" " "'
    info "路由器: $(echo "$SSH_OUT" | tr '\n' ' ')"
  else
    no "免密登录失败（退出码 ${SSH_CODE}）"
    info "输出: $(echo "$SSH_OUT" | head -c 200)"
    [ -s "$TMP/ssherr" ] && info "错误: $(head -c 300 "$TMP/ssherr")"
    info "先手动确认：ssh -i $SSH_KEY root@$ROUTER_HOST"
  fi
fi

# =========================================================
sec "8. SSH 读取订阅列表（uci show openclash）"
# =========================================================
ssh_run "uci show openclash | grep config_subscribe"
if [ "$SSH_CODE" = "0" ] && [ -n "$SSH_OUT" ]; then
  SUBS="$(printf '%s\n' "$SSH_OUT" | grep "\.name=" | sed "s/.*\.name='//; s/'$//")"
  COUNT="$(printf '%s\n' "$SUBS" | grep -c . || true)"
  ok "读到 ${COUNT} 个订阅"
  printf '%s\n' "$SUBS" | while IFS= read -r n; do [ -n "$n" ] && info "订阅名: $n"; done
  info "原始字段数: $(printf '%s\n' "$SSH_OUT" | grep -c . || true)"
else
  no "读取订阅失败（退出码 ${SSH_CODE}）"
  info "输出: $(echo "$SSH_OUT" | head -c 200)"
  [ -s "$TMP/ssherr" ] && info "错误: $(head -c 300 "$TMP/ssherr")"
fi

# =========================================================
sec "9. SSH 读取配置文件列表（/etc/openclash/config/）"
# =========================================================
ssh_run 'ls -1 /etc/openclash/config/ 2>/dev/null'
if [ "$SSH_CODE" = "0" ] && [ -n "$SSH_OUT" ]; then
  COUNT="$(printf '%s\n' "$SSH_OUT" | grep -c . || true)"
  ok "读到 ${COUNT} 个配置文件"
  printf '%s\n' "$SSH_OUT" | while IFS= read -r f; do [ -n "$f" ] && info "配置: $f"; done
else
  no "读取配置文件列表失败（退出码 ${SSH_CODE}）"
  info "输出: $(echo "$SSH_OUT" | head -c 200)"
  [ -s "$TMP/ssherr" ] && info "错误: $(head -c 300 "$TMP/ssherr")"
fi

# =========================================================
# 汇总
# =========================================================
printf '\n%s──────────── 汇总 ────────────%s\n' "$C_BOLD" "$C_RST"
if [ "$FAIL" = "0" ]; then
  printf '%s全部通过：%d 项%s\n' "$C_GREEN" "$PASS" "$C_RST"
else
  printf '%s通过 %d 项%s，%s失败 %d 项%s\n' "$C_GREEN" "$PASS" "$C_RST" "$C_RED" "$FAIL" "$C_RST"
  for n in "${FAILED_NAMES[@]}"; do
    printf '  %s- %s%s\n' "$C_RED" "$n" "$C_RST"
  done
fi
printf '当前节点: %s（应为「%s」）\n' "${FINAL_NODE:-未验证}" "$ORIG_NODE"

[ "$FAIL" = "0" ] || exit 1
exit 0
