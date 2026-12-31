# ESP32-C3 SuperMini 固定空间信标固件

将一块约 ¥10 的 **ESP32-C3 SuperMini**（自带 Type-C 口，免焊接）刷入本固件后，插在任意闲置 5V USB 充电头、路由器 USB 口或车载 USB 口上，即可永久免换电池作为「BLE中心」的空间锚点（房间、工位、车内等）。

## 快速刷入步骤（Arduino IDE）
1. 安装 Arduino IDE 2.x，并在 Boards Manager 安装 **esp32 by Espressif Systems（3.x）**。
2. 开发板选择 **`ESP32C3 Dev Module`**，开启 **`USB CDC On Boot: Enabled`**。
3. 打开 [BLECenterBeacon.ino](./BLECenterBeacon.ino)，按需修改：
   - `USE_IBEACON_MODE = 0`（默认）：广播蓝锚原生 128-bit UUID，修改 `BA_BEACON_TAG`（如 `"BA:Office"` / `"BA:Car"`），「BLE中心 → 空间 → 添加锚点 → 扫描附近信标」秒认。
   - `USE_IBEACON_MODE = 1`：广播标准 Apple iBeacon，修改 `IBEACON_MAJOR` / `IBEACON_MINOR` 区分多个节点。
4. 用 Type-C 数据线连接电脑，点击 **Upload** 刷入即可。
