package com.optimint.sandbox

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.optimint.sandbox.data.AtomicBurnResult
import com.optimint.sandbox.data.OptiMintDatabase
import com.optimint.sandbox.optibeam.OptiBeamCodec
import com.optimint.sandbox.optibeam.OptiBeamDecodedPayload
import com.optimint.sandbox.optibeam.OptiBeamGridDetector
import com.optimint.sandbox.optibeam.OptiBeamLatticeFrame
import com.optimint.sandbox.optibeam.OptiBeamTransferPacket
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class AirplaneModeTransferInstrumentedTest {

    private fun renderFrameForCamera(
        frame: OptiBeamLatticeFrame,
        angleDeg: Float
    ): Triple<IntArray, Int, Int> {
        val imgW = 280
        val imgH = 210
        val centerX = 140f
        val centerY = 105f
        val gridSizePx = 112f
        val raster = IntArray(imgW * imgH) { 0x1E293B }
        val rad = Math.toRadians(angleDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val borderUV = 4f / gridSizePx
        val n = OptiBeamCodec.GRID_SIZE

        for (py in 0 until imgH) {
            for (px in 0 until imgW) {
                val dx = (px + 0.5f) - centerX
                val dy = (py + 0.5f) - centerY
                val u = (dx * cosA + dy * sinA) / gridSizePx + 0.5f
                val v = (-dx * sinA + dy * cosA) / gridSizePx + 0.5f
                if (u in -0.14f..1.14f && v in -0.14f..1.28f) {
                    var c = 0xFFFFFF
                    if (u in -borderUV..(1f + borderUV) && v in -borderUV..(1f + borderUV)) {
                        c = if (u < 0f || u >= 1f || v < 0f || v >= 1f) {
                            0x0F172A
                        } else {
                            val col = (u * n).toInt().coerceIn(0, n - 1)
                            val row = (v * n).toInt().coerceIn(0, n - 1)
                            frame.cellsRgb[row][col]
                        }
                    } else if (u in 0f..1f && v in 1.07f..1.16f) {
                        c = when ((u * 4f).toInt().coerceIn(0, 3)) {
                            0 -> 0xFF0000
                            1 -> 0x00FF00
                            2 -> 0x0000FF
                            else -> 0xFFFFFF
                        }
                    }
                    raster[py * imgW + px] = c
                }
            }
        }
        return Triple(raster, imgW, imgH)
    }

    @Test
    fun endToEndSendAndReceiveUpdatesBothBalancesInAirplaneMode() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val senderDb = Room.inMemoryDatabaseBuilder(ctx, OptiMintDatabase::class.java).build()
        val receiverDb = Room.inMemoryDatabaseBuilder(ctx, OptiMintDatabase::class.java).build()
        try {
            val senderDao = senderDb.dao()
            val receiverDao = receiverDb.dao()
            val senderId = "holder-sender11"
            val receiverId = "holder-f9dd6c71"

            senderDao.seedInitialDemoPortfolioIfEmpty(senderId)
            receiverDao.seedInitialDemoPortfolioIfEmpty(receiverId)
            assertEquals(4850, senderDao.countUnspentLeaves(senderId))
            assertEquals(4850, receiverDao.countUnspentLeaves(receiverId))

            // 1. Receiver generates 1-frame Receive QR; Sender decodes Receiver's identity
            val rxFrames = OptiBeamCodec.encodeReceiveIdentityFrames("holder.f9dd6c71@optimint", receiverId)
            assertEquals(1, rxFrames.size)
            val (rxImg, rxW, rxH) = renderFrameForCamera(rxFrames[0], 19f)
            val rxDecoded = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(rxImg, rxW, rxH)
            assertNotNull("Receive QR failed to decode", rxDecoded.frameBytes)
            val identityPayload = OptiBeamCodec.decodeReassembledPayload(
                OptiBeamCodec.reassembleSlices(mapOf(0 to rxDecoded.frameBytes!!), 1)
            )
            assertTrue(identityPayload is OptiBeamDecodedPayload.ReceiveIdentity)
            val scannedReceiver = (identityPayload as OptiBeamDecodedPayload.ReceiveIdentity).identity
            assertEquals(receiverId, scannedReceiver.holderId)

            // 2. Sender pays ₹150 using AndroidKeyStore ECDSA P-256 + atomic leaf burn
            val leavesToSend = senderDao.getUnspentLeaves(senderId, 150)
            assertEquals(150, leavesToSend.size)
            val packet = OptiBeamCodec.buildSignedTransferPacket(leavesToSend, 150, scannedReceiver.holderId)
            val burnOut = senderDao.burnNoncesAtomically(
                holderId = senderId,
                voucherId = packet.voucherId,
                nonces = leavesToSend.map { it.nonce },
                amountInr = 150,
                hopChain = packet.hopChain,
                isIncomingTransfer = false,
                note = "Paid ${scannedReceiver.upiId}"
            )
            assertTrue(burnOut is AtomicBurnResult.Success)
            assertEquals(4700, senderDao.countUnspentLeaves(senderId))

            // 3. Encode compact 14x14 transfer frames (<= 6 frames) and decode every slice via detector
            val txFrames = OptiBeamCodec.encodePacketToFrames(packet)
            assertTrue("Expected <= 6 frames, got ${txFrames.size}", txFrames.size <= 6)
            val angles = floatArrayOf(0f, 17f, -21f, 90f, 180f, 270f)
            val sliceMap = HashMap<Int, ByteArray>()
            txFrames.forEachIndexed { idx, frame ->
                val (img, w, h) = renderFrameForCamera(frame, angles[idx % angles.size])
                val out = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(img, w, h)
                assertNotNull("Tx slice $idx failed", out.frameBytes)
                sliceMap[idx] = out.frameBytes!!
            }

            // 4. Receiver verifies ECDSA P-256 signature and settles +₹150 atomically in Room
            val rawTx = OptiBeamCodec.reassembleSlices(sliceMap, txFrames.size)
            val decodedTx = OptiBeamCodec.decodeReassembledPayload(rawTx)
            assertTrue(decodedTx is OptiBeamDecodedPayload.Transfer)
            val verifiedPacket: OptiBeamTransferPacket = (decodedTx as OptiBeamDecodedPayload.Transfer).packet
            assertEquals(150, verifiedPacket.amountInr)
            assertTrue("ECDSA P-256 verification failed", OptiBeamCodec.verifyTransferPacket(verifiedPacket))

            val rxResult = receiverDao.ingestIncomingTransferAtomically(
                holderId = receiverId,
                voucherId = verifiedPacket.voucherId,
                primaryNonce = verifiedPacket.primaryNonce,
                replayCheckNonces = verifiedPacket.leafNonces,
                amountInr = verifiedPacket.amountInr,
                hopChain = verifiedPacket.hopChain + receiverId,
                merkleRoot = verifiedPacket.merkleRoot,
                merkleProofJson = "[]",
                issuerSignature = verifiedPacket.signature,
                issuerPublicKeyPem = verifiedPacket.signerPublicKeyPem,
                note = "Received ₹150 via QR scan"
            )
            assertTrue(rxResult is AtomicBurnResult.Success)
            assertEquals(5000, receiverDao.countUnspentLeaves(receiverId))

            // 5. Re-scanning the exact same transfer packet is blocked by anti-replay and keeps balance at 5000
            val replay = receiverDao.ingestIncomingTransferAtomically(
                holderId = receiverId,
                voucherId = verifiedPacket.voucherId,
                primaryNonce = verifiedPacket.primaryNonce,
                replayCheckNonces = verifiedPacket.leafNonces,
                amountInr = verifiedPacket.amountInr,
                hopChain = verifiedPacket.hopChain + receiverId,
                merkleRoot = verifiedPacket.merkleRoot,
                merkleProofJson = "[]",
                issuerSignature = verifiedPacket.signature,
                issuerPublicKeyPem = verifiedPacket.signerPublicKeyPem,
                note = "Duplicate replay"
            )
            assertTrue(replay is AtomicBurnResult.ReplayBlocked)
            assertEquals(5000, receiverDao.countUnspentLeaves(receiverId))

            // 6. Verify arbitrary amounts (₹1, ₹37, ₹1234 > 450 chunk size) credit exact amounts on receiver side
            var expectedSender = 4700
            var expectedReceiver = 5000
            for (amt in listOf(1, 37, 1234)) {
                val leaves = senderDao.getUnspentLeaves(senderId, amt)
                assertEquals(amt, leaves.size)
                val pkt = OptiBeamCodec.buildSignedTransferPacket(leaves, amt, receiverId)
                val bOut = senderDao.burnNoncesAtomically(
                    holderId = senderId,
                    voucherId = pkt.voucherId,
                    nonces = leaves.map { it.nonce },
                    amountInr = amt,
                    hopChain = pkt.hopChain,
                    isIncomingTransfer = false,
                    note = "Paid ₹$amt"
                )
                assertTrue(bOut is AtomicBurnResult.Success)
                expectedSender -= amt
                assertEquals(expectedSender, senderDao.countUnspentLeaves(senderId))

                val frames = OptiBeamCodec.encodePacketToFrames(pkt)
                val sMap = HashMap<Int, ByteArray>()
                frames.forEachIndexed { idx, frame ->
                    val (img, w, h) = renderFrameForCamera(frame, angles[idx % angles.size])
                    val out = OptiBeamGridDetector.detectAndDecodeFromRgbRaster(img, w, h)
                    assertNotNull("Amount $amt slice $idx failed", out.frameBytes)
                    sMap[idx] = out.frameBytes!!
                }
                val raw = OptiBeamCodec.reassembleSlices(sMap, frames.size)
                val dec = OptiBeamCodec.decodeReassembledPayload(raw) as OptiBeamDecodedPayload.Transfer
                assertEquals(amt, dec.packet.amountInr)
                assertTrue(OptiBeamCodec.verifyTransferPacket(dec.packet))

                val rxOut = receiverDao.ingestIncomingTransferAtomically(
                    holderId = receiverId,
                    voucherId = dec.packet.voucherId,
                    primaryNonce = dec.packet.primaryNonce,
                    replayCheckNonces = dec.packet.leafNonces,
                    amountInr = dec.packet.amountInr,
                    hopChain = dec.packet.hopChain + receiverId,
                    merkleRoot = dec.packet.merkleRoot,
                    merkleProofJson = "[]",
                    issuerSignature = dec.packet.signature,
                    issuerPublicKeyPem = dec.packet.signerPublicKeyPem,
                    note = "Received ₹$amt"
                )
                assertTrue(rxOut is AtomicBurnResult.Success)
                expectedReceiver += amt
                assertEquals(expectedReceiver, receiverDao.countUnspentLeaves(receiverId))
            }
            assertEquals(3428, expectedSender)
            assertEquals(6272, expectedReceiver)
        } finally {
            senderDb.close()
            receiverDb.close()
        }
    }
}
