package com.optimint.sandbox.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec

object TeeKeystoreVault {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val HOLDER_KEY_ALIAS = "optimint_holder_p256_v1"
    private const val ECDSA_ALG = "SHA256withECDSA"
    const val MAX_HOP_LIMIT = 5
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    private fun bytesToHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    @Synchronized
    fun ensureHolderKeyPair(): KeyStore.PrivateKeyEntry {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getEntry(HOLDER_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
        if (existing != null) return existing

        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            HOLDER_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        kpg.initialize(spec)
        kpg.generateKeyPair()
        return ks.getEntry(HOLDER_KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
    }

    fun getHolderPrivateKey(): PrivateKey = ensureHolderKeyPair().privateKey

    fun getHolderPublicKey(): PublicKey = ensureHolderKeyPair().certificate.publicKey

    fun getHolderPublicKeyPem(): String {
        val encoded = Base64.encodeToString(getHolderPublicKey().encoded, Base64.NO_WRAP)
        val wrapped = encoded.chunked(64).joinToString("\n")
        return "-----BEGIN PUBLIC KEY-----\n$wrapped\n-----END PUBLIC KEY-----\n"
    }

    fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return bytesToHex(digest)
    }

    fun computeNonceHash(nonce: String): String {
        require(nonce.isNotBlank()) { "nonce must be non-empty" }
        return sha256Hex(nonce.trim())
    }

    fun computeLeafHash(voucherId: String, index: Int, nonce: String, amountInr: Int = 1): String {
        return sha256Hex("$voucherId|$index|$amountInr|$nonce")
    }

    fun buildMerkleRoot(leafHashes: List<String>): String {
        require(leafHashes.isNotEmpty()) { "Cannot compute Merkle root for empty leaf list" }
        val md = MessageDigest.getInstance("SHA-256")
        var level = leafHashes.map { hexToBytes(it) }
        while (level.size > 1) {
            val padded = if (level.size % 2 == 1) level + listOf(level.last()) else level
            val next = ArrayList<ByteArray>(padded.size / 2)
            for (i in padded.indices step 2) {
                md.reset()
                md.update(padded[i])
                md.update(padded[i + 1])
                next.add(md.digest())
            }
            level = next
        }
        return bytesToHex(level[0])
    }

    /**
     * Build binary SHA-256 Merkle inclusion proof for [targetIndex] in [leafHashes].
     * Each entry is encoded as "L:<hex>" or "R:<hex>" indicating sibling position.
     */
    fun buildMerkleProof(leafHashes: List<String>, targetIndex: Int): List<String> {
        if (leafHashes.size <= 1) return emptyList()
        val md = MessageDigest.getInstance("SHA-256")
        var idx = targetIndex.coerceIn(0, leafHashes.lastIndex)
        var level = leafHashes.map { hexToBytes(it) }
        val proof = ArrayList<String>()
        while (level.size > 1) {
            val padded = if (level.size % 2 == 1) level + listOf(level.last()) else level
            val isRightNode = (idx % 2 == 1)
            val siblingIdx = if (isRightNode) idx - 1 else idx + 1
            val side = if (isRightNode) "L" else "R"
            val siblingHex = bytesToHex(padded[siblingIdx])
            proof.add("$side:$siblingHex")

            val next = ArrayList<ByteArray>(padded.size / 2)
            for (i in padded.indices step 2) {
                md.reset()
                md.update(padded[i])
                md.update(padded[i + 1])
                next.add(md.digest())
            }
            level = next
            idx /= 2
        }
        return proof
    }

    fun verifyMerkleProof(
        leafHashHex: String,
        proofSteps: List<String>,
        expectedRootHex: String
    ): Boolean {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            var current = hexToBytes(leafHashHex)
            for (step in proofSteps) {
                val parts = step.split(":", limit = 2)
                if (parts.size != 2) return false
                val sibling = hexToBytes(parts[1])
                md.reset()
                if (parts[0] == "L") {
                    md.update(sibling)
                    md.update(current)
                } else {
                    md.update(current)
                    md.update(sibling)
                }
                current = md.digest()
            }
            bytesToHex(current).equals(expectedRootHex.trim(), ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    fun canonicalJsonBytes(value: Any?): ByteArray =
        canonicalJsonString(value).toByteArray(Charsets.UTF_8)

    fun canonicalJsonString(value: Any?): String = when (value) {
        null -> "null"
        is Boolean, is Number -> value.toString()
        is String -> JSONObject.quote(value)
        is Map<*, *> -> {
            val entries = value.entries
                .sortedBy { it.key.toString() }
                .joinToString(",") { "${JSONObject.quote(it.key.toString())}:${canonicalJsonString(it.value)}" }
            "{$entries}"
        }
        is List<*> -> {
            val items = value.joinToString(",") { canonicalJsonString(it) }
            "[$items]"
        }
        is JSONObject -> {
            val map = linkedMapOf<String, Any?>()
            value.keys().asSequence().sorted().forEach { k -> map[k] = value.get(k) }
            canonicalJsonString(map)
        }
        is JSONArray -> {
            val list = (0 until value.length()).map { value.get(it) }
            canonicalJsonString(list)
        }
        else -> JSONObject.quote(value.toString())
    }

    fun signCanonicalPayload(payload: Map<String, Any?>): String {
        val signature = Signature.getInstance(ECDSA_ALG).apply {
            initSign(getHolderPrivateKey())
            update(canonicalJsonBytes(payload))
        }
        return Base64.encodeToString(signature.sign(), Base64.NO_WRAP)
    }

    fun verifySignature(
        payload: Map<String, Any?>,
        signatureBase64: String,
        publicKeyPem: String? = null
    ): Boolean {
        if (signatureBase64.isBlank()) return false
        return try {
            val sigBytes = Base64.decode(signatureBase64.trim(), Base64.DEFAULT)
            val pubKey: PublicKey = if (!publicKeyPem.isNullOrBlank()) {
                parsePemPublicKey(publicKeyPem)
            } else {
                getHolderPublicKey()
            }
            val verifier = Signature.getInstance(ECDSA_ALG).apply {
                initVerify(pubKey)
                update(canonicalJsonBytes(payload))
            }
            verifier.verify(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    fun transferSigningPayload(
        voucherId: String,
        nonce: String,
        hopChain: List<String>,
        amountInr: Int
    ): Map<String, Any?> = mapOf(
        "voucher_id" to voucherId,
        "nonce" to nonce,
        "hop_chain" to hopChain,
        "amount_inr" to amountInr
    )

    fun consentSigningPayload(
        holderId: String,
        cachedBalanceInr: Int,
        idleDays: Int,
        protectedPrincipalFloor: Int,
        proposedSweepInr: Int,
        liquidityPreference: String,
        payoutPreference: String
    ): Map<String, Any?> = mapOf(
        "holder_id" to holderId,
        "cached_balance_inr" to cachedBalanceInr,
        "idle_days" to idleDays,
        "protected_principal_floor" to protectedPrincipalFloor,
        "proposed_sweep_inr" to proposedSweepInr,
        "liquidity_preference" to liquidityPreference,
        "payout_preference" to payoutPreference,
        "sandbox_mode" to true
    )

    private fun parsePemPublicKey(pem: String): PublicKey {
        val cleaned = pem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace("\\s+".toRegex(), "")
        val der = Base64.decode(cleaned, Base64.DEFAULT)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Invalid hex string" }
        return ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }
}
