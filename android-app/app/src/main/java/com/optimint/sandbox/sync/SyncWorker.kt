package com.optimint.sandbox.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.optimint.sandbox.data.HolderMetricsEntity
import com.optimint.sandbox.data.OptiMintDatabase
import com.optimint.sandbox.data.OptiMintPrefs
import com.optimint.sandbox.network.OptiMintApiClient
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val db = OptiMintDatabase.getInstance(applicationContext)
        val dao = db.dao()
        val prefs = OptiMintPrefs(applicationContext)
        val api = OptiMintApiClient()
        val baseUrl = prefs.apiBaseUrl
        val holderId = prefs.holderId

        val pending = dao.getAllPendingSync()
        var hadTransientError = false

        for (item in pending) {
            try {
                val payload = JSONObject(item.payloadJson)
                when (item.kind) {
                    "RECONCILE_TRANSFER" -> {
                        val res = api.postReconcile(baseUrl, payload)
                        if (res.isSuccessful) {
                            val transfers = payload.optJSONArray("transfers")
                            if (transfers != null) {
                                for (i in 0 until transfers.length()) {
                                    val nonce = transfers.getJSONObject(i).optString("nonce")
                                    if (nonce.isNotBlank()) {
                                        dao.markNonceSynced(
                                            com.optimint.sandbox.crypto.TeeKeystoreVault.computeNonceHash(nonce)
                                        )
                                    }
                                }
                            }
                            dao.deletePendingSyncById(item.id)
                        } else if (res.httpCode == 409) {
                            // Server blocked replay atomically; remove from queue and record count
                            val current = dao.getMetrics(item.holderId) ?: HolderMetricsEntity(item.holderId)
                            dao.upsertMetrics(
                                current.copy(blockedReplayCount = current.blockedReplayCount + 1)
                            )
                            dao.deletePendingSyncById(item.id)
                        } else if (res.httpCode in 400..499) {
                            dao.deletePendingSyncById(item.id)
                        } else {
                            hadTransientError = true
                            dao.markSyncAttemptFailed(item.id, "HTTP ${res.httpCode}")
                        }
                    }

                    "BILL_CREATE" -> {
                        val res = api.postCreateBill(baseUrl, payload)
                        if (res.isSuccessful || res.httpCode in 400..499) {
                            dao.deletePendingSyncById(item.id)
                        } else {
                            hadTransientError = true
                            dao.markSyncAttemptFailed(item.id, "HTTP ${res.httpCode}")
                        }
                    }

                    "BILL_PAY" -> {
                        val res = api.postPayBill(baseUrl, payload)
                        if (res.isSuccessful || res.httpCode == 409 || res.httpCode in 400..499) {
                            dao.deletePendingSyncById(item.id)
                        } else {
                            hadTransientError = true
                            dao.markSyncAttemptFailed(item.id, "HTTP ${res.httpCode}")
                        }
                    }

                    "SWEEP_CONSENT" -> {
                        val res = api.postSweepConsent(baseUrl, payload)
                        if (res.isSuccessful || res.httpCode in 400..499) {
                            dao.deletePendingSyncById(item.id)
                        } else {
                            hadTransientError = true
                            dao.markSyncAttemptFailed(item.id, "HTTP ${res.httpCode}")
                        }
                    }

                    else -> dao.deletePendingSyncById(item.id)
                }
            } catch (e: Exception) {
                hadTransientError = true
                dao.markSyncAttemptFailed(item.id, e.message ?: "Network error")
            }
        }

        // Refresh live cloud state snapshot after flushing
        try {
            val snap = api.fetchState(baseUrl, holderId)
            dao.upsertDueBills(snap.dueBills)
            val existingMetrics = dao.getMetrics(holderId) ?: HolderMetricsEntity(holderId)
            dao.upsertMetrics(
                existingMetrics.copy(
                    cloudBlockedReplayCount = snap.blockedReplayCount,
                    protectedPrincipalFloorInr = if (snap.protectedPrincipalFloorInr > 0) snap.protectedPrincipalFloorInr else existingMetrics.protectedPrincipalFloorInr,
                    totalSweptSimulatedInr = snap.totalSweptSimulatedInr,
                    lastSyncedAtMs = System.currentTimeMillis()
                )
            )
        } catch (_: Exception) {
            hadTransientError = true
        }

        return if (hadTransientError) Result.retry() else Result.success()
    }

    companion object {
        private const val UNIQUE_SYNC_WORK = "optimint_reconnect_sync"

        fun enqueueImmediate(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_SYNC_WORK,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }
}
