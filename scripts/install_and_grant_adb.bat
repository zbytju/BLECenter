@echo off
chcp 65001 >nul
setlocal enabledelayedexpansion
set PKG=com.blecenter.app
set APK_PATH=%~1
if "%APK_PATH%"=="" set APK_PATH=%~dp0..\app\build\outputs\apk\release\BLECenter-v1.0.1-release.apk

echo ============================================================
echo   BLE中心 (BLECenter) · Windows 一键安装与满血 ADB 放权
echo ============================================================

where adb >nul 2>nul
if errorlevel 1 (
  echo [ERROR] 未检测到 adb，请确认 Android Platform-Tools 已加入 PATH。
  pause
  exit /b 1
)

if exist "%APK_PATH%" (
  echo 1. 安装 APK: %APK_PATH%
  adb install -r -g "%APK_PATH%" || adb install -r "%APK_PATH%"
) else (
  echo [WARN] 未找到 APK，直接对已安装应用执行放权...
)

echo 2. 授予运行期权限与特权...
for %%P in (
  android.permission.BLUETOOTH_CONNECT
  android.permission.BLUETOOTH_SCAN
  android.permission.POST_NOTIFICATIONS
  android.permission.ACCESS_FINE_LOCATION
  android.permission.ACCESS_COARSE_LOCATION
  android.permission.READ_PHONE_STATE
  android.permission.CAMERA
  android.permission.WRITE_SECURE_SETTINGS
) do (
  adb shell pm grant %PKG% %%P 2>nul
)

echo 3. 放行电池优化 Doze 白名单与 AppOps...
adb shell dumpsys deviceidle whitelist +%PKG%
adb shell am set-standby-bucket %PKG% active 2>nul
adb shell am set-standby-bucket %PKG% exempted 2>nul
for %%O in (
  RUN_IN_BACKGROUND
  RUN_ANY_IN_BACKGROUND
  START_FOREGROUND
  SYSTEM_ALERT_WINDOW
  USE_FULL_SCREEN_INTENT
  SCHEDULE_EXACT_ALARM
  WAKE_LOCK
  VIBRATE
  PLAY_AUDIO
  TAKE_AUDIO_FOCUS
) do (
  adb shell cmd appops set %PKG% %%O allow 2>nul
)

echo 4. 绑定勿扰穿透与系统通知监听保活...
adb shell cmd notification allow_dnd %PKG% 2>nul
adb shell cmd notification allow_listener %PKG%/com.blecenter.app.service.CenterNotificationListenerService 2>nul

echo 5. 重启 BLE中心...
adb shell am force-stop %PKG%
timeout /t 1 >nul
adb shell am start -n %PKG%/.MainActivity

echo.
echo [DONE] 放权完成！请在手机「系统」页完成 Shizuku 授权与应用启动管理锁定。
pause
