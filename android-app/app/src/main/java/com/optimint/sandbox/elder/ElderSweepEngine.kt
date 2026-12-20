package com.optimint.sandbox.elder

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.optimint.sandbox.crypto.TeeKeystoreVault
import com.optimint.sandbox.data.LocalLedgerEntryEntity
import com.optimint.sandbox.ui.toUiSentenceCase
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ElderIdleAnalysis(
    val cachedBalanceInr: Int,
    val idleDays: Int,
    val untouchedDurationHours: Long,
    val lastActivityMs: Long
)

object ElderSweepEngine {

    const val INSTRUMENT_DESCRIPTION =
        "sovereign-backed capital-preservation allocation"

    fun computeIdleAnalysis(
        unspentBalanceInr: Int,
        ledgerEntries: List<LocalLedgerEntryEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): ElderIdleAnalysis {
        if (ledgerEntries.isEmpty()) {
            return ElderIdleAnalysis(
                cachedBalanceInr = unspentBalanceInr,
                idleDays = 0,
                untouchedDurationHours = 0L,
                lastActivityMs = nowMs
            )
        }
        val latestTimestamp = ledgerEntries.maxOf { it.timestampMs }
        val elapsedMs = (nowMs - latestTimestamp).coerceAtLeast(0L)
        val hours = TimeUnit.MILLISECONDS.toHours(elapsedMs)
        val days = TimeUnit.MILLISECONDS.toDays(elapsedMs).toInt()
        return ElderIdleAnalysis(
            cachedBalanceInr = unspentBalanceInr,
            idleDays = days,
            untouchedDurationHours = hours,
            lastActivityMs = latestTimestamp
        )
    }

    fun buildPlainLanguageSummary(
        cachedBalanceInr: Int,
        protectedPrincipalFloorInr: Int,
        proposedSweepInr: Int,
        idleDays: Int,
        liquidityPreference: String,
        payoutPreference: String
    ): String {
        return ("Your protected principal floor of ₹$protectedPrincipalFloorInr " +
            "will never be touched. Up to ₹$proposedSweepInr from ₹$cachedBalanceInr cached " +
            "($idleDays day(s) untouched) can be staged into a $INSTRUMENT_DESCRIPTION " +
            "($liquidityPreference, $payoutPreference) once you confirm with biometric consent.").toUiSentenceCase()
    }

    fun authenticateAndSignSweep(
        activity: FragmentActivity,
        holderId: String,
        cachedBalanceInr: Int,
        idleDays: Int,
        protectedPrincipalFloor: Int,
        proposedSweepInr: Int,
        liquidityPreference: String,
        payoutPreference: String,
        onSigned: (JSONObject) -> Unit,
        onError: (String) -> Unit
    ) {
        val maxSweepable = maxOf(0, cachedBalanceInr - protectedPrincipalFloor)
        if (proposedSweepInr <= 0 || proposedSweepInr > maxSweepable) {
            onError(
                ("Proposed allocation ₹$proposedSweepInr exceeds available surplus ₹$maxSweepable " +
                    "above protected principal floor ₹$protectedPrincipalFloor.").toUiSentenceCase()
            )
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    try {
                        val canonicalMap = TeeKeystoreVault.consentSigningPayload(
                            holderId = holderId,
                            cachedBalanceInr = cachedBalanceInr,
                            idleDays = idleDays,
                            protectedPrincipalFloor = protectedPrincipalFloor,
                            proposedSweepInr = proposedSweepInr,
                            liquidityPreference = liquidityPreference,
                            payoutPreference = payoutPreference
                        )
                        val sig = TeeKeystoreVault.signCanonicalPayload(canonicalMap)
                        val json = JSONObject()
                            .put("holder_id", holderId)
                            .put("cached_balance_inr", cachedBalanceInr)
                            .put("idle_days", idleDays)
                            .put("protected_principal_floor", protectedPrincipalFloor)
                            .put("proposed_sweep_inr", proposedSweepInr)
                            .put("liquidity_preference", liquidityPreference)
                            .put("payout_preference", payoutPreference)
                            .put("holder_public_key_pem", TeeKeystoreVault.getHolderPublicKeyPem())
                            .put("consent_signature", sig)
                        onSigned(json)
                    } catch (e: Exception) {
                        onError("Hardware signing failed: ${e.message}".toUiSentenceCase())
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError("Biometric consent cancelled or unavailable: $errString".toUiSentenceCase())
                }

                override fun onAuthenticationFailed() {
                    onError("Biometric check did not match; funds remain untouched.".toUiSentenceCase())
                }
            }
        )

        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

        val canAuth = BiometricManager.from(activity).canAuthenticate(authenticators)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            onError(
                "Configure a device pin or fingerprint in security settings to authorise consent.".toUiSentenceCase()
            )
            return
        }

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Approve investment consent".toUiSentenceCase())
            .setSubtitle("Stage ₹$proposedSweepInr into $INSTRUMENT_DESCRIPTION".toUiSentenceCase())
            .setDescription("Your ₹$protectedPrincipalFloor protected principal floor remains untouched.".toUiSentenceCase())
            .setAllowedAuthenticators(authenticators)
            .build()

        prompt.authenticate(info)
    }
}
