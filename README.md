# BLE中心（BLECenter）— Android 统一蓝牙近场防丢与空间锚点中枢

> **纯离线零网络权限 · 单进程 · 单 Shizuku 特权子进程 · 统一硬件过滤 BLE 扫描调度**

**BLE中心（`com.blecenter.app`）** 将手机蓝牙防丢、耳机盒双轨守护、空间锚点无感控网、通用 iBeacon/Eddystone 随身物品防丢、空间×随身跨模块联动（安全空间豁免与离场自动点名）以及近场寻物雷达六大能力深度融合进一个精简高效的 Android 中枢应用中。

- **包名**：`com.blecenter.app`
- **当前版本**：`v1.0.1`（`versionCode = 10001` · `minSdk = 29` · `targetSdk = 35`）
- **技术栈**：Kotlin · Jetpack Compose (Material 3) · Coroutines · DataStore Preferences · WorkManager · Shizuku API (`13.1.5`) · AIDL

---

## 六大核心能力

### 1. 手机防丢（四通道蓝牙监控 + 锁屏全功率护喇叭警报）
- **四通道协同**：BLE GATT 实时测距（`autoConnect = false` + 指数退避 + 探针伪断连隔离）、BLE 扫描回退与独立随身信标认领、Shizuku UID-2000 蓝牙底层通道（2s 轮询流式过滤 `dumpsys bluetooth_manager` + 芯片 `Approach LSTO` 预警）、经典蓝牙主动 SDP 心跳探活（实时 RTT + 连续超时提前预警）。
- **护扬声器四合一警报**：双频防盗警报 / 高频蜂鸣 / 雷达脉冲（含 8ms 淡入淡出包络、`-1.5 dBFS` 峰值限幅与周期散热呼吸间隙）、系统闹钟铃声、本地自定义音频、中文 TTS 语音交替播报；支持锁屏亮屏红屏页（单击 / 长按 1.5s / 滑块关闭）与穿透白天静音后自动恢复音量。
- **夜间睡眠双保险**：默认跟随系统睡眠 / 勿扰模式自动静默 + 定时夜间免打扰（默认 `23:30–07:30`）。

### 2. 耳机盒防遗落双轨守护
- **戴耳机查空盒**：仅当已选无线耳机连接时唤醒扫描，平时零耗电；内置「轨道一 · 原生充电盒两步差分 BLE 探针（10s 近场 / 10s 远场自动剔除耳机本体干扰）」与「轨道二 · 外置微型 BLE 信标」，默认通过蓝牙耳机内 TTS 语音闪避播报，不外放不社死。
- **合盖整盒防丢**：耳机未佩戴时也能守护整盒，内置「先见到在身、离开再报」防误报状态机，并支持可选硬件显著运动门控与安全空间自动豁免。

### 3. 空间锚点与无感控网
- 每个空间锚点（房间、工位、车内等）可自由勾选 3 项独立能力标签：**「自动控 Wi-Fi」**、**「安全空间」**、**「离场自动点名」**。
- 支持 **标准 iBeacon**、**Eddystone（UID + TLM 电量/温度）**、**蓝锚原生固定 UUID（无缝兼容 `mac-beacon/` 与 `esp32-beacon/`）**、**通用固定 MAC BLE**、**已配对主动 SDP 探测** 与 **连接态监听**。
- 完整内置边缘触发 Wi-Fi 静默开关（Shizuku `cmd wifi` / `svc wifi`）、极速/均衡/保守三档预设、关前二次重扫、RSSI 回滞、方向性手动冷静期、通话结束自动补关与在场 Wi-Fi 假死自愈。

### 4. 通用随身物品防丢（iBeacon / Eddystone / BLE 信标池）
- 为钥匙、背包、工牌、钱包、相机等物品一键扫码绑定信标，支持 Eddystone-TLM 纽扣电池电量（% 与 mV）读取。
- 常态采用「先见到在身、离开再报」防误报模型，纯离线记录「最后见到时间与所在空间锚点」（无需 GPS）。
- **智能自适应提醒 + 单物品覆写**：默认戴耳机时走耳机内 TTS 语音播报、不戴耳机时走手机高优通知 + 轻响强震；贵重物品可单独升格为全功率锁屏外放警报，普通物品可降格为仅通知震动。

### 5. 空间 × 随身跨模块联动
- **安全空间分级豁免**：身处「安全空间」锚点内时，自动豁免随身物品与合盖耳机盒防丢误报；「手表防丢手机」与「戴耳机查空盒」默认保持独立守护，也可在「警报」页一键勾选安全空间豁免。
- **离场自动点名（Departure Roll-Call）**：离开带有「离场点名」标签的空间锚点瞬间，自动升档高频扫描复核 5 秒，核对全部勾选「出门必带」的物品，缺少即刻精准播报缺失清单。

### 6. 近场寻物雷达
- 点击任意物品或空间锚点即可打开沉浸式冷热寻物雷达：实时 RSSI 折线波形、室内对数路径损耗距离估算、1m 参考 `TxPower` 校准滑块、Eddystone-TLM 电池状态、上次所在空间记忆，以及「越近越急促」的雷达震动与蜂鸣反馈。

---

## 发射端配套模板

- **macOS 空间信标守护**：见 [mac-beacon/](./mac-beacon/)（兼容蓝锚 UUID `7B8A4E10-9F2C-4D63-B5A1-3C8E0D4A9F01`，`./mac-beacon/install.sh "BA:Desktop"` 一键开机常驻）。
- **ESP32-C3 SuperMini 固件**：见 [esp32-beacon/](./esp32-beacon/)（支持蓝锚 UUID 模式与标准 iBeacon 模式，插 USB 口免换电池）。

---

## 编译、测试与 ADB 一键放权

```bash
# 运行全部单元测试
./gradlew testDebugUnitTest

# 编译签名 Release APK（需先配置 keystore.properties，详见下）
./gradlew assembleRelease

# 连接手机一键安装并完成 8 层保活与 Shizuku 满血放权
chmod +x scripts/install_and_grant_adb.sh
./scripts/install_and_grant_adb.sh
```

`keystore.properties` 示例（已加入 `.gitignore`，权限保持 `0600`，`storeFile` 使用相对路径）：
```properties
storeFile=../blecenter-release.keystore
storePassword=your_password
keyAlias=blecenter
keyPassword=your_password
```

## 开源协议

本项目基于 [MIT License](./LICENSE) 开源。
