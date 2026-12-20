package com.optimint.sandbox.network

import com.optimint.sandbox.data.DueBillEntity
import com.optimint.sandbox.data.MintedLeafEntity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ApiCallResult(
    val httpCode: Int,
    val body: JSONObject
) {
    val isSuccessful: Boolean get() = httpCode in 200..299
}

data class CloudStateSnapshot(
    val activeLeafBalanceInr: Int,
    val mintedTotalInr: Int,
    val spentTotalInr: Int,
    val blockedReplayCount: Int,
    val protectedPrincipalFloorInr: Int,
    val totalSweptSimulatedInr: Int,
    val dueBills: List<DueBillEntity>,
    val rawJson: JSONObject
)

class OptiMintApiClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun mintLeaves(baseUrl: String, holderId: String, amountInr: Int): Pair<List<MintedLeafEntity>, JSONObject> {
        val payload = JSONObject()
            .put("holder_id", holderId)
            .put("amount_inr", amountInr)
        val res = postJson("$baseUrl/mint", payload)
        if (!res.isSuccessful) {
            throw IllegalStateException("Mint failed (${res.httpCode}): ${res.body.optString("message")}")
        }
        val voucher = res.body.getJSONObject("voucher")
        val voucherId = voucher.getString("voucher_id")
        val merkleRoot = voucher.getString("merkle_root")
        val issuerSig = voucher.getString("issuer_signature")
        val issuerPub = voucher.getString("issuer_public_key_pem")
        val leavesArr = voucher.getJSONArray("leaves")
        val now = System.currentTimeMillis()
        val leafHashes = List(leavesArr.length()) { idx ->
            leavesArr.getJSONObject(idx).getString("leaf_hash")
        }
        val initialHopsJson = JSONArray(listOf(holderId)).toString()
        val entities = ArrayList<MintedLeafEntity>(leavesArr.length())
        for (i in 0 until leavesArr.length()) {
            val leaf = leavesArr.getJSONObject(i)
            val leafIdx = leaf.getInt("index")
            val proof = com.optimint.sandbox.crypto.TeeKeystoreVault.buildMerkleProof(
                leafHashes,
                leafIdx
            )
            entities.add(
                MintedLeafEntity(
                    nonceHash = leaf.getString("nonce_hash"),
                    voucherId = voucherId,
                    holderId = holderId,
                    leafIndex = leafIdx,
                    nonce = leaf.getString("nonce"),
                    leafHash = leaf.getString("leaf_hash"),
                    merkleRoot = merkleRoot,
                    merkleProofJson = JSONArray(proof).toString(),
                    hopChainJson = initialHopsJson,
                    issuerSignature = issuerSig,
                    issuerPublicKeyPem = issuerPub,
                    amountInr = leaf.optInt("amount_inr", 1),
                    spent = false,
                    mintedAtMs = now
                )
            )
        }
        return entities to res.body
    }

    fun fetchState(baseUrl: String, holderId: String): CloudStateSnapshot {
        val encoded = URLEncoder.encode(holderId, "UTF-8")
        val req = Request.Builder()
            .url("$baseUrl/state?holder_id=$encoded")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val rawStr = resp.body?.string().orEmpty()
            val json = if (rawStr.isBlank()) JSONObject() else JSONObject(rawStr)
            if (!resp.isSuccessful) {
                throw IllegalStateException("GET /state failed (${resp.code}): ${json.optString("message")}")
            }
            val billsArr = json.optJSONArray("due_bills") ?: JSONArray()
            val bills = ArrayList<DueBillEntity>(billsArr.length())
            for (i in 0 until billsArr.length()) {
                val b = billsArr.getJSONObject(i)
                bills.add(
                    DueBillEntity(
                        itemId = b.getString("item_id"),
                        holderId = holderId,
                        title = b.optString("title", "Due Bill"),
                        billerTag = b.optString("biller_tag", "GENERAL"),
                        amountInr = b.optInt("amount_inr", 0),
                        dueDate = b.optString("due_date", ""),
                        status = b.optString("status", "DUE"),
                        paidChannel = b.optString("paid_channel", ""),
                        watchNotified = b.optBoolean("watch_notified", false),
                        updatedAtIso = b.optString("updated_at", "")
                    )
                )
            }
            val sweepBucket = json.optJSONObject("simulated_sweep_bucket")
            return CloudStateSnapshot(
                activeLeafBalanceInr = json.optInt("active_leaf_balance_inr", 0),
                mintedTotalInr = json.optInt("minted_total_inr", 0),
                spentTotalInr = json.optInt("spent_total_inr", 0),
                blockedReplayCount = json.optInt("blocked_replay_count", 0),
                protectedPrincipalFloorInr = json.optInt("protected_principal_floor", 10000),
                totalSweptSimulatedInr = sweepBucket?.optInt("total_swept_inr", 0) ?: 0,
                dueBills = bills,
                rawJson = json
            )
        }
    }

    fun postReconcile(baseUrl: String, payload: JSONObject): ApiCallResult =
        postJson("$baseUrl/reconcile", payload)

    fun postCreateBill(baseUrl: String, payload: JSONObject): ApiCallResult =
        postJson("$baseUrl/bills/create", payload)

    fun postPayBill(baseUrl: String, payload: JSONObject): ApiCallResult =
        postJson("$baseUrl/bills/pay", payload)

    fun postSweepConsent(baseUrl: String, payload: JSONObject): ApiCallResult =
        postJson("$baseUrl/sweep/consent", payload)

    private fun postJson(url: String, payload: JSONObject): ApiCallResult {
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val rawStr = resp.body?.string().orEmpty()
            val json = if (rawStr.isBlank()) JSONObject() else JSONObject(rawStr)
            return ApiCallResult(resp.code, json)
        }
    }
}
