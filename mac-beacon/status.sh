#!/usr/bin/env bash
set -euo pipefail
UID_NUM="$(id -u)"
LOG_PATH="${HOME}/Library/Logs/blueanchor-beacon.log"
echo "=== launchd 服务状态 ==="
launchctl print "gui/${UID_NUM}/com.blueanchor.macbeacon" 2>/dev/null | grep -E "state =|pid =|last exit code" || echo "未运行或未安装"
echo ""
echo "=== 最近 15 条广播日志 ==="
tail -n 15 "${LOG_PATH}" 2>/dev/null || echo "暂无日志"
