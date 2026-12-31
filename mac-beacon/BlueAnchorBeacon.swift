import Foundation
import CoreBluetooth

/// BLECenter / BlueAnchor compatible macOS BLE Beacon Daemon
/// Broadcasts fixed 128-bit Service UUID + short beacon tag over CoreBluetooth peripheral mode.
final class BlueAnchorBeacon: NSObject, CBPeripheralManagerDelegate {
    private let serviceUUID: CBUUID
    private let beaconTag: String
    private var peripheralManager: CBPeripheralManager!
    private var serviceAdded = false
    private var watchdogTimer: Timer?

    init(uuidString: String, beaconTag: String) {
        self.serviceUUID = CBUUID(string: uuidString)
        self.beaconTag = BlueAnchorBeacon.trimUtf8(beaconTag, maxBytes: 20)
        super.init()
        self.peripheralManager = CBPeripheralManager(delegate: self, queue: nil, options: [
            CBPeripheralManagerOptionShowPowerAlertKey: false
        ])
    }

    func startWatchdog() {
        watchdogTimer = Timer.scheduledTimer(withTimeInterval: 30.0, repeats: true) { [weak self] _ in
            guard let self = self else { return }
            if self.peripheralManager.state == .poweredOn && !self.peripheralManager.isAdvertising {
                self.log("Watchdog: restarting advertising...")
                self.startAdvertising()
            }
        }
    }

    func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        switch peripheral.state {
        case .poweredOn:
            log("Bluetooth poweredOn — starting beacon '\(beaconTag)' UUID=\(serviceUUID.uuidString)")
            if !serviceAdded {
                peripheral.add(CBMutableService(type: serviceUUID, primary: true))
                serviceAdded = true
            }
            startAdvertising()
        case .poweredOff:
            log("Bluetooth poweredOff — waiting")
        case .unauthorized:
            log("ERROR: Bluetooth permission unauthorized in System Settings -> Privacy & Security -> Bluetooth.")
        case .unsupported:
            log("ERROR: BLE peripheral mode unsupported.")
        case .resetting:
            log("Bluetooth resetting")
        case .unknown:
            log("Bluetooth state unknown")
        @unknown default:
            log("Bluetooth state changed: \(peripheral.state.rawValue)")
        }
    }

    func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        if let error = error {
            log("ERROR starting advertising: \(error.localizedDescription)")
        } else {
            log("Advertising active: UUID=\(serviceUUID.uuidString), LocalName='\(beaconTag)'")
        }
    }

    private func startAdvertising() {
        if peripheralManager.isAdvertising { peripheralManager.stopAdvertising() }
        peripheralManager.startAdvertising([
            CBAdvertisementDataServiceUUIDsKey: [serviceUUID],
            CBAdvertisementDataLocalNameKey: beaconTag
        ])
    }

    private func log(_ msg: String) {
        let line = "[\(ISO8601DateFormatter().string(from: Date()))] [BLECenterBeacon] \(msg)\n"
        if let data = line.data(using: .utf8) { FileHandle.standardOutput.write(data) }
    }

    private static func trimUtf8(_ text: String, maxBytes: Int) -> String {
        var result = ""
        var count = 0
        for ch in text {
            let len = String(ch).utf8.count
            if count + len > maxBytes { break }
            result.append(ch)
            count += len
        }
        return result.isEmpty ? "BA:Desktop" : result
    }
}

let args = CommandLine.arguments
var beaconName = "BA:Desktop"
var serviceUuid = "7B8A4E10-9F2C-4D63-B5A1-3C8E0D4A9F01"
var idx = 1
while idx < args.count {
    switch args[idx] {
    case "--name": if idx + 1 < args.count { beaconName = args[idx + 1]; idx += 1 }
    case "--uuid": if idx + 1 < args.count { serviceUuid = args[idx + 1]; idx += 1 }
    default: break
    }
    idx += 1
}

let beacon = BlueAnchorBeacon(uuidString: serviceUuid, beaconTag: beaconName)
beacon.startWatchdog()
RunLoop.main.run()
