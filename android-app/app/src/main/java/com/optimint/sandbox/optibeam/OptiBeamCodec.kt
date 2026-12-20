package com.optimint.sandbox.optibeam

import com.optimint.sandbox.crypto.TeeKeystoreVault
import com.optimint.sandbox.data.MintedLeafEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64

data class OptiBeamReceiveIdentity(
    val holderId: String,
    val upiId: String
)

sealed interface OptiBeamDecodedPayload {
    data class ReceiveIdentity(val identity: OptiBeamReceiveIdentity) : OptiBeamDecodedPayload
    data class Transfer(val packet: OptiBeamTransferPacket) : OptiBeamDecodedPayload
}

data class OptiBeamTransferPacket(
    val voucherId: String,
    val primaryNonce: String,
    val leafNonces: List<String>,
    val amountInr: Int,
    val hopChain: List<String>,
    val merkleRoot: String,
    val leafHashes: List<String>,
    val merkleProof: List<String>,
    val signerPublicKeyPem: String,
    val signature: String
) {
    fun toCompactJsonBytes(): ByteArray {
        val compactBin = tryEncodeCompactBinaryV2()
        if (compactBin != null) return compactBin
        val obj = JSONObject()
            .put("v", 1)
            .put("vid", voucherId)
            .put("n", primaryNonce)
            .put("ln", JSONArray(leafNonces))
            .put("amt", amountInr)
            .put("hops", JSONArray(hopChain))
            .put("mr", merkleRoot)
            .put("lh", JSONArray(leafHashes))
            .put("mp", JSONArray(merkleProof))
            .put("pk", signerPublicKeyPem)
            .put("sig", signature)
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    private fun tryEncodeCompactBinaryV2(): ByteArray? {
        if (!signerPublicKeyPem.contains("BEGIN PUBLIC KEY") || merkleProof.isNotEmpty()) return null
        val pemBody = signerPublicKeyPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace("\\s".toRegex(), "")
        val derKey = runCatching { Base64.getDecoder().decode(pemBody) }.getOrNull() ?: return null
        val sigBytes = runCatching { Base64.getDecoder().decode(signature) }.getOrNull() ?: return null
        val mrBytes = hexToBytesOrNull(merkleRoot) ?: return null
        val lhBytes = hexToBytesOrNull(leafHashes.firstOrNull().orEmpty()) ?: return null
        if (mrBytes.size != 32 || lhBytes.size != 32) return null

        val keyPayload = if (derKey.size == 91 && derKey.copyOf(P256_SPKI_PREFIX.size).contentEquals(P256_SPKI_PREFIX)) {
            derKey.copyOfRange(P256_SPKI_PREFIX.size, 91) // 65-byte uncompressed EC point
        } else {
            derKey
        }

        val baos = ByteArrayOutputStream()
        fun writeShortStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            baos.write(b.size.coerceIn(0, 255))
            baos.write(b, 0, b.size.coerceIn(0, 255))
        }
        baos.write(0x02) // Binary v2 magic
        writeShortStr(voucherId)
        writeShortStr(primaryNonce)
        baos.write((amountInr ushr 8) and 0xFF)
        baos.write(amountInr and 0xFF)
        baos.write(hopChain.size.coerceIn(0, 15))
        hopChain.take(15).forEach { writeShortStr(it) }
        baos.write(mrBytes)
        baos.write(lhBytes)
        baos.write(keyPayload.size.coerceIn(0, 255))
        baos.write(keyPayload)
        baos.write(sigBytes.size.coerceIn(0, 255))
        baos.write(sigBytes)
        return baos.toByteArray()
    }

    companion object {
        private val P256_SPKI_PREFIX = byteArrayOf(
            0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, 0x86.toByte(),
            0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01, 0x06, 0x08, 0x2A,
            0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07,
            0x03, 0x42, 0x00
        )

        private fun hexToBytesOrNull(hex: String): ByteArray? {
            if (hex.length % 2 != 0 || hex.isEmpty()) return null
            return runCatching {
                ByteArray(hex.length / 2) { i ->
                    hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }
            }.getOrNull()
        }

        private fun bytesToHex(bytes: ByteArray): String =
            bytes.joinToString("") { "%02x".format(it) }

        fun fromBytes(bytes: ByteArray): OptiBeamTransferPacket {
            if (bytes.isNotEmpty() && bytes[0] == 0x02.toByte()) {
                return fromCompactBinaryV2(bytes)
            }
            val obj = JSONObject(String(bytes, Charsets.UTF_8))
            val hopsArr = obj.getJSONArray("hops")
            val hops = List(hopsArr.length()) { idx -> hopsArr.getString(idx) }
            val lnArr = obj.getJSONArray("ln")
            val leafNonces = List(lnArr.length()) { idx -> lnArr.getString(idx) }
            val lhArr = obj.getJSONArray("lh")
            val leafHashes = List(lhArr.length()) { idx -> lhArr.getString(idx) }
            val mpArr = obj.optJSONArray("mp") ?: JSONArray()
            val merkleProof = List(mpArr.length()) { idx -> mpArr.getString(idx) }
            return OptiBeamTransferPacket(
                voucherId = obj.getString("vid"),
                primaryNonce = obj.getString("n"),
                leafNonces = leafNonces,
                amountInr = obj.getInt("amt"),
                hopChain = hops,
                merkleRoot = obj.getString("mr"),
                leafHashes = leafHashes,
                merkleProof = merkleProof,
                signerPublicKeyPem = obj.getString("pk"),
                signature = obj.getString("sig")
            )
        }

        private fun fromCompactBinaryV2(bytes: ByteArray): OptiBeamTransferPacket {
            var pos = 1 // skip 0x02
            fun readByte(): Int = bytes[pos++].toInt() and 0xFF
            fun readShortStr(): String {
                val len = readByte()
                val s = String(bytes, pos, len, Charsets.UTF_8)
                pos += len
                return s
            }
            fun readFixedBytes(len: Int): ByteArray {
                val out = bytes.copyOfRange(pos, pos + len)
                pos += len
                return out
            }
            val voucherId = readShortStr()
            val primaryNonce = readShortStr()
            val amountInr = (readByte() shl 8) or readByte()
            val hopCount = readByte()
            val hops = List(hopCount) { readShortStr() }
            val mrHex = bytesToHex(readFixedBytes(32))
            val lhHex = bytesToHex(readFixedBytes(32))
            val keyLen = readByte()
            val keyBytes = readFixedBytes(keyLen)
            val fullDer = if (keyBytes.size == 65) P256_SPKI_PREFIX + keyBytes else keyBytes
            val keyB64 = Base64.getEncoder().encodeToString(fullDer)
            val pubPem = "-----BEGIN PUBLIC KEY-----\n$keyB64\n-----END PUBLIC KEY-----"
            val sigLen = readByte()
            val sigBytes = readFixedBytes(sigLen)
            val sigB64 = Base64.getEncoder().encodeToString(sigBytes)
            return OptiBeamTransferPacket(
                voucherId = voucherId,
                primaryNonce = primaryNonce,
                leafNonces = listOf(primaryNonce),
                amountInr = amountInr,
                hopChain = hops,
                merkleRoot = mrHex,
                leafHashes = listOf(lhHex),
                merkleProof = emptyList(),
                signerPublicKeyPem = pubPem,
                signature = sigB64
            )
        }
    }
}

data class OptiBeamLatticeFrame(
    val frameIndex: Int,
    val totalFrames: Int,
    val cellsRgb: Array<IntArray> // 14x14 packed 0xRRGGBB colors
) {
    override fun equals(other: Any?): Boolean =
        other is OptiBeamLatticeFrame &&
            frameIndex == other.frameIndex &&
            totalFrames == other.totalFrames &&
            cellsRgb.contentDeepEquals(other.cellsRgb)

    override fun hashCode(): Int {
        var result = 31 * frameIndex + totalFrames
        result = 31 * result + cellsRgb.contentDeepHashCode()
        return result
    }
}

object OptiBeamCodec {

    const val GRID_SIZE = 14
    private const val PAYLOAD_SLICE_BYTES = 63
    private const val FRAME_BYTES = 67 // [idx(1), total(1), slice(63), crc16(2)]

    // 4 corner finder anchors + Row 0 calibration strip (dark ref + R,G,B,W)
    private val RESERVED_ROW0 = (0 until GRID_SIZE).toSet()

    fun isDataCell(row: Int, col: Int): Boolean {
        if (row == 0 && col in RESERVED_ROW0) return false
        if (row == GRID_SIZE - 1 && (col == 0 || col == GRID_SIZE - 1)) return false
        return true
    }

    fun buildSignedTransferPacket(
        leaves: List<MintedLeafEntity>,
        amountInr: Int,
        hopLabel: String
    ): OptiBeamTransferPacket {
        require(leaves.isNotEmpty()) { "No unspent leaves available" }
        require(amountInr in 1..leaves.size) { "Amount exceeds unspent leaves" }
        val selected = leaves.take(amountInr)
        val first = selected.first()
        val priorHopsArr = runCatching { JSONArray(first.hopChainJson) }.getOrNull()
        val priorHops = if (priorHopsArr != null && priorHopsArr.length() > 0) {
            List(priorHopsArr.length()) { idx -> priorHopsArr.getString(idx) }
        } else {
            listOf(first.holderId)
        }
        val parsedHops = hopLabel.split("->", ",", ">")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parsedHops.isEmpty()) {
            throw IllegalArgumentException("Enter a recipient or hop label")
        }
        val hopChain = priorHops + parsedHops
        require(hopChain.size <= TeeKeystoreVault.MAX_HOP_LIMIT) {
            "Hop chain length ${hopChain.size} exceeds max limit ${TeeKeystoreVault.MAX_HOP_LIMIT}"
        }
        val proofArr = runCatching { JSONArray(first.merkleProofJson) }.getOrNull()
        val merkleProof = if (proofArr != null) {
            List(proofArr.length()) { idx -> proofArr.getString(idx) }
        } else {
            emptyList()
        }
        val signingPayload = TeeKeystoreVault.transferSigningPayload(
            voucherId = first.voucherId,
            nonce = first.nonce,
            hopChain = hopChain,
            amountInr = amountInr
        )
        val sig = TeeKeystoreVault.signCanonicalPayload(signingPayload)
        val signatureNonces = if (selected.size <= 16) {
            selected.map { it.nonce }
        } else {
            listOf(first.nonce)
        }
        val compactLeafHashes = if (selected.size <= 4) {
            selected.map { it.leafHash }
        } else {
            listOf(first.leafHash)
        }
        return OptiBeamTransferPacket(
            voucherId = first.voucherId,
            primaryNonce = first.nonce,
            leafNonces = signatureNonces,
            amountInr = amountInr,
            hopChain = hopChain,
            merkleRoot = first.merkleRoot,
            leafHashes = compactLeafHashes,
            merkleProof = merkleProof,
            signerPublicKeyPem = TeeKeystoreVault.getHolderPublicKeyPem(),
            signature = sig
        )
    }

    fun verifyTransferPacket(packet: OptiBeamTransferPacket): Boolean {
        if (packet.hopChain.isEmpty() || packet.hopChain.size > TeeKeystoreVault.MAX_HOP_LIMIT) {
            return false
        }
        if (packet.leafNonces.isEmpty() || packet.leafHashes.isEmpty() || packet.amountInr < 1) {
            return false
        }
        if (packet.merkleProof.isNotEmpty()) {
            val merkleValid = TeeKeystoreVault.verifyMerkleProof(
                leafHashHex = packet.leafHashes.first(),
                proofSteps = packet.merkleProof,
                expectedRootHex = packet.merkleRoot
            )
            if (!merkleValid) return false
        }
        val payload = TeeKeystoreVault.transferSigningPayload(
            voucherId = packet.voucherId,
            nonce = packet.primaryNonce,
            hopChain = packet.hopChain,
            amountInr = packet.amountInr
        )
        return TeeKeystoreVault.verifySignature(
            payload = payload,
            signatureBase64 = packet.signature,
            publicKeyPem = packet.signerPublicKeyPem
        )
    }

    fun crc16Ccitt(bytes: ByteArray, length: Int = bytes.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            crc = crc xor ((bytes[i].toInt() and 0xFF) shl 8)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc and 0xFFFF
    }

    fun encodeReceiveIdentityFrames(upiId: String, holderId: String): List<OptiBeamLatticeFrame> {
        val compactTag = holderId.removePrefix("holder-").ifBlank {
            upiId.substringBefore("@").ifBlank { "optimint" }
        }.take(14).toByteArray(Charsets.UTF_8)
        val frameBuf = ByteArray(FRAME_BYTES)
        frameBuf[0] = 0
        frameBuf[1] = 1
        frameBuf[2] = 0x52.toByte() // 'R' = Receive identity code
        frameBuf[3] = compactTag.size.toByte()
        val copyLen = compactTag.size.coerceAtMost(PAYLOAD_SLICE_BYTES - 2)
        System.arraycopy(compactTag, 0, frameBuf, 4, copyLen)
        // Whiten payload bytes [2..FRAME_BYTES-3] so zero-padded tails never produce black voids
        whitenSlicePayload(frameBuf)
        val crc = crc16Ccitt(frameBuf, FRAME_BYTES - 2)
        frameBuf[FRAME_BYTES - 2] = ((crc ushr 8) and 0xFF).toByte()
        frameBuf[FRAME_BYTES - 1] = (crc and 0xFF).toByte()
        return listOf(OptiBeamLatticeFrame(0, 1, mapBytesTo8x8Rgb(frameBuf)))
    }

    fun decodeReassembledPayload(bytes: ByteArray): OptiBeamDecodedPayload {
        if (bytes.size >= 2 && bytes[0] == 0x52.toByte()) {
            val tagLen = (bytes[1].toInt() and 0xFF).coerceIn(1, (bytes.size - 2).coerceAtLeast(1))
            val tag = String(bytes, 2, tagLen, Charsets.UTF_8).trim()
            val fullHolder = if (tag.startsWith("holder-")) tag else "holder-$tag"
            val upi = "${fullHolder.replace("-", ".")}@optimint"
            return OptiBeamDecodedPayload.ReceiveIdentity(OptiBeamReceiveIdentity(fullHolder, upi))
        }
        return OptiBeamDecodedPayload.Transfer(OptiBeamTransferPacket.fromBytes(bytes))
    }

    fun encodePacketToFrames(packet: OptiBeamTransferPacket): List<OptiBeamLatticeFrame> {
        val raw = packet.toCompactJsonBytes()
        val isBinaryV2 = raw.isNotEmpty() && raw[0] == 0x02.toByte()
        val totalFrames = ((raw.size + PAYLOAD_SLICE_BYTES - 1) / PAYLOAD_SLICE_BYTES).coerceAtLeast(1)
        require(totalFrames <= 255) { "Transfer packet too large for single OptiBeam sequence" }

        val frames = ArrayList<OptiBeamLatticeFrame>(totalFrames)
        for (idx in 0 until totalFrames) {
            val frameBuf = ByteArray(FRAME_BYTES)
            frameBuf[0] = idx.toByte()
            frameBuf[1] = totalFrames.toByte()
            val start = idx * PAYLOAD_SLICE_BYTES
            val copyLen = minOf(PAYLOAD_SLICE_BYTES, raw.size - start).coerceAtLeast(0)
            if (copyLen > 0) {
                System.arraycopy(raw, start, frameBuf, 2, copyLen)
            }
            if (isBinaryV2 && copyLen < PAYLOAD_SLICE_BYTES) {
                for (i in (2 + copyLen) until (FRAME_BYTES - 2)) {
                    frameBuf[i] = if (i % 2 == 0) 0x5A.toByte() else 0xA5.toByte()
                }
            }
            whitenSlicePayload(frameBuf)
            val crc = crc16Ccitt(frameBuf, FRAME_BYTES - 2)
            frameBuf[FRAME_BYTES - 2] = ((crc ushr 8) and 0xFF).toByte()
            frameBuf[FRAME_BYTES - 1] = (crc and 0xFF).toByte()

            frames.add(OptiBeamLatticeFrame(idx, totalFrames, mapBytesTo8x8Rgb(frameBuf)))
        }
        return frames
    }

    private fun mapBytesTo8x8Rgb(frameBytes: ByteArray): Array<IntArray> {
        val grid = Array(GRID_SIZE) { IntArray(GRID_SIZE) }
        val last = GRID_SIZE - 1
        // 4 corner finder anchors
        grid[0][0] = 0xFFFFFF // White corner anchor
        grid[0][last] = 0x00FFFF // Cyan corner anchor
        grid[last][0] = 0xFF00FF // Magenta corner anchor
        grid[last][last] = 0xFFFF00 // Yellow corner anchor

        // Row 0 dynamic RGBW calibration strip + dark references
        grid[0][1] = 0x000000 // Dark reference
        grid[0][2] = 0xFF0000 // Red calibration
        grid[0][3] = 0x00FF00 // Green calibration
        grid[0][4] = 0x0000FF // Blue calibration
        grid[0][5] = 0xFFFFFF // White calibration
        grid[0][6] = 0x000000 // Dark reference
        for (col in 7 until last) {
            grid[0][col] = when ((col - 7) % 5) {
                0 -> 0xFF0000
                1 -> 0x00FF00
                2 -> 0x0000FF
                3 -> 0xFFFFFF
                else -> 0x000000
            }
        }

        var bitCursor = 0
        val totalBits = frameBytes.size * 8

        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                if (!isDataCell(r, c)) continue
                val b0 = readBit(frameBytes, bitCursor++, totalBits)
                val b1 = readBit(frameBytes, bitCursor++, totalBits)
                val b2 = readBit(frameBytes, bitCursor++, totalBits)
                val red = if (b0 == 1) 255 else 0
                val green = if (b1 == 1) 255 else 0
                val blue = if (b2 == 1) 255 else 0
                grid[r][c] = (red shl 16) or (green shl 8) or blue
            }
        }
        return grid
    }

    fun decode8x8RgbToFrameBytes(
        sampledRgb: Array<IntArray>,
        threshR: Int,
        threshG: Int,
        threshB: Int
    ): ByteArray? {
        val out = ByteArray(FRAME_BYTES)
        var bitCursor = 0
        val totalBits = FRAME_BYTES * 8

        for (r in 0 until GRID_SIZE) {
            for (c in 0 until GRID_SIZE) {
                if (!isDataCell(r, c)) continue
                val rgb = sampledRgb[r][c]
                val red = (rgb ushr 16) and 0xFF
                val green = (rgb ushr 8) and 0xFF
                val blue = rgb and 0xFF
                val b0 = if (red >= threshR) 1 else 0
                val b1 = if (green >= threshG) 1 else 0
                val b2 = if (blue >= threshB) 1 else 0
                writeBit(out, bitCursor++, totalBits, b0)
                writeBit(out, bitCursor++, totalBits, b1)
                writeBit(out, bitCursor++, totalBits, b2)
            }
        }
        val expectedCrc = ((out[FRAME_BYTES - 2].toInt() and 0xFF) shl 8) or (out[FRAME_BYTES - 1].toInt() and 0xFF)
        val actualCrc = crc16Ccitt(out, FRAME_BYTES - 2)
        if (expectedCrc != actualCrc) return null
        whitenSlicePayload(out)
        return out
    }

    private fun whitenSlicePayload(frameBuf: ByteArray) {
        for (i in 2 until (FRAME_BYTES - 2)) {
            val mask = (((i - 2) * 73 + 0x5A) and 0xFF)
            frameBuf[i] = ((frameBuf[i].toInt() and 0xFF) xor mask).toByte()
        }
    }

    fun reassembleSlices(frameMap: Map<Int, ByteArray>, totalFrames: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        for (idx in 0 until totalFrames) {
            val buf = frameMap[idx] ?: error("Missing frame $idx")
            baos.write(buf, 2, PAYLOAD_SLICE_BYTES)
        }
        val raw = baos.toByteArray()
        if (raw.isNotEmpty() && (raw[0] == 0x02.toByte() || raw[0] == 0x52.toByte())) {
            return raw
        }
        var end = raw.size
        while (end > 0 && raw[end - 1].toInt() == 0) {
            end--
        }
        return raw.copyOf(end)
    }

    private fun readBit(buf: ByteArray, bitIdx: Int, totalBits: Int): Int {
        if (bitIdx >= totalBits) return 0
        val byteIdx = bitIdx / 8
        val bitInByte = 7 - (bitIdx % 8)
        return (buf[byteIdx].toInt() ushr bitInByte) and 1
    }

    private fun writeBit(buf: ByteArray, bitIdx: Int, totalBits: Int, bit: Int) {
        if (bitIdx >= totalBits || bit == 0) return
        val byteIdx = bitIdx / 8
        val bitInByte = 7 - (bitIdx % 8)
        buf[byteIdx] = (buf[byteIdx].toInt() or (1 shl bitInByte)).toByte()
    }
}
