#!/usr/bin/env bash
# DSH 远程网关初始化脚本（macOS/Linux 通用）
# 用途：创建专用 DSH_HOME 与 remote profile，准备 TLS 目录与启动脚本。
# 用法：
#   ./init-dsh-remote.sh [--home ~/dsh-remote-home] [--port 3080] [--host 127.0.0.1]
set -euo pipefail

DSH_HOME="${DSH_HOME:-$HOME/dsh-remote-home}"
PORT=3080
HOST=127.0.0.1

while [[ $# -gt 0 ]]; do
  case "$1" in
    --home) DSH_HOME="$2"; shift 2 ;;
    --port) PORT="$2"; shift 2 ;;
    --host) HOST="$2"; shift 2 ;;
    *) echo "unknown arg $1"; exit 2 ;;
  esac
done

echo "==> DSH_HOME = $DSH_HOME"
mkdir -p "$DSH_HOME" "$DSH_HOME/certs"

echo "==> 检查 dsh"
if ! command -v dsh >/dev/null 2>&1; then
  echo "   dsh 不在 PATH。安装：npm i -g @deepseek-ai/dsh（或用源码 checkout 的 apps/cli）"
  exit 1
fi
dsh --version || true

echo "==> 初始化 remote profile（web 模板副本）"
export DSH_HOME
if [[ ! -f "$DSH_HOME/profiles/remote/dsh.profile" ]]; then
  dsh --profile remote --from-default-profile web
else
  echo "   remote profile 已存在，跳过"
fi

echo "==> 写默认部署配置 cordis.patch.yml（loopback + 端口 $PORT）"
cat > "$DSH_HOME/profiles/remote/cordis.patch.yml" <<EOF
- id: webserver
  config:
    host: $HOST
    port: $PORT
- id: web-runtime
  config:
    printUrl: true
    openBrowser: false
EOF

echo "==> 启动脚本 $DSH_HOME/start.sh"
cat > "$DSH_HOME/start.sh" <<EOF
#!/usr/bin/env bash
export DSH_HOME="$DSH_HOME"
exec dsh --profile remote web --host $HOST --port $PORT --no-open
EOF
chmod +x "$DSH_HOME/start.sh"

echo
echo "完成。下一步："
echo "  1) 本机/SSH 模式:      $DSH_HOME/start.sh"
echo "  2) 内网 TLS 模式:      放证书到 $DSH_HOME/certs/ 后给 start.sh 加"
echo "       --tls-cert certs/fullchain.pem --tls-key certs/key.pem --trusted-host <域名>"
echo "  3) 公网反代模式:       加 --public-url https://<域名>/dsh/ --trusted-host <域名>"
echo "                         并按 docs/caddy/Caddyfile 配反代（保留 Host / 剥前缀 / 透传 Upgrade / 重写 cookie）"
echo "  启动行 URL 含 launch token（进程凭证）：只发给可信客户端，换 cookie 后不落日志。"
