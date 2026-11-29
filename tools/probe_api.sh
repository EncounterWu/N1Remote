#!/usr/bin/env bash
# 探测 YYF 固件 8080 服务是否提供"文字输入"类接口
# 用法：
#   bash tools/probe_api.sh 192.168.1.113
#   bash tools/probe_api.sh 192.168.1.113 --type     # 额外试发一个字母 a（会在盒子当前焦点打字）
#
# 说明：只在局域网内对盒子做只读探测（GET/OPTIONS/空 POST），
#      加 --type 才会真的往盒子里打一个字符，用于验证 keyevent 是否接受任意键码。

set -u
IP="${1:-}"
shift || true
TYPE_TEST=0
for a in "$@"; do
  case "$a" in
    --type) TYPE_TEST=1 ;;
  esac
done

if [ -z "$IP" ]; then
  echo "用法: bash tools/probe_api.sh <盒子IP> [--type]"
  exit 1
fi

BASE="http://$IP:8080"
TIMEOUT=3

echo "=== 目标 $BASE ==="
echo

probe() {
  local method="$1" path="$2" body="${3:-}"
  local out code
  if [ "$method" = "GET" ]; then
    out=$(curl -s -m $TIMEOUT -o /tmp/.probe_body -w '%{http_code}' "$BASE$path" 2>/dev/null)
  else
    out=$(curl -s -m $TIMEOUT -o /tmp/.probe_body -w '%{http_code}' -X "$method" \
          -H 'Content-Type: application/json' --data "$body" "$BASE$path" 2>/dev/null)
  fi
  code="$out"
  if [ -z "$code" ] || [ "$code" = "000" ]; then
    code="无响应"
  fi
  local snippet
  snippet=$(head -c 140 /tmp/.probe_body 2>/dev/null | tr -d '\r\n')
  printf '  %-6s %-18s → %-8s %s\n' "$method" "$path" "$code" "$snippet"
  rm -f /tmp/.probe_body
}

echo "--- 已知接口（基线，应当有响应） ---"
probe GET  "/"
probe GET  "/v1/"
probe POST "/v1/keyevent" '{"keycode":19,"longclick":false}'
probe POST "/v1/action"   '{"action":"setting"}'
echo

echo "--- 候选的文字接口 ---"
for p in /v1/text /v1/input /v1/ime /v1/string /v1/keys /v1/keyboard \
         /v1/send /v1/sendtext /v1/type /v1/clipboard /v1/paste /v1/commit \
         /text /input /api/text /v2/text /v1/inputText /v1/keyevent/text; do
  probe POST "$p" '{"text":"n1test","content":"n1test"}'
done
echo

echo "--- 候选的 GET 接口（有的服务会把参数放 query） ---"
for p in "/v1/text?text=n1test" "/v1/input?text=n1test" "/?text=n1test"; do
  probe GET "$p"
done
echo

echo "--- OPTIONS（看服务端声明了哪些方法） ---"
curl -s -m $TIMEOUT -i -X OPTIONS "$BASE/v1/keyevent" 2>/dev/null | head -8
echo

if [ "$TYPE_TEST" = "1" ]; then
  echo "--- keyevent 任意键码测试：发送 'a'（keycode 29） ---"
  echo "    先让盒子停在某个输入框里，然后看盒子里有没有出现字母 a"
  probe POST "/v1/keyevent" '{"keycode":29,"longclick":false}'
  echo "    再试大写 A（带 shift 的键码 29 无法表达，若服务端支持 meta 会不同）"
  probe POST "/v1/keyevent" '{"keycode":29,"longclick":false,"metaState":1}'
  echo
fi

echo "=== 判读 ==="
cat <<'EOF'
  • 基线两条接口都是 200/204 → 服务在线，可以继续判断
  • 候选文字接口里有 200 且返回成功 → 直接用它，中文也能发（最好的结果）
  • 候选全是 404 / 405 → 没有文字通道，只能走"逐字符 keyevent"
  • --type 之后盒子里出现字母 a → keyevent 接受任意键码，逐字符方案可行
  • 基线都连不上 → IP 不对 / 不在同一 WiFi / 路由器开了 AP 隔离
EOF
