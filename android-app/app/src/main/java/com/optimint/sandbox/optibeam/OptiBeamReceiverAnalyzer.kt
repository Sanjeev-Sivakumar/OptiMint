package com.optimint.sandbox.optibeam

import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.optimint.sandbox.ui.toUiSentenceCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class OptiBeamScanTelemetry(
    val framesAnalyzed: Int = 0,
    val crcValidFrames: Int = 0,
    val crcFailedFrames: Int = 0,
    val collectedSlices: Int = 0,
    val expectedSlices: Int = 0,
    val decodeFps: Double = 0.0,
    val rgbwGainLabel: String = "Uncalibrated",
    val crcStatus: String = "Idle",
    val ecdsaStatus: String = "Pending",
    val measuredLatencyMs: Double? = null,
    val calibrationStatus: String = "Calibrating rgbw strip...",
    val lastError: String = ""
)

class OptiBeamReceiverAnalyzer(
    private val scope: CoroutineScope,
    private val onTelemetry: (OptiBeamScanTelemetry) -> Unit,
    private val onReceiveIdentityScanned: ((OptiBeamReceiveIdentity) -> Unit)? = null,
    private val onPacketDecoded: suspend (OptiBeamTransferPacket, Long) -> Unit
) : ImageAnalysis.Analyzer {

    private val frameMap = ConcurrentHashMap<Int, ByteArray>()
    private val frameTimestampsNs = ArrayDeque<Long>()
    private var expectedTotalFrames = 0
    private var framesAnalyzed = 0
    private var crcValidFrames = 0
    private var crcFailedFrames = 0
    private var sequenceStartNs = 0L
    private var lastAnalyzedNs = 0L
    private val settling = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)

    fun setPaused(shouldPause: Boolean) {
        paused.set(shouldPause)
    }

    fun reset() {
        frameMap.clear()
        synchronized(frameTimestampsNs) { frameTimestampsNs.clear() }
        expectedTotalFrames = 0
        framesAnalyzed = 0
        crcValidFrames = 0
        crcFailedFrames = 0
        sequenceStartNs = 0L
        lastAnalyzedNs = 0L
        settling.set(false)
        onTelemetry(OptiBeamScanTelemetry())
    }

    private fun recordAndComputeFps(nowNs: Long): Double {
        synchronized(frameTimestampsNs) {
            frameTimestampsNs.addLast(nowNs)
            while (frameTimestampsNs.size > 15) {
                frameTimestampsNs.removeFirst()
            }
            if (frameTimestampsNs.size < 2) return 0.0
            val spanNs = (nowNs - frameTimestampsNs.first()).coerceAtLeast(1L)
            return ((frameTimestampsNs.size - 1) * 1_000_000_000.0) / spanNs
        }
    }

    override fun analyze(image: ImageProxy) {
        val nowCheckNs = System.nanoTime()
        if (paused.get() || settling.get() || (nowCheckNs - lastAnalyzedNs) < 30_000_000L) {
            image.close()
            return
        }
        lastAnalyzedNs = nowCheckNs
        val width = image.width
        val height = image.height
        val rotationDegrees = image.imageInfo.rotationDegrees
        val yPlane = image.planes.getOrNull(0)
        val uPlane = image.planes.getOrNull(1)
        val vPlane = image.planes.getOrNull(2)
        if (yPlane == null || uPlane == null || vPlane == null) {
            image.close()
            return
        }

        val (rasterRgb, rasterW, rasterH) = sampleUprightRgbRaster(image, width, height, rotationDegrees)
        image.close()

        scope.launch(Dispatchers.Default) {
            val nowNs = System.nanoTime()
            framesAnalyzed++
            val fps = recordAndComputeFps(nowNs)

            val outcome = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(rasterRgb, rasterW, rasterH)
            val gainLabel = outcome.rgbwGainLabel
            val decodedBytes = outcome.frameBytes
            if (framesAnalyzed % 15 == 1) {
                Log.i(
                    "OptiBeam",
                    "Diag frames=$framesAnalyzed contrast=${outcome.contrastOk} crc=${decodedBytes != null} slices=${frameMap.size}/$expectedTotalFrames status=${outcome.calibrationStatus}"
                )
            }

            if (!outcome.contrastOk) {
                onTelemetry(
                    OptiBeamScanTelemetry(
                        framesAnalyzed = framesAnalyzed,
                        crcValidFrames = crcValidFrames,
                        crcFailedFrames = crcFailedFrames,
                        collectedSlices = frameMap.size,
                        expectedSlices = expectedTotalFrames,
                        decodeFps = fps,
                        rgbwGainLabel = gainLabel,
                        crcStatus = "Idle".toUiSentenceCase(),
                        ecdsaStatus = "Pending".toUiSentenceCase(),
                        calibrationStatus = outcome.calibrationStatus
                    )
                )
                return@launch
            }

            if (decodedBytes == null) {
                crcFailedFrames++
                onTelemetry(
                    OptiBeamScanTelemetry(
                        framesAnalyzed = framesAnalyzed,
                        crcValidFrames = crcValidFrames,
                        crcFailedFrames = crcFailedFrames,
                        collectedSlices = frameMap.size,
                        expectedSlices = expectedTotalFrames,
                        decodeFps = fps,
                        rgbwGainLabel = gainLabel,
                        crcStatus = "Fail".toUiSentenceCase(),
                        ecdsaStatus = "Pending".toUiSentenceCase(),
                        calibrationStatus = outcome.calibrationStatus
                    )
                )
                return@launch
            }

            val idx = decodedBytes[0].toInt() and 0xFF
            val total = decodedBytes[1].toInt() and 0xFF
            if (total <= 0 || idx >= total) return@launch

            if (sequenceStartNs == 0L) sequenceStartNs = nowNs
            if (expectedTotalFrames != total) {
                frameMap.clear()
                expectedTotalFrames = total
            }
            crcValidFrames++
            val newlyAdded = frameMap.put(idx, decodedBytes) == null
            if (newlyAdded) {
                Log.i("OptiBeam", "Slice $idx/$total ok (${frameMap.size}/$expectedTotalFrames)")
            }

            onTelemetry(
                OptiBeamScanTelemetry(
                    framesAnalyzed = framesAnalyzed,
                    crcValidFrames = crcValidFrames,
                    crcFailedFrames = crcFailedFrames,
                    collectedSlices = frameMap.size,
                    expectedSlices = expectedTotalFrames,
                    decodeFps = fps,
                    rgbwGainLabel = gainLabel.toUiSentenceCase(),
                    crcStatus = "Pass".toUiSentenceCase(),
                    ecdsaStatus = "Pending".toUiSentenceCase(),
                    calibrationStatus = "Crc-16 ok: ${frameMap.size}/$expectedTotalFrames slices".toUiSentenceCase()
                )
            )

            if (frameMap.size == expectedTotalFrames && settling.compareAndSet(false, true)) {
                try {
                    val rawPayload = OptiBeamCodec.reassembleSlices(frameMap, expectedTotalFrames)
                    val decoded = OptiBeamCodec.decodeReassembledPayload(rawPayload)
                    val elapsedNs = System.nanoTime() - sequenceStartNs
                    val elapsedMs = elapsedNs / 1_000_000L
                    if (decoded is OptiBeamDecodedPayload.ReceiveIdentity) {
                        Log.i("OptiBeam", "Decoded ReceiveIdentity upi=${decoded.identity.upiId} elapsedMs=$elapsedMs")
                        onTelemetry(
                            OptiBeamScanTelemetry(
                                framesAnalyzed = framesAnalyzed,
                                crcValidFrames = crcValidFrames,
                                crcFailedFrames = crcFailedFrames,
                                collectedSlices = frameMap.size,
                                expectedSlices = expectedTotalFrames,
                                decodeFps = fps,
                                rgbwGainLabel = gainLabel.toUiSentenceCase(),
                                crcStatus = "Pass".toUiSentenceCase(),
                                ecdsaStatus = "Receive qr".toUiSentenceCase(),
                                measuredLatencyMs = elapsedNs / 1_000_000.0,
                                calibrationStatus = "Scanned recipient ${decoded.identity.upiId}".toUiSentenceCase()
                            )
                        )
                        onReceiveIdentityScanned?.invoke(decoded.identity)
                        delay(1500L)
                        frameMap.clear()
                        expectedTotalFrames = 0
                        sequenceStartNs = 0L
                        settling.set(false)
                        return@launch
                    }
                    val packet = (decoded as OptiBeamDecodedPayload.Transfer).packet
                    val sigValid = OptiBeamCodec.verifyTransferPacket(packet)
                    Log.i("OptiBeam", "Decoded Transfer amt=${packet.amountInr} frames=$expectedTotalFrames sigValid=$sigValid elapsedMs=$elapsedMs")
                    if (!sigValid) {
                        onTelemetry(
                            OptiBeamScanTelemetry(
                                framesAnalyzed = framesAnalyzed,
                                crcValidFrames = crcValidFrames,
                                crcFailedFrames = crcFailedFrames,
                                collectedSlices = frameMap.size,
                                expectedSlices = expectedTotalFrames,
                                decodeFps = fps,
                                rgbwGainLabel = gainLabel.toUiSentenceCase(),
                                crcStatus = "Pass".toUiSentenceCase(),
                                ecdsaStatus = "Invalid".toUiSentenceCase(),
                                measuredLatencyMs = elapsedNs / 1_000_000.0,
                                calibrationStatus = "Ecdsa p-256 signature invalid".toUiSentenceCase(),
                                lastError = "Invalid signature".toUiSentenceCase()
                            )
                        )
                        frameMap.clear()
                        settling.set(false)
                        return@launch
                    }
                    onTelemetry(
                        OptiBeamScanTelemetry(
                            framesAnalyzed = framesAnalyzed,
                            crcValidFrames = crcValidFrames,
                            crcFailedFrames = crcFailedFrames,
                            collectedSlices = frameMap.size,
                            expectedSlices = expectedTotalFrames,
                            decodeFps = fps,
                            rgbwGainLabel = gainLabel.toUiSentenceCase(),
                            crcStatus = "Pass".toUiSentenceCase(),
                            ecdsaStatus = "Verified".toUiSentenceCase(),
                            measuredLatencyMs = elapsedNs / 1_000_000.0,
                            calibrationStatus = "Ecdsa p-256 verified — settling atomically".toUiSentenceCase()
                        )
                    )
                    onPacketDecoded(packet, elapsedMs)
                    delay(2500L)
                    frameMap.clear()
                    expectedTotalFrames = 0
                    sequenceStartNs = 0L
                    settling.set(false)
                } catch (e: Exception) {
                    onTelemetry(
                        OptiBeamScanTelemetry(
                            framesAnalyzed = framesAnalyzed,
                            crcValidFrames = crcValidFrames,
                            crcFailedFrames = crcFailedFrames,
                            collectedSlices = frameMap.size,
                            expectedSlices = expectedTotalFrames,
                            decodeFps = fps,
                            rgbwGainLabel = gainLabel.toUiSentenceCase(),
                            crcStatus = "Fail".toUiSentenceCase(),
                            ecdsaStatus = "Error".toUiSentenceCase(),
                            calibrationStatus = "Decode failed".toUiSentenceCase(),
                            lastError = (e.message ?: "Decode error").toUiSentenceCase()
                        )
                    )
                    frameMap.clear()
                    settling.set(false)
                }
            }
        }
    }

    /**
     * Downsamples YUV420 directly into an upright scaled RGB raster (max side ~200 px) rotated by
     * [rotationDegrees] so the 8x8 lattice can be detected from any upright or tilted phone angle.
     */
    private fun sampleUprightRgbRaster(
        image: ImageProxy,
        width: Int,
        height: Int,
        rotationDegrees: Int
    ): Triple<IntArray, Int, Int> {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val maxRaw = maxOf(width, height).coerceAtLeast(1)
        val stride = maxOf(1, maxRaw / 300)
        val sw = (width / stride).coerceAtLeast(24)
        val sh = (height / stride).coerceAtLeast(24)

        val normRot = ((rotationDegrees % 360) + 360) % 360
        val outW = if (normRot == 90 || normRot == 270) sh else sw
        val outH = if (normRot == 90 || normRot == 270) sw else sh
        val rgbOut = IntArray(outW * outH)

        for (oy in 0 until outH) {
            for (ox in 0 until outW) {
                val sx: Int
                val sy: Int
                when (normRot) {
                    90 -> {
                        sx = oy
                        sy = sh - 1 - ox
                    }
                    180 -> {
                        sx = sw - 1 - ox
                        sy = sh - 1 - oy
                    }
                    270 -> {
                        sx = sw - 1 - oy
                        sy = ox
                    }
                    else -> {
                        sx = ox
                        sy = oy
                    }
                }
                val px = (sx * stride).coerceIn(0, width - 1)
                val py = (sy * stride).coerceIn(0, height - 1)

                val yIndex = py * yPlane.rowStride + px * yPlane.pixelStride
                val uvX = px / 2
                val uvY = py / 2
                val uIndex = uvY * uPlane.rowStride + uvX * uPlane.pixelStride
                val vIndex = uvY * vPlane.rowStride + uvX * vPlane.pixelStride

                val y = yBuf.get(yIndex).toInt() and 0xFF
                val u = (uBuf.get(uIndex).toInt() and 0xFF) - 128
                val v = (vBuf.get(vIndex).toInt() and 0xFF) - 128

                val red = (y + 1.402f * v).toInt().coerceIn(0, 255)
                val green = (y - 0.344136f * u - 0.714136f * v).toInt().coerceIn(0, 255)
                val blue = (y + 1.772f * u).toInt().coerceIn(0, 255)

                rgbOut[oy * outW + ox] = (red shl 16) or (green shl 8) or blue
            }
        }
        return Triple(rgbOut, outW, outH)
    }
}
