package com.welland.a1.scale

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.util.size
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

@SuppressLint("MissingPermission") // Checked when the session starts and handled again on revocation.
class A1ScaleClient(context: Context) {
    private val appContext = context.applicationContext
    private val working = AtomicBoolean(false)

    suspend fun measure(
        profile: ScaleProfile,
        onProgress: (ScaleProgress) -> Unit,
        chooseDevice: suspend (List<ScaleDevice>) -> ScaleDevice,
    ): ScaleReading {
        if (!working.compareAndSet(false, true)) throw ScaleException("已有测量正在进行。")
        try {
            if (profile.age !in 1..120 || profile.heightCm !in 30..250) {
                throw ScaleException("请先检查个人资料中的年龄和身高。")
            }
            val adapter = checkedAdapter()
            onProgress(ScaleProgress(ScaleStage.SCANNING))
            val candidates = scan(adapter)
            val selected = if (candidates.size == 1) candidates.first().summary else {
                chooseDevice(candidates.map { it.summary })
            }
            val device = candidates.firstOrNull { it.summary.address == selected.address }?.device
                ?: throw ScaleException("体脂秤已不在扫描列表中，请重新扫描。")
            onProgress(ScaleProgress(ScaleStage.CONNECTING))
            return read(device, profile, onProgress)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            throw ScaleException(permissionMessage())
        } catch (error: IllegalStateException) {
            if (!hasPermissions()) throw ScaleException(permissionMessage())
            val enabled = appContext.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled
            if (enabled != true) throw ScaleException("手机蓝牙已关闭，请开启后重试。")
            throw error
        } finally {
            working.set(false)
        }
    }

    private fun checkedAdapter(): BluetoothAdapter {
        if (!hasPermissions()) throw ScaleException(permissionMessage())
        val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw ScaleException("这台手机不支持蓝牙。")
        if (!appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            throw ScaleException("这台手机不支持低功耗蓝牙。")
        }
        if (!adapter.isEnabled) throw ScaleException("请先开启手机蓝牙。")
        if (appContext.getSystemService(LocationManager::class.java)?.isLocationEnabled == false) {
            throw ScaleException("请开启手机的定位服务，以便系统提供体脂秤的完整蓝牙广播。")
        }
        return adapter
    }

    private fun hasPermissions(): Boolean {
        fun permitted(permission: String) = appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val fineLocation = permitted(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return fineLocation
        return fineLocation && permitted(Manifest.permission.BLUETOOTH_SCAN) && permitted(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun permissionMessage() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        "请允许附近设备和精确位置权限后再扫描。系统需要这些权限才能提供体脂秤的完整蓝牙广播。"
    } else {
        "请允许定位权限后再扫描，当前 Android 版本需要它来发现蓝牙设备。"
    }

    private data class Candidate(val summary: ScaleDevice, val device: BluetoothDevice)

    private sealed interface ScanEvent {
        data class Found(val device: Candidate) : ScanEvent
        data class Failed(val code: Int) : ScanEvent
    }

    private suspend fun scan(adapter: BluetoothAdapter): List<Candidate> {
        val scanner = adapter.bluetoothLeScanner ?: throw ScaleException("手机蓝牙暂时无法扫描，请重试。")
        val events = Channel<ScanEvent>(Channel.UNLIMITED)
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = receive(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::receive)

            override fun onScanFailed(errorCode: Int) {
                events.trySend(ScanEvent.Failed(errorCode))
            }

            private fun receive(result: ScanResult) {
                try {
                    candidate(result)?.let { events.trySend(ScanEvent.Found(it)) }
                } catch (_: SecurityException) {
                    events.trySend(ScanEvent.Failed(SCAN_PERMISSION_REVOKED))
                }
            }
        }

        suspend fun receiveCandidate(): Candidate = when (val event = events.receive()) {
            is ScanEvent.Found -> event.device
            is ScanEvent.Failed -> throw ScaleException(if (event.code == SCAN_PERMISSION_REVOKED) {
                permissionMessage()
            } else {
                "蓝牙扫描失败（${event.code}），请稍候重试。"
            })
        }

        try {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            // Relevant identification fields may arrive outside the advertisement that lists FFB0.
            scanner.startScan(null, settings, callback)
            val first = withTimeoutOrNull(SCAN_TIMEOUT_MS) { receiveCandidate() }
                ?: throw ScaleException("未找到沃莱 A1。请轻踩唤醒体脂秤并靠近手机，关闭可能已连接这台秤的应用后重试。")
            val candidates = linkedMapOf(first.summary.address to first)
            withTimeoutOrNull(SCAN_SECOND_DEVICE_MS) {
                while (true) {
                    val candidate = receiveCandidate()
                    candidates[candidate.summary.address] = candidate
                }
            }
            return candidates.values.sortedByDescending { it.summary.rssi }
        } finally {
            runCatching { scanner.stopScan(callback) }
            events.close()
        }
    }

    private fun candidate(result: ScanResult): Candidate? {
        if (!result.isConnectable) return null
        val record = result.scanRecord ?: return null
        val name = record.deviceName ?: result.device.name ?: return null
        if (!name.startsWith(ScaleProtocol.DEVICE_NAME_PREFIX, ignoreCase = true)) return null

        val manufacturerData = record.manufacturerSpecificData
        val manufacturerMatch = (0 until manufacturerData.size).any { index ->
            val companyId = manufacturerData.keyAt(index)
            companyId and 0xFF == 0xAC && ScaleProtocol.isSupportedAdvertisement(name, companyId shr 8)
        }
        if (!manufacturerMatch && record.getServiceData(A1_ADVERTISEMENT) == null) return null
        return Candidate(ScaleDevice(name, result.device.address, result.rssi), result.device)
    }

    private sealed interface GattEvent {
        data class Connection(val status: Int, val state: Int) : GattEvent
        data class Services(val status: Int) : GattEvent
        data class Subscribed(val status: Int) : GattEvent
        data class ProfileWritten(val status: Int) : GattEvent
        data class Packet(val bytes: ByteArray) : GattEvent
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private fun callbacks(events: Channel<GattEvent>): BluetoothGattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            events.trySend(GattEvent.Connection(status, newState))
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            events.trySend(GattEvent.Services(status))
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == CCCD_UUID && descriptor.characteristic.uuid == NOTIFY_UUID) {
                events.trySend(GattEvent.Subscribed(status))
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (characteristic.uuid == WRITE_UUID) events.trySend(GattEvent.ProfileWritten(status))
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == NOTIFY_UUID) events.trySend(GattEvent.Packet(value.copyOf()))
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && characteristic.uuid == NOTIFY_UUID) {
                characteristic.value?.let { events.trySend(GattEvent.Packet(it.copyOf())) }
            }
        }
    }

    @Suppress("DEPRECATION") // The four-argument connection API is also available on older phones.
    private suspend fun read(
        device: BluetoothDevice,
        profile: ScaleProfile,
        onProgress: (ScaleProgress) -> Unit,
    ): ScaleReading {
        val events = Channel<GattEvent>(Channel.UNLIMITED)
        val gatt = device.connectGatt(appContext, false, callbacks(events), BluetoothDevice.TRANSPORT_LE)
            ?: throw ScaleException("无法连接体脂秤，请唤醒设备后重试。")
        val pendingPackets = ArrayDeque<GattEvent.Packet>()
        try {
            awaitSetup(events, pendingPackets, "连接体脂秤超时。") { event ->
                event is GattEvent.Connection && event.state == BluetoothProfile.STATE_CONNECTED
            }
            if (!gatt.discoverServices()) throw ScaleException("无法发现体脂秤服务。")
            awaitSetup(events, pendingPackets, "发现体脂秤服务失败。") { it is GattEvent.Services }

            val service = gatt.getService(SERVICE_UUID)
                ?: throw ScaleException("设备缺少沃莱 A1 的蓝牙服务（FFB0）。")
            val notify = service.getCharacteristic(NOTIFY_UUID)
                ?: throw ScaleException("设备缺少测量通知特征（FFB2）。")
            val write = service.getCharacteristic(WRITE_UUID)
                ?: throw ScaleException("设备缺少测量初始化特征（FFB1）。")
            if (!startNotifications(gatt, notify)) throw ScaleException("无法订阅体脂秤的测量通知。")
            awaitSetup(events, pendingPackets, "订阅体脂秤的测量通知失败。") { it is GattEvent.Subscribed }

            val now = Instant.now()
            val command = ScaleProtocol.initialize(profile, now, ZoneId.systemDefault().rules.getOffset(now))
            if (!sendProfile(gatt, write, command)) throw ScaleException("无法初始化体脂测量，请重新连接后再试。")

            return collectReading(profile, events, pendingPackets, onProgress)
        } finally {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
            events.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun startNotifications(gatt: BluetoothGatt, notify: BluetoothGattCharacteristic): Boolean {
        val value = when {
            notify.hasProperty(BluetoothGattCharacteristic.PROPERTY_NOTIFY) -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            notify.hasProperty(BluetoothGattCharacteristic.PROPERTY_INDICATE) -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> return false
        }
        val descriptor = notify.getDescriptor(CCCD_UUID) ?: return false
        if (!gatt.setCharacteristicNotification(notify, true)) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.setValue(value) && gatt.writeDescriptor(descriptor)
        }
    }

    @Suppress("DEPRECATION")
    private fun sendProfile(gatt: BluetoothGatt, write: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        val type = when {
            write.hasProperty(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            write.hasProperty(BluetoothGattCharacteristic.PROPERTY_WRITE) -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else -> return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(write, value, type) == BluetoothStatusCodes.SUCCESS
        } else {
            write.writeType = type
            write.setValue(value) && gatt.writeCharacteristic(write)
        }
    }

    private fun BluetoothGattCharacteristic.hasProperty(flag: Int) = properties and flag != 0

    private suspend fun awaitSetup(
        events: Channel<GattEvent>,
        pendingPackets: ArrayDeque<GattEvent.Packet>,
        failure: String,
        awaited: (GattEvent) -> Boolean,
    ) {
        val complete = withTimeoutOrNull(SETUP_TIMEOUT_MS) {
            var waiting = true
            while (waiting) {
                val event = events.receive()
                when (event) {
                    is GattEvent.Connection -> if (event.status != BluetoothGatt.GATT_SUCCESS ||
                        event.state == BluetoothProfile.STATE_DISCONNECTED
                    ) throw ScaleException("体脂秤连接中断（${event.status}），请唤醒设备并关闭占用它的应用。")
                    is GattEvent.Services -> if (event.status != BluetoothGatt.GATT_SUCCESS) throw ScaleException(failure)
                    is GattEvent.Subscribed -> if (event.status != BluetoothGatt.GATT_SUCCESS) throw ScaleException(failure)
                    is GattEvent.Packet -> {
                        if (pendingPackets.size == 32) pendingPackets.removeFirst()
                        pendingPackets.addLast(event)
                    }
                    is GattEvent.ProfileWritten -> Unit
                }
                waiting = !awaited(event)
            }
            true
        }
        if (complete != true) throw ScaleException(failure)
    }

    private suspend fun collectReading(
        profile: ScaleProfile,
        events: Channel<GattEvent>,
        pendingPackets: ArrayDeque<GattEvent.Packet>,
        onProgress: (ScaleProgress) -> Unit,
    ): ScaleReading {
        val session = MeasurementSession(profile)
        val overallDeadline = SystemClock.elapsedRealtime() + WEIGH_TIMEOUT_MS
        var stableDeadline: Long? = null
        var progress = ScaleProgress(ScaleStage.WAITING_FOR_WEIGHT)
        onProgress(progress)

        while (true) {
            val remaining = minOf(overallDeadline, stableDeadline ?: overallDeadline) - SystemClock.elapsedRealtime()
            val event = if (remaining > 0) pendingPackets.removeFirstOrNull()
                ?: withTimeoutOrNull(remaining) { events.receive() } else null
            when (event) {
                null -> return session.weightOnly()
                    ?: throw ScaleException("未收到稳定体重。请赤脚站稳，等秤面数字稳定后再离开。")
                is GattEvent.Connection -> if (event.state == BluetoothProfile.STATE_DISCONNECTED ||
                    event.status != BluetoothGatt.GATT_SUCCESS
                ) return session.weightOnly() ?: throw ScaleException("体脂秤连接已断开，请唤醒后重试。")
                is GattEvent.ProfileWritten -> if (event.status != BluetoothGatt.GATT_SUCCESS) {
                    throw ScaleException("体脂秤未接收测量资料（${event.status}），请重新连接后再试。")
                }
                is GattEvent.Packet -> {
                    val packet = ScaleProtocol.decode(event.bytes) ?: continue
                    val priorKg = session.stableWeightKg
                    session.accept(packet)?.let { return it }
                    val stableKg = session.stableWeightKg
                    if (stableKg == null) {
                        stableDeadline = null
                    } else if (priorKg == null || abs(priorKg - stableKg) > 0.5) {
                        stableDeadline = SystemClock.elapsedRealtime() + IMPEDANCE_TIMEOUT_MS
                    }
                    val update = if (stableKg != null) {
                        ScaleProgress(ScaleStage.WAITING_FOR_IMPEDANCE, stableKg)
                    } else {
                        val currentWeight = (packet as? ScalePacket.Weight)?.kg?.takeIf { it >= 1.0 }
                        ScaleProgress(ScaleStage.WAITING_FOR_WEIGHT, currentWeight)
                    }
                    if (update != progress) {
                        progress = update
                        onProgress(update)
                    }
                }
                is GattEvent.Services, is GattEvent.Subscribed -> Unit
            }
        }
    }

    private companion object {
        const val SCAN_TIMEOUT_MS = 15_000L
        const val SCAN_SECOND_DEVICE_MS = 1_200L
        const val SCAN_PERMISSION_REVOKED = -1
        const val SETUP_TIMEOUT_MS = 15_000L
        const val WEIGH_TIMEOUT_MS = 60_000L
        const val IMPEDANCE_TIMEOUT_MS = 12_000L
        val A1_ADVERTISEMENT = ParcelUuid.fromString("000027ac-0000-1000-8000-00805f9b34fb")
        val SERVICE_UUID = UUID.fromString("0000ffb0-0000-1000-8000-00805f9b34fb")
        val WRITE_UUID = UUID.fromString("0000ffb1-0000-1000-8000-00805f9b34fb")
        val NOTIFY_UUID = UUID.fromString("0000ffb2-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
