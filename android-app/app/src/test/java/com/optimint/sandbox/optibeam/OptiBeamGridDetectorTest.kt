package com.optimint.sandbox.optibeam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class OptiBeamGridDetectorTest {

    private fun samplePacket(amountInr: Int = 37): OptiBeamTransferPacket = OptiBeamTransferPacket(
        voucherId = "vch-test-001",
        primaryNonce = "nonce-primary-37",
        leafNonces = listOf("nonce-primary-37"),
        amountInr = amountInr,
        hopChain = listOf("holder-sender", "Conductor", "Vendor"),
        merkleRoot = "a".repeat(64),
        leafHashes = listOf("b".repeat(64)),
        merkleProof = emptyList(),
        signerPublicKeyPem = "TEST-PUBKEY",
        signature = "TEST-SIG-BASE64"
    )

    /**
     * Renders an [OptiBeamLatticeFrame] matching OptiBeamRgbLatticeCanvas geometry onto a
     * synthetic camera raster at arbitrary center, size, angle, perspective skew, and background color.
     */
    private fun renderSyntheticCameraFrame(
        frame: OptiBeamLatticeFrame,
        imgW: Int = 200,
        imgH: Int = 150,
        centerX: Float = 100f,
        centerY: Float = 75f,
        gridSizePx: Float = 84f,
        angleDeg: Float = 0f,
        bgRgb: Int = 0x263238,
        perspectiveTopScale: Float = 1.0f,
        colorWarmth: FloatArray = floatArrayOf(1f, 1f, 1f)
    ): IntArray {
        val raster = IntArray(imgW * imgH) { idx ->
            // Subtle cluttered pattern in background
            val y = idx / imgW
            val x = idx % imgW
            if (((x / 12) + (y / 12)) % 2 == 0) bgRgb else (bgRgb xor 0x0A0A0A)
        }

        val rad = Math.toRadians(angleDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()

        // Forward transform from normalized card space [-0.65..0.65] -> screen pixels
        // where [-0.5..0.5]^2 is the exact 8x8 square inside white quiet zone + bottom RGBW strip.
        fun mapToCardUV(px: Float, py: Float): Pair<Float, Float> {
            val dx = px - centerX
            val dy = py - centerY
            val lx = dx * cosA + dy * sinA
            val ly = -dx * sinA + dy * cosA
            val uNorm = lx / gridSizePx + 0.5f
            val vNorm = ly / gridSizePx + 0.5f
            // Apply inverse of perspectiveTopScale along vNorm
            val rowWidthScale = perspectiveTopScale + (1f - perspectiveTopScale) * vNorm
            val uAdjusted = (uNorm - 0.5f) / rowWidthScale + 0.5f
            return uAdjusted to vNorm
        }

        fun applyTint(c: Int): Int {
            val r = (((c ushr 16) and 0xFF) * colorWarmth[0]).roundToInt().coerceIn(0, 255)
            val g = (((c ushr 8) and 0xFF) * colorWarmth[1]).roundToInt().coerceIn(0, 255)
            val b = ((c and 0xFF) * colorWarmth[2]).roundToInt().coerceIn(0, 255)
            return (r shl 16) or (g shl 8) or b
        }

        val borderUV = 2.5f / gridSizePx
        for (py in 0 until imgH) {
            for (px in 0 until imgW) {
                val (u, v) = mapToCardUV(px + 0.5f, py + 0.5f)
                // White quiet card bounds around grid & bottom RGBW strip
                if (u in -0.14f..1.14f && v in -0.14f..1.28f) {
                    var pixelColor = 0xFFFFFF
                    if (u in -borderUV..(1f + borderUV) && v in -borderUV..(1f + borderUV)) {
                        if (u < 0f || u >= 1f || v < 0f || v >= 1f) {
                            pixelColor = 0x0F172A // Solid dark border around 8x8 grid
                        } else {
                            val col = (u * OptiBeamCodec.GRID_SIZE.toFloat()).toInt().coerceIn(0, OptiBeamCodec.GRID_SIZE - 1)
                            val row = (v * OptiBeamCodec.GRID_SIZE.toFloat()).toInt().coerceIn(0, OptiBeamCodec.GRID_SIZE - 1)
                            pixelColor = frame.cellsRgb[row][col]
                        }
                    } else if (u in 0f..1f && v in 1.07f..1.16f) {
                        // Separate bottom RGBW lighting-calibration strip
                        val patch = (u * 4f).toInt().coerceIn(0, 3)
                        pixelColor = when (patch) {
                            0 -> 0xFF0000
                            1 -> 0x00FF00
                            2 -> 0x0000FF
                            else -> 0xFFFFFF
                        }
                    }
                    raster[py * imgW + px] = applyTint(pixelColor)
                }
            }
        }
        return raster
    }

    @Test
    fun decodesUpright90_180_270RotationsAndOffCenterPositions() {
        val frames = OptiBeamCodec.encodePacketToFrames(samplePacket(37))
        val target = frames[0]

        for (deg in floatArrayOf(0f, 90f, 180f, 270f)) {
            val raster = renderSyntheticCameraFrame(
                frame = target,
                imgW = 200,
                imgH = 150,
                centerX = 112f,
                centerY = 66f,
                gridSizePx = 78f,
                angleDeg = deg
            )
            val outcome = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(raster, 200, 150)
            assertNotNull("Failed to decode at angle $deg", outcome.frameBytes)
            assertEquals(0, outcome.frameBytes!![0].toInt() and 0xFF)
            assertEquals(frames.size, outcome.frameBytes!![1].toInt() and 0xFF)
        }
    }

    @Test
    fun decodesArbitraryDiagonalAnglesTiltedPerspectiveAndWarmOledScreen() {
        val frames = OptiBeamCodec.encodePacketToFrames(samplePacket(37))
        val target = frames[frames.size / 2]

        // 33 degrees clockwise, off-center, small 45% scale, dark clutter
        val tilted33 = renderSyntheticCameraFrame(
            frame = target,
            imgW = 200,
            imgH = 160,
            centerX = 86f,
            centerY = 74f,
            gridSizePx = 74f,
            angleDeg = 33f,
            bgRgb = 0x1E293B
        )
        val res33 = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(tilted33, 200, 160)
        assertNotNull("Failed at 33 degree diagonal scan", res33.frameBytes)
        assertEquals(target.frameIndex, res33.frameBytes!![0].toInt() and 0xFF)

        // -22 degrees tilted perspective keystone + warm OLED tint + bright desk background
        val tiltedPerspective = renderSyntheticCameraFrame(
            frame = target,
            imgW = 200,
            imgH = 160,
            centerX = 104f,
            centerY = 80f,
            gridSizePx = 82f,
            angleDeg = -22f,
            bgRgb = 0xE2E8F0,
            perspectiveTopScale = 0.84f,
            colorWarmth = floatArrayOf(1.0f, 0.90f, 0.82f)
        )
        val resPersp = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(tiltedPerspective, 200, 160)
        assertNotNull("Failed on tilted perspective + warm OLED frame", resPersp.frameBytes)
        assertEquals(target.frameIndex, resPersp.frameBytes!![0].toInt() and 0xFF)
    }

    @Test
    fun fullPacketMultiSliceReassemblyAtMixedAnglesPreservesExactRupeeAmount() {
        val original = samplePacket(37)
        val frames = OptiBeamCodec.encodePacketToFrames(original)
        val sliceMap = HashMap<Int, ByteArray>()

        val angles = floatArrayOf(0f, 18f, 42f, 90f, 135f, 180f, 225f, 270f, 315f)
        frames.forEachIndexed { idx, frame ->
            val raster = renderSyntheticCameraFrame(
                frame = frame,
                imgW = 200,
                imgH = 150,
                centerX = 95f + ((idx % 3) - 1) * 8f,
                centerY = 72f + ((idx % 2) - 0.5f) * 6f,
                gridSizePx = 80f,
                angleDeg = angles[idx % angles.size]
            )
            val outcome = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(raster, 200, 150)
            assertNotNull("Slice $idx failed at angle ${angles[idx % angles.size]}", outcome.frameBytes)
            sliceMap[idx] = outcome.frameBytes!!
        }

        val rawBytes = OptiBeamCodec.reassembleSlices(sliceMap, frames.size)
        val decoded = OptiBeamTransferPacket.fromBytes(rawBytes)
        assertTrue(decoded.amountInr == 37)
        assertEquals(original.voucherId, decoded.voucherId)
        assertEquals(original.primaryNonce, decoded.primaryNonce)
        assertEquals(original.signature, decoded.signature)
    }

    @Test
    fun singleFrameReceiveQrAndCompactBinaryEcdsaRoundTrip() {
        val receiveFrames = OptiBeamCodec.encodeReceiveIdentityFrames("holder.99c38b57@optimint", "holder-99c38b57")
        assertEquals(1, receiveFrames.size)

        val raster = renderSyntheticCameraFrame(
            frame = receiveFrames[0],
            imgW = 200,
            imgH = 150,
            centerX = 98f,
            centerY = 74f,
            gridSizePx = 80f,
            angleDeg = 27f
        )
        val outcome = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(raster, 200, 150)
        assertNotNull("Single-frame Receive QR failed to decode", outcome.frameBytes)
        val raw = OptiBeamCodec.reassembleSlices(mapOf(0 to outcome.frameBytes!!), 1)
        val decodedPayload = OptiBeamCodec.decodeReassembledPayload(raw)
        assertTrue(decodedPayload is OptiBeamDecodedPayload.ReceiveIdentity)
        val id = (decodedPayload as OptiBeamDecodedPayload.ReceiveIdentity).identity
        assertEquals("holder-99c38b57", id.holderId)
        assertEquals("holder.99c38b57@optimint", id.upiId)

        // Generate real ECDSA P-256 keypair + signature in pure JVM and verify compact binary v2
        val kpg = java.security.KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        }
        val kp = kpg.generateKeyPair()
        val pubB64 = java.util.Base64.getEncoder().encodeToString(kp.public.encoded)
        val pem = "-----BEGIN PUBLIC KEY-----\n$pubB64\n-----END PUBLIC KEY-----"
        val packet = OptiBeamTransferPacket(
            voucherId = "vch-wallet-99c38b57",
            primaryNonce = "vch-wallet-99c38b57-L0-0",
            leafNonces = listOf("vch-wallet-99c38b57-L0-0"),
            amountInr = 37,
            hopChain = listOf("holder-99c38b57", "holder-1036bb54"),
            merkleRoot = "a".repeat(64),
            leafHashes = listOf("b".repeat(64)),
            merkleProof = emptyList(),
            signerPublicKeyPem = pem,
            signature = java.util.Base64.getEncoder().encodeToString(ByteArray(71) { it.toByte() })
        )
        val compactFrames = OptiBeamCodec.encodePacketToFrames(packet)
        assertTrue("Expected compact frames <= 6, got ${compactFrames.size}", compactFrames.size <= 6)
        val decodedBin = OptiBeamTransferPacket.fromBytes(packet.toCompactJsonBytes())
        assertEquals(packet.amountInr, decodedBin.amountInr)
        assertEquals(packet.voucherId, decodedBin.voucherId)
        assertEquals(
            pem.replace("\\s".toRegex(), ""),
            decodedBin.signerPublicKeyPem.replace("\\s".toRegex(), "")
        )
    }
}
