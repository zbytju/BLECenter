#!/usr/bin/env bash
set -euo pipefail

PKG="com.blecenter.app"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
APK_PATH="${1:-}"
if [ -z "${APK_PATH}" ]; then
  APK_PATH="$(ls -t "${PROJECT_DIR}/app/build/outputs/apk/release/"BLECenter-v*-release.apk 2>/dev/null | head -n 1 || true)"
fi
if [ -z "${APK_PATH}" ] || [ ! -f "${APK_PATH}" ]; then
  APK_PATH="$(ls -t "${PROJECT_DIR}/app/build/outputs/apk/debug/"BLECenter-v*-debug.apk 2>/dev/null | head -n 1 || true)"
fi

echo "============================================================"
echo "  BLE中心 (BLECenter) · Android 一键安装与满血 ADB 放权"
echo "============================================================"

if ! command -v adb >/dev/null 2>&1; then
  echo "❌ 未检测到 adb，请确认 Android Platform-Tools 已加入 PATH。"
  exit 1
fi

echo "1. 检查已连接的 ADB 设备..."
DEVICES=$(adb devices | awk 'NR>1 && $2=="device"{print $1}')
if [ -z "${DEVICES}" ]; then
  echo "❌ 未检测到已授权的 Android 设备，请开启 USB 调试后重试。"
  exit 1
fi
echo "✅ 检测到设备: ${DEVICES}"

if [ -f "${APK_PATH}" ]; then
  echo "2. 安装 APK: ${APK_PATH}"
  adb install -r -g "${APK_PATH}" || adb install -r "${APK_PATH}"
else
  echo "⚠️ 未找到 APK 文件，跳过安装，直接为已安装的 ${PKG} 执行满血放权..."
fi

echo "3. 授予全部运行期权限与特权标记..."
for PERM in \
  android.permission.BLUETOOTH_CONNECT \
  android.permission.BLUETOOTH_SCAN \
  android.permission.POST_NOTIFICATIONS \
  android.permission.ACCESS_FINE_LOCATION \
  android.permission.ACCESS_COARSE_LOCATION \
  android.permission.READ_PHONE_STATE \
  android.permission.CAMERA \
  android.permission.WRITE_SECURE_SETTINGS
do
  adb shell pm grant "${PKG}" "${PERM}" 2>/dev/null && echo "   ✔ pm grant ${PERM}" || echo "   - 跳过/已授予 ${PERM}"
done

echo "4. 放行电池优化 Doze 白名单与 Standby Bucket..."
adb shell dumpsys deviceidle whitelist "+${PKG}" || true
adb shell am set-standby-bucket "${PKG}" active 2>/dev/null || true
adb shell am set-standby-bucket "${PKG}" exempted 2>/dev/null || true

echo "5. 放行全部后台、锁屏全屏弹窗与悬浮窗 AppOps..."
for OP in \
  RUN_IN_BACKGROUND \
  RUN_ANY_IN_BACKGROUND \
  START_FOREGROUND \
  SYSTEM_ALERT_WINDOW \
  USE_FULL_SCREEN_INTENT \
  SCHEDULE_EXACT_ALARM \
  WAKE_LOCK \
  VIBRATE \
  PLAY_AUDIO \
  TAKE_AUDIO_FOCUS
do
  adb shell cmd appops set "${PKG}" "${OP}" allow 2>/dev/null && echo "   ✔ appops ${OP} allow" || true
done

echo "6. 授予勿扰穿透权限 & 绑定系统通知监听守护（Layer 3）..."
adb shell cmd notification allow_dnd "${PKG}" 2>/dev/null && echo "   ✔ 勿扰穿透已开启" || true
adb shell cmd notification allow_listener "${PKG}/com.blecenter.app.service.CenterNotificationListenerService" 2>/dev/null \
  && echo "   ✔ 系统通知监听保活已绑定" || true

echo "7. 绑定零隐私无障碍防杀锚点（Layer 4，安全追加不覆盖现有服务）..."
ACC_SERVICE="${PKG}/com.blecenter.app.service.CenterAccessibilityService"
CURRENT_ACC=$(adb shell settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r')
if [ -z "${CURRENT_ACC}" ] || [ "${CURRENT_ACC}" = "null" ]; then
  NEW_ACC="${ACC_SERVICE}"
elif [[ ":${CURRENT_ACC}:" == *":${ACC_SERVICE}:"* ]]; then
  NEW_ACC="${CURRENT_ACC}"
else
  NEW_ACC="${CURRENT_ACC}:${ACC_SERVICE}"
fi
adb shell settings put secure enabled_accessibility_services "${NEW_ACC}" 2>/dev/null || true
adb shell settings put secure accessibility_enabled 1 2>/dev/null || true
echo "   ✔ 零隐私无障碍防杀锚点已写入"

echo "8. 自动激活 Shizuku 服务（支持静默开关 Wi-Fi + 蓝牙栈底层 BQR）..."
SHIZUKU_PKG="moe.shizuku.privileged.api"
if SHIZUKU_APK=$(adb shell pm path "${SHIZUKU_PKG}" 2>/dev/null | head -n 1 | tr -d '\r' | sed 's/^package://') && [ -n "${SHIZUKU_APK}" ]; then
  SHIZUKU_DIR=$(dirname "${SHIZUKU_APK}")
  adb shell dumpsys deviceidle whitelist "+${SHIZUKU_PKG}" >/dev/null 2>&1 || true
  adb shell cmd appops set "${SHIZUKU_PKG}" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true
  if adb shell "${SHIZUKU_DIR}/lib/arm64/libshizuku.so" 2>/dev/null; then
    echo "   ✔ Shizuku 服务已通过 libshizuku.so 激活"
  elif adb shell sh /sdcard/Android/data/${SHIZUKU_PKG}/start.sh 2>/dev/null; then
    echo "   ✔ Shizuku 服务已通过 start.sh 激活"
  else
    echo "   - 请打开一次 Shizuku App 后再重试激活"
  fi
else
  echo "   ⚠️ 未检测到 Shizuku，安装 Shizuku 后重跑本脚本即可一键激活"
fi

echo "9. 重启 BLE中心 并拉起统一守护服务..."
adb shell am force-stop "${PKG}" >/dev/null 2>&1 || true
sleep 1
adb shell am start -n "${PKG}/.MainActivity" >/dev/null 2>&1 || true

echo ""
echo "============================================================"
echo "🎉 ADB 满血放权全部完成！请在手机完成最后 3 步："
echo "  1) 在「系统」页点【授权/重连 Shizuku】并选择始终允许"
echo "  2) 点【应用启动管理】→ 关闭自动管理 → 全开：自启动 / 关联启动 / 后台活动"
echo "  3) 多任务界面下拉「BLE中心」卡片加锁，即可开始配置手机防丢、空间锚点与随身物品！"
echo "============================================================"
