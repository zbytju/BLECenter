#!/usr/bin/env bash
set -euo pipefail
UID_NUM="$(id -u)"
launchctl bootout "gui/${UID_NUM}/com.blueanchor.macbeacon" 2>/dev/null || true
rm -f "${HOME}/Library/LaunchAgents/com.blueanchor.macbeacon.plist"
rm -rf "${HOME}/Library/Application Support/BlueAnchorBeacon"
echo "✅ 已完全卸载 macOS BLE 空间信标守护。"
