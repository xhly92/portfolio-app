#!/usr/bin/env bash
# ============================================================================
# 真机联调：把本机后端（默认 http://127.0.0.1:8000）通过 SSH 反向隧道
# 暴露成一个公网 HTTPS 地址，手机用 4G/5G 或任意 Wi-Fi 都能访问，不依赖
# 电脑所在的局域网，也不需要手机和电脑在同一个 Wi-Fi。
#
# 用法（在本目录 `backend/` 下执行，Linux / macOS / WSL）：
#   scripts/public_tunnel.sh start     启动隧道（若没起）并打印公网地址
#   scripts/public_tunnel.sh status    查看隧道状态与当前地址
#   scripts/public_tunnel.sh stop      停止隧道
#
# 说明：
#   - 免费版 localhost.run 分配的域名可能周期性变化，连接断开后重新 start 即可拿到新地址。
#   - 后端必须先在本机跑起来（uvicorn app.main:app --host 127.0.0.1 --port 8000），
#     并要求请求带 API_TOKEN；公网地址 = https://<随机>.app.lhr.life。
#   - 也可以换 cloudflared：`cloudflared tunnel --url http://127.0.0.1:8000 --no-autoupdate`
#     （部分网络下 Cloudflare 快速隧道会 502，此时用本脚本的 SSH 隧道）。
# ============================================================================
set -u

LOG="${PFAPP_TUNNEL_LOG:-/tmp/pfapp_tunnel.log}"
LOCAL_PORT="${PFAPP_PORT:-8000}"
PATTERN='ssh .*localhost\.run'

url_from_log() {
  # 去掉终端颜色序列后再匹配 https 地址
  sed -e 's/\x1b\[[0-9;]*m//g' "$LOG" 2>/dev/null | grep -Eo 'https://[a-zA-Z0-9.-]+\.lhr\.life' | grep -v 'admin' | tail -1
}

is_running() {
  pgrep -f "$PATTERN" >/dev/null 2>&1
}

case "${1:-start}" in
  start)
    if ! is_running; then
      : > "$LOG"
      setsid nohup ssh -T \
        -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null \
        -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ConnectTimeout=10 \
        -R "80:localhost:${LOCAL_PORT}" nokey@localhost.run > "$LOG" 2>&1 < /dev/null &
      for _ in $(seq 1 30); do
        sleep 1
        URL="$(url_from_log)"
        [ -n "$URL" ] && break
      done
    fi
    URL="$(url_from_log)"
    if [ -z "$URL" ]; then
      echo "隧道启动失败或尚未拿到地址，日志：$LOG" >&2
      tail -5 "$LOG" >&2
      exit 1
    fi
    echo "公网地址：$URL"
    echo "（本机后端：http://127.0.0.1:${LOCAL_PORT}）"
    ;;
  status)
    if is_running; then
      echo "隧道运行中，地址：$(url_from_log)"
    else
      echo "隧道未运行"
    fi
    ;;
  stop)
    for p in $(pgrep -f "$PATTERN"); do kill "$p" 2>/dev/null || true; done
    echo "隧道已停止"
    ;;
  *)
    echo "用法：$0 {start|status|stop}" >&2
    exit 2
    ;;
esac