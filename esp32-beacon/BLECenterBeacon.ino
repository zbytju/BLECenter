/*
 * BLECenter / BlueAnchor ESP32-C3 SuperMini Beacon Firmware
 *
 * Supports TWO zero-config modes (switch via USE_IBEACON_MODE):
 *  - Mode 0 (Default): BlueAnchor Native 128-bit Service UUID + LocalName tag
 *                      -> Instantly recognized by BLECenter & BlueAnchor Android apps!
 *  - Mode 1:           Standard Apple iBeacon (UUID + Major + Minor + TxPower)
 *                      -> Recognized by BLECenter iBeacon tracker & Proximity Radar!
 *
 * Board: ESP32C3 Dev Module (Arduino ESP32 Core 3.x)
 */

#include <BLEDevice.h>
#include <BLEUtils.h>
#include <BLEAdvertising.h>
#include <BLEBeacon.h>

// ===== User Configuration =====
#define USE_IBEACON_MODE 0   // 0 = BlueAnchor Native UUID, 1 = Standard iBeacon

// Mode 0: BlueAnchor Native UUID config
static const char* BA_SERVICE_UUID = "7B8A4E10-9F2C-4D63-B5A1-3C8E0D4A9F01";
static const char* BA_BEACON_TAG   = "BA:Room01";  // <= 18 chars recommended

// Mode 1: Standard iBeacon config (customize Major/Minor per room or item)
static const char* IBEACON_UUID    = "E2C56DB5-DFFB-48D2-B060-D0F5A71096E0";
static const uint16_t IBEACON_MAJOR = 1001;
static const uint16_t IBEACON_MINOR = 1;
static const int8_t   IBEACON_TX_POWER_1M = -59;

// Advertising interval in 0.625ms units: 800 = 500ms (responsive & low power)
static const uint16_t ADV_INTERVAL_MIN = 640;  // 400ms
static const uint16_t ADV_INTERVAL_MAX = 960;  // 600ms

void setup() {
  Serial.begin(115200);
  BLEDevice::init(BA_BEACON_TAG);
  BLEDevice::setPower(ESP_PWR_LVL_P3); // Balanced indoor range (~3 dBm)

  BLEAdvertising* pAdvertising = BLEDevice::getAdvertising();
  pAdvertising->setMinInterval(ADV_INTERVAL_MIN);
  pAdvertising->setMaxInterval(ADV_INTERVAL_MAX);

#if USE_IBEACON_MODE
  BLEBeacon beacon;
  beacon.setManufacturerId(0x4C00); // Little-endian 0x004C (Apple iBeacon)
  beacon.setProximityUUID(BLEUUID(IBEACON_UUID));
  beacon.setMajor(IBEACON_MAJOR);
  beacon.setMinor(IBEACON_MINOR);
  beacon.setSignalPower(IBEACON_TX_POWER_1M);

  BLEAdvertisementData advData;
  advData.setFlags(0x04); // BR_EDR_NOT_SUPPORTED
  std::string strServiceData = "";
  strServiceData += (char)26;   // Length
  strServiceData += (char)0xFF; // Manufacturer Specific Data
  strServiceData += beacon.getData();
  advData.addData(strServiceData);

  pAdvertising->setAdvertisementData(advData);
  pAdvertising->setAdvertisementType(ADV_TYPE_NONCONN_IND);
  Serial.println("[BLECenter] Started Standard iBeacon mode");
#else
  BLEAdvertisementData advData;
  advData.setFlags(0x06);
  advData.setCompleteServices(BLEUUID(BA_SERVICE_UUID));

  BLEAdvertisementData scanResp;
  scanResp.setName(BA_BEACON_TAG);

  pAdvertising->setAdvertisementData(advData);
  pAdvertising->setScanResponseData(scanResp);
  pAdvertising->setAdvertisementType(ADV_TYPE_SCAN_IND);
  Serial.printf("[BLECenter] Started BlueAnchor UUID mode: %s\n", BA_BEACON_TAG);
#endif

  pAdvertising->start();
}

void loop() {
  delay(60000);
}
