#!/usr/bin/env bash
set -euo pipefail

BEACON_NAME="${1:-BA:Desktop}"
SERVICE_UUID="7B8A4E10-9F2C-4D63-B5A1-3C8E0D4A9F01"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_SUPPORT_DIR="${HOME}/Library/Application Support/BlueAnchorBeacon"
APP_BUNDLE="${APP_SUPPORT_DIR}/BlueAnchorBeacon.app"
BIN_PATH="${APP_BUNDLE}/Contents/MacOS/BlueAnchorBeacon"
PLIST_PATH="${HOME}/Library/LaunchAgents/com.blueanchor.macbeacon.plist"
LOG_PATH="${HOME}/Library/Logs/blueanchor-beacon.log"
UID_NUM="$(id -u)"

echo "============================================================"
echo "  BLE中心 (BLECenter) · macOS BLE 空间信标一键安装"
echo "============================================================"
echo "  信标名称: ${BEACON_NAME}"
echo "  Service UUID: ${SERVICE_UUID}（与蓝锚原生协议兼容）"

if ! command -v swiftc >/dev/null 2>&1; then
  echo "❌ 未检测到 swiftc，请先运行: xcode-select --install"
  exit 1
fi

mkdir -p "${APP_BUNDLE}/Contents/MacOS" "${HOME}/Library/LaunchAgents" "${HOME}/Library/Logs"
swiftc -O -framework CoreBluetooth -framework Foundation "${SCRIPT_DIR}/BlueAnchorBeacon.swift" -o "${BIN_PATH}"

cat > "${APP_BUNDLE}/Contents/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key><string>zh_CN</string>
    <key>CFBundleExecutable</key><string>BlueAnchorBeacon</string>
    <key>CFBundleIdentifier</key><string>com.blueanchor.macbeacon</string>
    <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
    <key>CFBundleName</key><string>BlueAnchorBeacon</string>
    <key>CFBundlePackageType</key><string>APPL</string>
    <key>CFBundleShortVersionString</key><string>1.0.0</string>
    <key>CFBundleVersion</key><string>1</string>
    <key>LSBackgroundOnly</key><true/>
    <key>LSUIElement</key><true/>
    <key>NSBluetoothAlwaysUsageDescription</key>
    <string>用于向「BLE中心」Android 客户端持续广播低功耗固定 BLE 空间信标。</string>
</dict>
</plist>
EOF

codesign --force --deep --sign - "${APP_BUNDLE}" >/dev/null 2>&1 || true

cat > "${PLIST_PATH}" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key><string>com.blueanchor.macbeacon</string>
    <key>ProgramArguments</key>
    <array>
        <string>${BIN_PATH}</string>
        <string>--name</string><string>${BEACON_NAME}</string>
        <string>--uuid</string><string>${SERVICE_UUID}</string>
    </array>
    <key>RunAtLoad</key><true/>
    <key>KeepAlive</key><true/>
    <key>StandardOutPath</key><string>${LOG_PATH}</string>
    <key>StandardErrorPath</key><string>${LOG_PATH}</string>
</dict>
</plist>
EOF

launchctl bootout "gui/${UID_NUM}/com.blueanchor.macbeacon" 2>/dev/null || true
launchctl bootstrap "gui/${UID_NUM}" "${PLIST_PATH}"
launchctl kickstart -k "gui/${UID_NUM}/com.blueanchor.macbeacon" 2>/dev/null || true
sleep 1
echo "✅ 安装完成！最近日志："
tail -n 8 "${LOG_PATH}" 2>/dev/null || true
