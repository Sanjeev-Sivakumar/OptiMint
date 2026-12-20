package com.optimint.sandbox.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import com.optimint.sandbox.optibeam.OptiBeamCodec
import com.optimint.sandbox.optibeam.OptiBeamTransferPacket
import com.optimint.sandbox.ui.toUiSentenceCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class BleTelemetry(
    val status: String = "Ble gatt idle (optional secondary transport)",
    val crcStatus: String = "Idle",
    val ecdsaStatus: String = "Pending",
    val chunksReceived: Int = 0,
    val totalChunks: Int = 0,
    val lastTransferMs: Double? = null
)

class OptiMintBleTransport(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = btManager?.adapter

    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private val clientChunkPointer = ConcurrentHashMap<String, AtomicInteger>()
    private var activeChunks: List<ByteArray> = emptyList()

    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var activeGatt: BluetoothGatt? = null

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun startSenderGattBroadcast(
        packet: OptiBeamTransferPacket,
        onStatus: (String) -> Unit
    ) {
        stopSender()
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            onStatus("Bluetooth is off. Turn on bluetooth or use optibeam optical.".toUiSentenceCase())
            return
        }

        val rawJson = packet.toCompactJsonBytes()
        val crc = OptiBeamCodec.crc16Ccitt(rawJson)
        val framed = ByteArray(rawJson.size + 2).apply {
            System.arraycopy(rawJson, 0, this, 0, rawJson.size)
            this[rawJson.size] = ((crc ushr 8) and 0xFF).toByte()
            this[rawJson.size + 1] = (crc and 0xFF).toByte()
        }
        activeChunks = sliceIntoBleChunks(framed)

        val serverCallback = object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    clientChunkPointer[device.address] = AtomicInteger(0)
                    onStatus("Ble peer connected (${device.address}), serving ${activeChunks.size} chunks...".toUiSentenceCase())
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    clientChunkPointer.remove(device.address)
                }
            }

            @Suppress("DEPRECATION")
            override fun onCharacteristicReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic
            ) {
                if (characteristic.uuid == CHAR_CHUNK_UUID) {
                    val idx = clientChunkPointer[device.address]?.get() ?: 0
                    val value = activeChunks.getOrElse(idx) { ByteArray(0) }
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
                } else {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?
            ) {
                if (characteristic.uuid == CHAR_CONTROL_UUID && value != null && value.isNotEmpty()) {
                    val nextIdx = value[0].toInt() and 0xFF
                    clientChunkPointer.getOrPut(device.address) { AtomicInteger(0) }.set(nextIdx)
                    if (responseNeeded) {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
                    }
                } else if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
                }
            }
        }

        try {
            gattServer = btManager?.openGattServer(appContext, serverCallback)?.also { server ->
                val service = BluetoothGattService(
                    SERVICE_UUID,
                    BluetoothGattService.SERVICE_TYPE_PRIMARY
                )
                val chunkChar = BluetoothGattCharacteristic(
                    CHAR_CHUNK_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ
                )
                val controlChar = BluetoothGattCharacteristic(
                    CHAR_CONTROL_UUID,
                    BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE
                )
                service.addCharacteristic(chunkChar)
                service.addCharacteristic(controlChar)
                server.addService(service)
            }

            val adv = btAdapter.bluetoothLeAdvertiser
            if (adv == null) {
                onStatus("Ble advertising not supported on this hardware; use optibeam optical.".toUiSentenceCase())
                return
            }
            advertiser = adv
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(SERVICE_UUID))
                .build()

            val cb = object : AdvertiseCallback() {
                override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                    onStatus(
                        ("Ble gatt advertising ₹${packet.amountInr} (${activeChunks.size} chunks, " +
                            "ecdsa p-256 signed)").toUiSentenceCase()
                    )
                }

                override fun onStartFailure(errorCode: Int) {
                    onStatus("Ble advertise failed (code $errorCode); use optibeam optical.".toUiSentenceCase())
                }
            }
            advertiseCallback = cb
            adv.startAdvertising(settings, data, cb)
        } catch (e: SecurityException) {
            onStatus("Bluetooth permission denied: ${e.message}".toUiSentenceCase())
        }
    }

    @SuppressLint("MissingPermission")
    fun startReceiverScan(
        onTelemetry: (BleTelemetry) -> Unit,
        onPacketReceived: suspend (OptiBeamTransferPacket, Long) -> Unit
    ) {
        stopReceiver()
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            onTelemetry(BleTelemetry(status = "Bluetooth is off. Enable bluetooth or scan via optibeam camera.".toUiSentenceCase()))
            return
        }
        val leScanner = btAdapter.bluetoothLeScanner
        if (leScanner == null) {
            onTelemetry(BleTelemetry(status = "Ble scanner unavailable on this device.".toUiSentenceCase()))
            return
        }
        scanner = leScanner
        onTelemetry(BleTelemetry(status = "Scanning for optimint ble gatt peer...".toUiSentenceCase()))

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                stopScanOnly()
                connectAndPullChunks(result.device, onTelemetry, onPacketReceived)
            }

            override fun onScanFailed(errorCode: Int) {
                onTelemetry(BleTelemetry(status = "Ble scan failed (code $errorCode).".toUiSentenceCase()))
            }
        }
        scanCallback = cb
        try {
            leScanner.startScan(listOf(filter), settings, cb)
        } catch (e: SecurityException) {
            onTelemetry(BleTelemetry(status = "Ble scan permission required: ${e.message}".toUiSentenceCase()))
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectAndPullChunks(
        device: BluetoothDevice,
        onTelemetry: (BleTelemetry) -> Unit,
        onPacketReceived: suspend (OptiBeamTransferPacket, Long) -> Unit
    ) {
        val startNs = System.nanoTime()
        val chunkMap = ConcurrentHashMap<Int, ByteArray>()
        var totalExpected = 0
        var chunkChar: BluetoothGattCharacteristic? = null
        var controlChar: BluetoothGattCharacteristic? = null

        onTelemetry(BleTelemetry(status = "Connecting to BLE peer ${device.address}..."))

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    activeGatt = null
                }
            }

            @Suppress("DEPRECATION")
            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    onTelemetry(BleTelemetry(status = "BLE GATT discovery failed ($status)."))
                    return
                }
                val svc = gatt.getService(SERVICE_UUID)
                chunkChar = svc?.getCharacteristic(CHAR_CHUNK_UUID)
                controlChar = svc?.getCharacteristic(CHAR_CONTROL_UUID)
                if (chunkChar == null || controlChar == null) {
                    onTelemetry(BleTelemetry(status = "OptiMint BLE characteristics missing on peer."))
                    return
                }
                gatt.readCharacteristic(chunkChar)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                handleReadChunk(gatt, characteristic.value ?: ByteArray(0), status)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                handleReadChunk(gatt, value, status)
            }

            @Suppress("DEPRECATION")
            private fun handleReadChunk(gatt: BluetoothGatt, bytes: ByteArray, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS || bytes.size < 2) {
                    onTelemetry(BleTelemetry(status = "BLE chunk read error ($status)."))
                    return
                }
                val idx = bytes[0].toInt() and 0xFF
                val total = bytes[1].toInt() and 0xFF
                if (total <= 0) return
                totalExpected = total
                chunkMap[idx] = bytes.copyOfRange(2, bytes.size)

                onTelemetry(
                    BleTelemetry(
                        status = "Pulling BLE chunks: ${chunkMap.size}/$totalExpected",
                        chunksReceived = chunkMap.size,
                        totalChunks = totalExpected
                    )
                )

                val nextIdx = idx + 1
                if (nextIdx < totalExpected) {
                    val ctrl = controlChar ?: return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(
                            ctrl,
                            byteArrayOf(nextIdx.toByte()),
                            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        )
                    } else {
                        ctrl.value = byteArrayOf(nextIdx.toByte())
                        gatt.writeCharacteristic(ctrl)
                    }
                } else {
                    gatt.disconnect()
                    gatt.close()
                    finalizeBlePayload(chunkMap, totalExpected, startNs, onTelemetry, onPacketReceived)
                }
            }

            @Suppress("DEPRECATION")
            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    chunkChar?.let { gatt.readCharacteristic(it) }
                }
            }
        }

        activeGatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun finalizeBlePayload(
        chunkMap: Map<Int, ByteArray>,
        totalExpected: Int,
        startNs: Long,
        onTelemetry: (BleTelemetry) -> Unit,
        onPacketReceived: suspend (OptiBeamTransferPacket, Long) -> Unit
    ) {
        scope.launch(Dispatchers.Default) {
            try {
                val baos = ByteArrayOutputStream()
                for (i in 0 until totalExpected) {
                    val part = chunkMap[i] ?: error("Missing BLE chunk $i")
                    baos.write(part)
                }
                val framed = baos.toByteArray()
                if (framed.size < 3) error("Truncated BLE packet")
                val payloadLen = framed.size - 2
                val rawJson = framed.copyOfRange(0, payloadLen)
                val expectedCrc = ((framed[payloadLen].toInt() and 0xFF) shl 8) or
                    (framed[payloadLen + 1].toInt() and 0xFF)
                val actualCrc = OptiBeamCodec.crc16Ccitt(rawJson)
                if (expectedCrc != actualCrc) {
                    onTelemetry(
                        BleTelemetry(
                            status = "Ble crc-16 check failed".toUiSentenceCase(),
                            crcStatus = "Fail".toUiSentenceCase(),
                            ecdsaStatus = "Aborted".toUiSentenceCase(),
                            chunksReceived = chunkMap.size,
                            totalChunks = totalExpected
                        )
                    )
                    return@launch
                }

                val packet = OptiBeamTransferPacket.fromBytes(rawJson)
                val ecdsaOk = OptiBeamCodec.verifyTransferPacket(packet)
                val elapsedNs = System.nanoTime() - startNs
                val elapsedMs = elapsedNs / 1_000_000L
                if (!ecdsaOk) {
                    onTelemetry(
                        BleTelemetry(
                            status = "Ble ecdsa p-256 verification failed".toUiSentenceCase(),
                            crcStatus = "Pass".toUiSentenceCase(),
                            ecdsaStatus = "Invalid".toUiSentenceCase(),
                            chunksReceived = chunkMap.size,
                            totalChunks = totalExpected,
                            lastTransferMs = elapsedNs / 1_000_000.0
                        )
                    )
                    return@launch
                }

                onTelemetry(
                    BleTelemetry(
                        status = "Ble gatt packet verified (₹${packet.amountInr})".toUiSentenceCase(),
                        crcStatus = "Pass".toUiSentenceCase(),
                        ecdsaStatus = "Verified".toUiSentenceCase(),
                        chunksReceived = totalExpected,
                        totalChunks = totalExpected,
                        lastTransferMs = elapsedNs / 1_000_000.0
                    )
                )
                onPacketReceived(packet, elapsedMs)
            } catch (e: Exception) {
                onTelemetry(
                    BleTelemetry(
                        status = "Ble decode error: ${e.message}".toUiSentenceCase(),
                        crcStatus = "Fail".toUiSentenceCase(),
                        ecdsaStatus = "Error".toUiSentenceCase()
                    )
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopSender() {
        try {
            advertiseCallback?.let { advertiser?.stopAdvertising(it) }
            gattServer?.close()
        } catch (_: Exception) {
        }
        advertiseCallback = null
        advertiser = null
        gattServer = null
        activeChunks = emptyList()
        clientChunkPointer.clear()
    }

    @SuppressLint("MissingPermission")
    private fun stopScanOnly() {
        try {
            scanCallback?.let { scanner?.stopScan(it) }
        } catch (_: Exception) {
        }
        scanCallback = null
        scanner = null
    }

    @SuppressLint("MissingPermission")
    fun stopReceiver() {
        stopScanOnly()
        try {
            activeGatt?.disconnect()
            activeGatt?.close()
        } catch (_: Exception) {
        }
        activeGatt = null
    }

    private fun sliceIntoBleChunks(framed: ByteArray): List<ByteArray> {
        val sliceSize = 16
        val total = ((framed.size + sliceSize - 1) / sliceSize).coerceAtLeast(1)
        require(total <= 255) { "BLE payload exceeds 255 chunks" }
        return List(total) { idx ->
            val start = idx * sliceSize
            val len = minOf(sliceSize, framed.size - start)
            ByteArray(2 + len).apply {
                this[0] = idx.toByte()
                this[1] = total.toByte()
                System.arraycopy(framed, start, this, 2, len)
            }
        }
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("a7e10001-4f2b-4c9a-9c3a-010203040506")
        val CHAR_CHUNK_UUID: UUID = UUID.fromString("a7e10002-4f2b-4c9a-9c3a-010203040506")
        val CHAR_CONTROL_UUID: UUID = UUID.fromString("a7e10003-4f2b-4c9a-9c3a-010203040506")
    }
}
