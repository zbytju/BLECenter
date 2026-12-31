package com.blecenter.app.shizuku;

interface IShizukuBleCenterService {
    void destroy() = 16777114;

    /** Silently toggle Wi-Fi via `cmd wifi set-wifi-enabled` / `svc wifi` (UID 2000). */
    String setWifiEnabled(boolean enabled) = 1;

    /** Self-heal stalled Wi-Fi by toggling off/on and triggering scan. */
    String reconnectWifi(String preferredSsid) = 2;

    /** Read live Wi-Fi status summary via `cmd wifi status` (works without location permission). */
    String getWifiStatusSummary() = 3;

    /** Stream-filter full `dumpsys bluetooth_manager` with dedicated BQR tail ring buffer. */
    String dumpBluetoothManager() = 4;

    /** Return targeted lines around a specific Bluetooth MAC for quick diagnostic inspection. */
    String probeBluetoothInfo(String macAddress) = 5;
}
