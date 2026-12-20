package com.optimint.sandbox.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.optimint.sandbox.OptiMintApplication
import com.optimint.sandbox.crypto.TeeKeystoreVault
import com.optimint.sandbox.data.OptiMintDatabase
import com.optimint.sandbox.data.OptiMintPrefs
import com.optimint.sandbox.data.PendingSyncItemEntity
import com.optimint.sandbox.network.OptiMintApiClient
import com.optimint.sandbox.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant

class WatchActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WatchNotificationHelper.ACTION_PAY_WATCH_BILL) return

        val itemId = intent.getStringExtra(WatchNotificationHelper.EXTRA_ITEM_ID) ?: return
        val holderId = intent.getStringExtra(WatchNotificationHelper.EXTRA_HOLDER_ID)
            ?: OptiMintPrefs(context).holderId
        val remoteReply = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(WatchNotificationHelper.KEY_VOICE_CONFIRM)
            ?.toString()
            .orEmpty()

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? OptiMintApplication
                val db = OptiMintDatabase.getInstance(context)
                val dao = db.dao()
                val prefs = OptiMintPrefs(context)
                val api = OptiMintApiClient()
                val isOnline = app?.connectivityObserver?.checkCurrentlyOnline() ?: false

                val unspent = dao.getUnspentLeaves(holderId, 1)
                val offlineLeaf = unspent.firstOrNull()
                val nowIso = Instant.now().toString()

                val bills = dao.getDueBills(holderId)
                val targetBill = bills.firstOrNull { it.itemId == itemId }

                val payload = JSONObject()
                    .put("item_id", itemId)
                    .put("holder_id", holderId)
                    .put("channel", "WATCH")
                if (remoteReply.isNotBlank()) {
                    payload.put("watch_voice_confirmation", remoteReply)
                }

                var settledOnline = false
                if (isOnline) {
                    try {
                        val res = api.postPayBill(prefs.apiBaseUrl, payload)
                        settledOnline = res.isSuccessful
                    } catch (_: Exception) {
                        settledOnline = false
                    }
                }

                if (!settledOnline) {
                    // Offline signed intent queued in Room until connectivity returns
                    val offlineNonce = offlineLeaf?.nonce ?: "watch-offline-$itemId-${System.currentTimeMillis()}"
                    val offlineSig = TeeKeystoreVault.signCanonicalPayload(
                        mapOf(
                            "item_id" to itemId,
                            "holder_id" to holderId,
                            "channel" to "WATCH",
                            "nonce" to offlineNonce,
                            "sandbox_mode" to true
                        )
                    )
                    payload.put("nonce", offlineNonce)
                    payload.put("offline_signature", offlineSig)
                    payload.put("holder_public_key_pem", TeeKeystoreVault.getHolderPublicKeyPem())

                    if (offlineLeaf != null) {
                        dao.burnNoncesAtomically(
                            holderId = holderId,
                            voucherId = offlineLeaf.voucherId,
                            nonces = listOf(offlineLeaf.nonce),
                            amountInr = targetBill?.amountInr ?: 1,
                            hopChain = listOf(holderId, "WATCH"),
                            isIncomingTransfer = false,
                            note = "Queued offline WATCH bill payment for ${targetBill?.title ?: itemId}"
                        )
                    }
                    dao.enqueueSyncItem(
                        PendingSyncItemEntity(
                            holderId = holderId,
                            kind = "BILL_PAY",
                            payloadJson = payload.toString()
                        )
                    )
                    SyncWorker.enqueueImmediate(context)
                }

                if (targetBill != null) {
                    dao.upsertDueBills(
                        listOf(
                            targetBill.copy(
                                status = if (settledOnline) "Paid" else "Pending provider",
                                paidChannel = "WATCH",
                                watchNotified = true,
                                updatedAtIso = nowIso
                            )
                        )
                    )
                }
                NotificationManagerCompat.from(context).cancel(itemId.hashCode())
            } finally {
                pendingResult.finish()
            }
        }
    }
}
