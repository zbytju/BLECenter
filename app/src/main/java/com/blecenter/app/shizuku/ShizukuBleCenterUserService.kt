package com.blecenter.app.shizuku

import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Single privileged UID-2000 Shizuku UserService serving ALL BLECenter subsystems:
 * 1) Silent Wi-Fi toggle / reconnect / SSID inspection (`cmd wifi` / `svc wifi`)
 * 2) Streaming filtered `dumpsys bluetooth_manager` with dedicated 80-entry BQR tail buffer
 */
@Keep
class ShizukuBleCenterUserService : IShizukuBleCenterService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun setWifiEnabled(enabled: Boolean): String {
        val primaryArg = if (enabled) "enabled" else "disabled"
        val primary = execCommand(listOf("cmd", "wifi", "set-wifi-enabled", primaryArg), timeoutSec = 5)
        if (primary.exitCode == 0 && !primary.output.contains("Exception", ignoreCase = true)) {
            return "OK:cmd wifi set-wifi-enabled $primaryArg | ${primary.output}"
        }
        val fallbackArg = if (enabled) "enable" else "disable"
        val fallback = execCommand(listOf("svc", "wifi", fallbackArg), timeoutSec = 5)
        if (fallback.exitCode == 0) {
            return "OK:svc wifi $fallbackArg | ${fallback.output}"
        }
        return "ERR:primary(${primary.exitCode}:${primary.output}) fallback(${fallback.exitCode}:${fallback.output})"
    }

    override fun reconnectWifi(preferredSsid: String): String {
        val offResult = setWifiEnabled(false)
        if (!offResult.startsWith("OK:")) {
            return "ERR:self-heal-off:$offResult"
        }
        runCatching { Thread.sleep(1600L) }
        val onResult = setWifiEnabled(true)
        if (!onResult.startsWith("OK:")) {
            return "ERR:self-heal-on:$onResult"
        }
        runCatching {
            Thread.sleep(600L)
            execCommand(listOf("cmd", "wifi", "start-scan"), timeoutSec = 4)
        }
        val hint = if (preferredSsid.isNotBlank()) " (target=$preferredSsid)" else ""
        return "OK:wifi-cycled$hint"
    }

    override fun getWifiStatusSummary(): String {
        val res = execCommand(listOf("cmd", "wifi", "status"), timeoutSec = 4)
        return if (res.exitCode == 0) {
            res.output.take(1200)
        } else {
            "ERR:${res.exitCode}:${res.output}"
        }
    }

    override fun dumpBluetoothManager(): String {
        return streamFilteredBluetoothDump()
    }

    override fun probeBluetoothInfo(macAddress: String): String {
        val dump = dumpBluetoothManager()
        if (dump.isBlank()) return ""
        val normalized = macAddress.trim().uppercase()
        val tail = normalized.takeLast(5)
        val lines = dump.lines()
        val out = StringBuilder()
        for (i in lines.indices) {
            val line = lines[i]
            val upper = line.uppercase()
            val relevant = (normalized.isNotBlank() && upper.contains(normalized)) ||
                (tail.length == 5 && upper.contains(tail)) ||
                (upper.contains("GATT") && upper.contains("CONNECTED")) ||
                upper.contains("RSSI")
            if (relevant) {
                val start = (i - 1).coerceAtLeast(0)
                val end = (i + 2).coerceAtMost(lines.lastIndex)
                for (j in start..end) {
                    out.append(lines[j]).append('\n')
                }
                if (out.length > 16_000) break
            }
        }
        return out.toString()
    }

    private fun streamFilteredBluetoothDump(): String {
        return runCatching {
            val process = ProcessBuilder("dumpsys", "bluetooth_manager")
                .redirectErrorStream(true)
                .start()
            val mainBuf = StringBuilder(32_768)
            val bqrRing = ArrayDeque<String>(80)
            var trail = 0
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val upper = line.uppercase()
                    val isBqr = upper.contains("APPROACH LSTO") ||
                        upper.contains("CHOPPY") ||
                        upper.contains("REMOTEDEVADDR:")
                    if (isBqr) {
                        if (bqrRing.size >= 80) bqrRing.removeFirst()
                        bqrRing.addLast(line)
                    } else if (mainBuf.length < MAX_MAIN_CHARS) {
                        val interesting = upper.contains("ACL BR/EDR") ||
                            upper.contains("RSSI") ||
                            upper.contains("GATT") ||
                            upper.contains("STATE_CONNECTED") ||
                            upper.contains("CONNECTED=TRUE") ||
                            upper.contains("ACL_CONNECTED") ||
                            upper.contains("HID_CONN_STATE_CONNECTED") ||
                            upper.contains("POWER MODE CHANGE") ||
                            upper.contains("XX:XX:XX:XX:") ||
                            MAC_REGEX.containsMatchIn(line)
                        if (interesting) {
                            mainBuf.append(line).append('\n')
                            trail = 3
                        } else if (trail > 0) {
                            mainBuf.append(line).append('\n')
                            trail--
                        }
                    }
                    line = reader.readLine()
                }
            }
            process.waitFor(4, TimeUnit.SECONDS)
            process.destroy()
            if (bqrRing.isNotEmpty()) {
                mainBuf.append("\n--- BQR TAIL ---\n")
                bqrRing.forEach { mainBuf.append(it).append('\n') }
            }
            mainBuf.toString()
        }.getOrDefault("")
    }

    private data class ExecResult(val exitCode: Int, val output: String)

    private fun execCommand(command: List<String>, timeoutSec: Long): ExecResult {
        return runCatching {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val out = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (out.length < 4000) {
                        if (out.isNotEmpty()) out.append('\n')
                        out.append(line)
                    }
                    line = reader.readLine()
                }
            }
            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                ExecResult(-2, "timeout")
            } else {
                ExecResult(process.exitValue(), out.toString().trim())
            }
        }.getOrElse { err ->
            ExecResult(-1, err.message ?: "exec_error")
        }
    }

    companion object {
        private const val MAX_MAIN_CHARS = 140_000
        private val MAC_REGEX = Regex("\\b[0-9A-F]{2}(?::[0-9A-F]{2}){5}\\b", RegexOption.IGNORE_CASE)
    }
}
