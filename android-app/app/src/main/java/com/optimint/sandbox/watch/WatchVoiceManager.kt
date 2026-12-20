package com.optimint.sandbox.watch

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.core.content.ContextCompat
import com.optimint.sandbox.OptiMintApplication
import com.optimint.sandbox.crypto.TeeKeystoreVault
import com.optimint.sandbox.data.AtomicBurnResult
import com.optimint.sandbox.data.DueBillEntity
import com.optimint.sandbox.data.HolderMetricsEntity
import com.optimint.sandbox.data.LocalLedgerEntryEntity
import com.optimint.sandbox.data.MintedLeafEntity
import com.optimint.sandbox.data.OptiMintDatabase
import com.optimint.sandbox.data.OptiMintPrefs
import com.optimint.sandbox.data.PendingSyncItemEntity
import com.optimint.sandbox.ml.InvestmentPredictor
import com.optimint.sandbox.ml.RankedInvestmentOption
import com.optimint.sandbox.network.OptiMintApiClient
import com.optimint.sandbox.optibeam.OptiBeamCodec
import com.optimint.sandbox.optibeam.OptiBeamLatticeFrame
import com.optimint.sandbox.optibeam.OptiBeamTransferPacket
import com.optimint.sandbox.sync.SyncWorker
import com.optimint.sandbox.ui.toUiSentenceCase
import com.optimint.sandbox.voice.DueBillSummary
import com.optimint.sandbox.voice.ExecutionFacts
import com.optimint.sandbox.voice.LanguageOption
import com.optimint.sandbox.voice.SUPPORTED_LANGUAGES
import com.optimint.sandbox.voice.VoiceContextSnapshot
import com.optimint.sandbox.voice.VoiceNluClient
import com.optimint.sandbox.voice.VoiceNluResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

data class VoiceCommandOutcome(
    val action: String = "CLARIFY",
    val spokenTranscript: String,
    val englishTranscript: String,
    val replyText: String,
    val languageLabel: String,
    val detectedLanguage: String = "en-IN",
    val usedCloudNlu: Boolean = false,
    val actionRoute: String = "",
    val amountInr: Int? = null,
    val durationMonths: Int? = null,
    val financialGoal: String = "",
    val riskPreference: String = "Lower risk",
    val optiBeamFrames: List<OptiBeamLatticeFrame> = emptyList(),
    val blePacket: OptiBeamTransferPacket? = null,
    val pendingSweepSurplusInr: Int? = null,
    val pendingFloorInr: Int? = null,
    val liquidityPreference: String = "",
    val payoutPreference: String = "",
    val awaitsConfirmation: Boolean = false,
    val configuredPlan: RankedInvestmentOption? = null
)

sealed interface PendingVoiceOperation {
    val detectedLang: String
    val displayLangLabel: String
    val summaryText: String

    data class Invest(
        val option: RankedInvestmentOption,
        val amountInr: Int,
        val floorInr: Int,
        val durationMonths: Int,
        val riskPreference: String,
        val financialGoal: String,
        val liquidityPreference: String,
        val payoutPreference: String,
        override val detectedLang: String,
        override val displayLangLabel: String,
        override val summaryText: String
    ) : PendingVoiceOperation

    data class MintVaultCash(
        val amountInr: Int,
        override val detectedLang: String,
        override val displayLangLabel: String,
        override val summaryText: String
    ) : PendingVoiceOperation

    data class SendTransfer(
        val sendAction: String,
        val amountInr: Int,
        val hopTarget: String,
        override val detectedLang: String,
        override val displayLangLabel: String,
        override val summaryText: String
    ) : PendingVoiceOperation

    data class CreateBill(
        val title: String,
        val amountInr: Int,
        val dueDate: String,
        val billerTag: String,
        override val detectedLang: String,
        override val displayLangLabel: String,
        override val summaryText: String
    ) : PendingVoiceOperation

    data class PayBill(
        val bill: DueBillEntity,
        val channel: String,
        override val detectedLang: String,
        override val displayLangLabel: String,
        override val summaryText: String
    ) : PendingVoiceOperation

    data class SetPrincipalFloor(
        val newFloorInr: Int,
        override val detectedLang: String,
        override val displayLangLabel: String,
        override val summaryText: String
    ) : PendingVoiceOperation
}

class WatchVoiceManager(
    private val context: Context,
    private val scope: CoroutineScope
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val nluClient = VoiceNluClient()
    private var tts: TextToSpeech? = createBestTtsEngine()
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var scoActive = false
    @Volatile
    private var pendingOp: PendingVoiceOperation? = null
    @Volatile
    private var pendingSpeech: Triple<String, String, String>? = null

    private fun createBestTtsEngine(): TextToSpeech {
        val hasGoogleTts = runCatching {
            appContext.packageManager.getPackageInfo("com.google.android.tts", 0)
            true
        }.getOrDefault(false)
        return if (hasGoogleTts) {
            TextToSpeech(appContext, this, "com.google.android.tts")
        } else {
            TextToSpeech(appContext, this)
        }
    }

    fun confirmPendingByTap(useWatchSpeaker: Boolean, onResult: (VoiceCommandOutcome) -> Unit) {
        if (useWatchSpeaker) enableWatchScoAudio() else releaseScoAudio()
        scope.launch(Dispatchers.IO) {
            val outcome = confirmPendingOperation("Proceed")
            speak(outcome.replyText, outcome.detectedLanguage, outcome.englishTranscript)
            onResult(outcome)
        }
    }

    fun cancelPendingByTap(useWatchSpeaker: Boolean, onResult: (VoiceCommandOutcome) -> Unit) {
        if (useWatchSpeaker) enableWatchScoAudio() else releaseScoAudio()
        scope.launch(Dispatchers.IO) {
            val outcome = cancelPendingOperation("Cancel")
            speak(outcome.replyText, outcome.detectedLanguage, outcome.englishTranscript)
            onResult(outcome)
        }
    }

    private suspend fun confirmPendingOperation(
        spokenTranscript: String,
        overrideLang: String? = null
    ): VoiceCommandOutcome {
        val op = pendingOp
        if (op == null) {
            val lang = overrideLang ?: "en-IN"
            val label = SUPPORTED_LANGUAGES.firstOrNull { it.bcp47 == lang }?.displayName ?: "English"
            return VoiceCommandOutcome(
                action = "CLARIFY",
                spokenTranscript = spokenTranscript,
                englishTranscript = "Nothing pending to confirm",
                replyText = nluClient.localizedNothingPendingReply(lang),
                languageLabel = label,
                detectedLanguage = lang
            )
        }
        pendingOp = null

        val db = OptiMintDatabase.getInstance(appContext)
        val dao = db.dao()
        val prefs = OptiMintPrefs(appContext)
        val holderId = prefs.holderId
        val api = OptiMintApiClient()
        val app = appContext as? OptiMintApplication
        val isOnline = app?.connectivityObserver?.checkCurrentlyOnline() ?: false
        val floor = (dao.getMetrics(holderId) ?: HolderMetricsEntity(holderId)).protectedPrincipalFloorInr.coerceAtLeast(0)

        return when (op) {
            is PendingVoiceOperation.Invest -> {
                val reply = nluClient.localizedInvestmentConfirmedReply(
                    lang = op.detectedLang,
                    planTitle = op.option.title,
                    amountInr = op.amountInr,
                    floorInr = op.floorInr
                )
                VoiceCommandOutcome(
                    action = "INVEST_CONFIRMED_EXECUTE",
                    spokenTranscript = spokenTranscript,
                    englishTranscript = "Confirmed investment in ${op.option.title} for ₹${op.amountInr}",
                    replyText = reply,
                    languageLabel = op.displayLangLabel,
                    detectedLanguage = op.detectedLang,
                    actionRoute = "INVEST_CONFIRMED:${op.amountInr}",
                    amountInr = op.amountInr,
                    durationMonths = op.durationMonths,
                    financialGoal = op.financialGoal,
                    riskPreference = op.riskPreference,
                    pendingSweepSurplusInr = op.amountInr,
                    pendingFloorInr = op.floorInr,
                    liquidityPreference = op.liquidityPreference,
                    payoutPreference = op.payoutPreference,
                    configuredPlan = op.option
                )
            }

            is PendingVoiceOperation.MintVaultCash -> {
                var mintedOnline = false
                if (isOnline) {
                    try {
                        val (leaves, _) = api.mintLeaves(prefs.apiBaseUrl, holderId, op.amountInr)
                        dao.recordMintedBundle(holderId, leaves, "Added ₹${leaves.size} via voice")
                        mintedOnline = true
                    } catch (_: Exception) {
                        mintedOnline = false
                    }
                }
                if (!mintedOnline) {
                    val vid = "vch-${UUID.randomUUID().toString().take(8)}"
                    val now = System.currentTimeMillis()
                    val pubPem = TeeKeystoreVault.getHolderPublicKeyPem()
                    val hopJson = JSONArray(listOf(holderId)).toString()
                    val leaves = ArrayList<MintedLeafEntity>(op.amountInr)
                    val hashes = ArrayList<String>(op.amountInr)
                    for (i in 0 until op.amountInr) {
                        val nonce = "$vid-L$i-${UUID.randomUUID().toString().take(6)}"
                        val nh = TeeKeystoreVault.computeNonceHash(nonce)
                        val lh = TeeKeystoreVault.computeLeafHash(vid, i, nonce, 1)
                        hashes.add(lh)
                        leaves.add(
                            MintedLeafEntity(
                                nonceHash = nh,
                                voucherId = vid,
                                holderId = holderId,
                                leafIndex = i,
                                nonce = nonce,
                                leafHash = lh,
                                merkleRoot = "",
                                hopChainJson = hopJson,
                                issuerSignature = "",
                                issuerPublicKeyPem = pubPem,
                                amountInr = 1,
                                spent = false,
                                mintedAtMs = now
                            )
                        )
                    }
                    val root = TeeKeystoreVault.buildMerkleRoot(hashes)
                    dao.recordMintedBundle(holderId, leaves.map { it.copy(merkleRoot = root) }, "Added ₹${op.amountInr} via voice")
                }
                val updatedBal = dao.countUnspentLeaves(holderId)
                val reply = nluClient.reconcileSpokenReply(
                    "",
                    op.detectedLang,
                    ExecutionFacts(
                        action = "MINT_VAULT_CASH",
                        balanceInr = updatedBal,
                        floorInr = floor,
                        surplusInr = maxOf(0, updatedBal - floor),
                        amountInr = op.amountInr
                    )
                )
                VoiceCommandOutcome(
                    action = "MINT_VAULT_CASH",
                    spokenTranscript = spokenTranscript,
                    englishTranscript = "Added ₹${op.amountInr} to vault",
                    replyText = reply,
                    languageLabel = op.displayLangLabel,
                    detectedLanguage = op.detectedLang,
                    amountInr = op.amountInr
                )
            }

            is PendingVoiceOperation.SendTransfer -> {
                val available = dao.countUnspentLeaves(holderId)
                if (op.amountInr > available) {
                    return VoiceCommandOutcome(
                        action = "CLARIFY",
                        spokenTranscript = spokenTranscript,
                        englishTranscript = "Insufficient balance",
                        replyText = nluClient.localizedErrorReply(op.detectedLang, "INSUFFICIENT_BALANCE", available, op.amountInr),
                        languageLabel = op.displayLangLabel,
                        detectedLanguage = op.detectedLang
                    )
                }
                val leaves = dao.getUnspentLeaves(holderId, op.amountInr)
                val packet = OptiBeamCodec.buildSignedTransferPacket(leaves, op.amountInr, op.hopTarget)
                val frames = if (op.sendAction == "OPTIBEAM_SEND") OptiBeamCodec.encodePacketToFrames(packet) else emptyList()
                val burn = dao.burnNoncesAtomically(
                    holderId = holderId,
                    voucherId = packet.voucherId,
                    nonces = leaves.map { it.nonce },
                    amountInr = op.amountInr,
                    hopChain = packet.hopChain,
                    isIncomingTransfer = false,
                    note = (if (op.sendAction == "BLE_SEND") "Ble transfer ₹${op.amountInr}" else "Optibeam transfer ₹${op.amountInr}").toUiSentenceCase()
                )
                if (burn is AtomicBurnResult.ReplayBlocked) {
                    return VoiceCommandOutcome(
                        action = op.sendAction,
                        spokenTranscript = spokenTranscript,
                        englishTranscript = "Replay blocked",
                        replyText = nluClient.localizedErrorReply(op.detectedLang, "REPLAY_DUPLICATE"),
                        languageLabel = op.displayLangLabel,
                        detectedLanguage = op.detectedLang
                    )
                }
                val transferObj = JSONObject()
                    .put("voucher_id", packet.voucherId)
                    .put("nonce", packet.primaryNonce)
                    .put("hop_chain", JSONArray(packet.hopChain))
                    .put("amount_inr", packet.amountInr)
                    .put("signer_public_key_pem", packet.signerPublicKeyPem)
                    .put("signature", packet.signature)
                dao.enqueueSyncItem(
                    PendingSyncItemEntity(
                        holderId = holderId,
                        kind = "RECONCILE_TRANSFER",
                        payloadJson = JSONObject()
                            .put("holder_id", holderId)
                            .put("transfers", JSONArray().put(transferObj))
                            .toString()
                    )
                )
                if (isOnline) SyncWorker.enqueueImmediate(appContext)
                val remaining = dao.countUnspentLeaves(holderId)
                val reply = nluClient.reconcileSpokenReply(
                    "",
                    op.detectedLang,
                    ExecutionFacts(
                        action = op.sendAction,
                        balanceInr = remaining,
                        floorInr = floor,
                        surplusInr = maxOf(0, remaining - floor),
                        amountInr = op.amountInr
                    )
                )
                VoiceCommandOutcome(
                    action = op.sendAction,
                    spokenTranscript = spokenTranscript,
                    englishTranscript = "Confirmed transfer of ₹${op.amountInr}",
                    replyText = reply,
                    languageLabel = op.displayLangLabel,
                    detectedLanguage = op.detectedLang,
                    actionRoute = "${op.sendAction}:${op.amountInr}",
                    amountInr = op.amountInr,
                    optiBeamFrames = frames,
                    blePacket = if (op.sendAction == "BLE_SEND") packet else null
                )
            }

            is PendingVoiceOperation.CreateBill -> {
                val payload = JSONObject()
                    .put("holder_id", holderId)
                    .put("title", op.title)
                    .put("amount_inr", op.amountInr)
                    .put("due_date", op.dueDate)
                    .put("biller_tag", op.billerTag)
                var itemId = "bill-${UUID.randomUUID().toString().take(8)}"
                var synced = false
                if (isOnline) {
                    try {
                        val res = api.postCreateBill(prefs.apiBaseUrl, payload)
                        if (res.isSuccessful) {
                            itemId = res.body.getJSONObject("bill").getString("item_id")
                            synced = true
                        }
                    } catch (_: Exception) {
                    }
                }
                if (!synced) {
                    dao.enqueueSyncItem(PendingSyncItemEntity(holderId = holderId, kind = "BILL_CREATE", payloadJson = payload.toString()))
                    SyncWorker.enqueueImmediate(appContext)
                }
                val created = DueBillEntity(
                    itemId = itemId,
                    holderId = holderId,
                    title = op.title,
                    billerTag = op.billerTag,
                    amountInr = op.amountInr,
                    dueDate = op.dueDate,
                    status = "Due",
                    autoPayEnabled = false,
                    watchNotified = true,
                    updatedAtIso = Instant.now().toString()
                )
                dao.upsertDueBills(listOf(created))
                WatchNotificationHelper.postDueBillNotifications(appContext, listOf(created))
                val bal = dao.countUnspentLeaves(holderId)
                val reply = nluClient.reconcileSpokenReply(
                    "",
                    op.detectedLang,
                    ExecutionFacts(
                        action = "CREATE_BILL",
                        balanceInr = bal,
                        floorInr = floor,
                        surplusInr = maxOf(0, bal - floor),
                        amountInr = op.amountInr,
                        billTitle = op.title
                    )
                )
                VoiceCommandOutcome(
                    action = "CREATE_BILL",
                    spokenTranscript = spokenTranscript,
                    englishTranscript = "Created bill ${op.title} for ₹${op.amountInr}",
                    replyText = reply,
                    languageLabel = op.displayLangLabel,
                    detectedLanguage = op.detectedLang,
                    actionRoute = "OPEN_AUTOPAY",
                    amountInr = op.amountInr
                )
            }

            is PendingVoiceOperation.PayBill -> {
                val balBefore = dao.countUnspentLeaves(holderId)
                if (balBefore < op.bill.amountInr) {
                    return VoiceCommandOutcome(
                        action = "PAY_BILL",
                        spokenTranscript = spokenTranscript,
                        englishTranscript = "Insufficient balance",
                        replyText = nluClient.localizedErrorReply(op.detectedLang, "INSUFFICIENT_BALANCE", balBefore, op.bill.amountInr),
                        languageLabel = op.displayLangLabel,
                        detectedLanguage = op.detectedLang
                    )
                }
                val payPayload = JSONObject()
                    .put("item_id", op.bill.itemId)
                    .put("holder_id", holderId)
                    .put("channel", op.channel)
                var paidOnline = false
                if (isOnline) {
                    try {
                        paidOnline = api.postPayBill(prefs.apiBaseUrl, payPayload).isSuccessful
                    } catch (_: Exception) {
                    }
                }
                if (!paidOnline) {
                    val offlineLeaf = dao.getUnspentLeaves(holderId, 1).firstOrNull()
                    if (offlineLeaf != null) {
                        payPayload.put("nonce", offlineLeaf.nonce)
                        dao.burnNoncesAtomically(
                            holderId = holderId,
                            voucherId = offlineLeaf.voucherId,
                            nonces = listOf(offlineLeaf.nonce),
                            amountInr = op.bill.amountInr,
                            hopChain = listOf(holderId, op.channel),
                            isIncomingTransfer = false,
                            note = "Queued offline ${op.channel} pay for ${op.bill.title}"
                        )
                    }
                    dao.enqueueSyncItem(PendingSyncItemEntity(holderId = holderId, kind = "BILL_PAY", payloadJson = payPayload.toString()))
                    SyncWorker.enqueueImmediate(appContext)
                } else {
                    val leaves = dao.getUnspentLeaves(holderId, op.bill.amountInr)
                    if (leaves.size >= op.bill.amountInr) {
                        dao.markLeavesSpent(leaves.map { it.nonceHash })
                        dao.insertLedgerEntry(
                            LocalLedgerEntryEntity(
                                holderId = holderId,
                                entryType = "BILL_PAY",
                                deltaInr = -op.bill.amountInr,
                                balanceAfterInr = dao.countUnspentLeaves(holderId),
                                hopChainJson = JSONArray(listOf(holderId, op.channel)).toString(),
                                note = "Paid ${op.bill.title} via ${op.channel}",
                                timestampMs = System.currentTimeMillis()
                            )
                        )
                    }
                }
                dao.upsertDueBills(
                    listOf(
                        op.bill.copy(
                            status = if (paidOnline) "Paid" else "Pending provider",
                            paidChannel = op.channel,
                            updatedAtIso = Instant.now().toString()
                        )
                    )
                )
                val balAfter = dao.countUnspentLeaves(holderId)
                val reply = nluClient.reconcileSpokenReply(
                    "",
                    op.detectedLang,
                    ExecutionFacts(
                        action = "PAY_BILL",
                        balanceInr = balAfter,
                        floorInr = floor,
                        surplusInr = maxOf(0, balAfter - floor),
                        amountInr = op.bill.amountInr,
                        billTitle = op.bill.title
                    )
                )
                VoiceCommandOutcome(
                    action = "PAY_BILL",
                    spokenTranscript = spokenTranscript,
                    englishTranscript = "Paid ${op.bill.title} (₹${op.bill.amountInr})",
                    replyText = reply,
                    languageLabel = op.displayLangLabel,
                    detectedLanguage = op.detectedLang,
                    actionRoute = "OPEN_AUTOPAY",
                    amountInr = op.bill.amountInr
                )
            }

            is PendingVoiceOperation.SetPrincipalFloor -> {
                val metrics = dao.getMetrics(holderId) ?: HolderMetricsEntity(holderId)
                dao.upsertMetrics(metrics.copy(protectedPrincipalFloorInr = op.newFloorInr))
                val bal = dao.countUnspentLeaves(holderId)
                val updatedSurplus = maxOf(0, bal - op.newFloorInr)
                val reply = nluClient.reconcileSpokenReply(
                    "",
                    op.detectedLang,
                    ExecutionFacts(
                        action = "SET_PRINCIPAL_FLOOR",
                        balanceInr = bal,
                        floorInr = op.newFloorInr,
                        surplusInr = updatedSurplus
                    )
                )
                VoiceCommandOutcome(
                    action = "SET_PRINCIPAL_FLOOR",
                    spokenTranscript = spokenTranscript,
                    englishTranscript = "Protected floor set to ₹${op.newFloorInr}",
                    replyText = reply,
                    languageLabel = op.displayLangLabel,
                    detectedLanguage = op.detectedLang,
                    pendingFloorInr = op.newFloorInr
                )
            }
        }
    }

    private fun cancelPendingOperation(
        spokenTranscript: String,
        overrideLang: String? = null
    ): VoiceCommandOutcome {
        val op = pendingOp
        pendingOp = null
        val lang = overrideLang ?: op?.detectedLang ?: "en-IN"
        val label = SUPPORTED_LANGUAGES.firstOrNull { it.bcp47 == lang }?.displayName ?: (op?.displayLangLabel ?: "English")
        return VoiceCommandOutcome(
            action = "CANCEL_PENDING",
            spokenTranscript = spokenTranscript,
            englishTranscript = "Cancelled pending operation",
            replyText = nluClient.localizedCancelledReply(lang),
            languageLabel = label,
            detectedLanguage = lang
        )
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        Log.i("WatchVoice", "TTS onInit status=$status ttsReady=$ttsReady")
        if (ttsReady) {
            tts?.language = Locale.forLanguageTag("en-IN")
            applySpeakerAudioAttributes(useSco = scoActive)
            pendingSpeech?.let { (text, lang, fallback) ->
                pendingSpeech = null
                speak(text, lang, fallback)
            }
        }
    }

    private fun applySpeakerAudioAttributes(useSco: Boolean) {
        tts?.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(
                    if (useSco) AudioAttributes.USAGE_VOICE_COMMUNICATION
                    else AudioAttributes.USAGE_MEDIA
                )
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
    }

    @Suppress("DEPRECATION")
    fun enableWatchScoAudio(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scoDevice = audioManager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            if (scoDevice != null) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                scoActive = audioManager.setCommunicationDevice(scoDevice)
                Log.i("WatchVoice", "BT communication device selected=$scoActive type=${scoDevice.type}")
                if (!scoActive) releaseScoAudio()
                scoActive
            } else {
                releaseScoAudio()
                Log.i("WatchVoice", "No active BT SCO device; using built-in phone mic")
                false
            }
        } else {
            val hasBtInput = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            if (hasBtInput) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.startBluetoothSco()
                audioManager.isBluetoothScoOn = true
                scoActive = true
                Log.i("WatchVoice", "Legacy BT SCO enabled")
                true
            } else {
                releaseScoAudio()
                false
            }
        }
    }

    @Suppress("DEPRECATION")
    fun releaseScoAudio() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else if (scoActive) {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (e: Exception) {
            Log.w("WatchVoice", "releaseScoAudio error: ${e.message}")
        } finally {
            scoActive = false
        }
    }

    fun speak(text: String, bcp47: String = "en-IN", fallbackEnglishText: String = "") {
        val engine = tts
        if (engine == null || text.isBlank()) return
        if (!ttsReady) {
            Log.i("WatchVoice", "TTS not ready yet; queueing speech len=${text.length}")
            pendingSpeech = Triple(text, bcp47, fallbackEnglishText)
            return
        }

        if (!scoActive) {
            try {
                audioManager.mode = AudioManager.MODE_NORMAL
            } catch (_: Exception) {
            }
        }
        applySpeakerAudioAttributes(useSco = scoActive)

        val tag = bcp47.ifBlank { "en-IN" }
        val primaryLocale = Locale.forLanguageTag(tag)
        val langOnlyLocale = Locale(primaryLocale.language)
        val availPrimary = engine.isLanguageAvailable(primaryLocale)
        val availLangOnly = if (availPrimary < TextToSpeech.LANG_AVAILABLE) {
            engine.isLanguageAvailable(langOnlyLocale)
        } else availPrimary

        val (targetLocale, spokenText) = when {
            availPrimary >= TextToSpeech.LANG_AVAILABLE -> primaryLocale to text
            availLangOnly >= TextToSpeech.LANG_AVAILABLE -> langOnlyLocale to text
            tag == "en-IN" || fallbackEnglishText.isBlank() -> Locale.forLanguageTag("en-IN") to text
            else -> Locale.forLanguageTag("en-IN") to fallbackEnglishText
        }

        val setLangResult = engine.setLanguage(targetLocale)
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val res = engine.speak(spokenText, TextToSpeech.QUEUE_FLUSH, params, "optimint-${System.currentTimeMillis()}")
        Log.i("WatchVoice", "TTS speak req=$tag target=${targetLocale.toLanguageTag()} avail=$availPrimary/$availLangOnly setLang=$setLangResult queueRes=$res sco=$scoActive")
    }

    fun requiredVoicePermissions(useWatchSpeaker: Boolean): Array<String> {
        val list = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (useWatchSpeaker && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        return list.toTypedArray()
    }

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun hasWatchBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun buildRecognizeSpeechIntent(
        language: LanguageOption,
        isOnline: Boolean,
        preferOffline: Boolean = !isOnline
    ): Intent {
        Log.i("WatchVoice", "Building speech intent lang=${language.bcp47} online=$isOnline preferOffline=$preferOffline")
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.bcp47)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.bcp47)
            if (isOnline && language.bcp47 != "en-IN") {
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
            }
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak in ${language.displayName}".toUiSentenceCase())
        }
    }

    fun stopListening() {
        releaseScoAudio()
        val recognizer = speechRecognizer
        speechRecognizer = null
        if (recognizer != null) {
            val stopBlock = {
                runCatching { recognizer.cancel() }
                runCatching { recognizer.destroy() }
                Unit
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                stopBlock()
            } else {
                Handler(Looper.getMainLooper()).post { stopBlock() }
            }
        }
    }

    fun startListening(
        language: LanguageOption = SUPPORTED_LANGUAGES.first(),
        useWatchSpeaker: Boolean = true,
        onStatus: (String) -> Unit,
        onPartialResult: ((String) -> Unit)? = null,
        onPermissionRequired: ((Array<String>) -> Unit)? = null,
        onFallbackIntent: ((Intent) -> Unit)? = null,
        onResult: (VoiceCommandOutcome) -> Unit
    ) {
        if (!hasRecordAudioPermission()) {
            Log.w("WatchVoice", "RECORD_AUDIO permission missing")
            val msg = "Microphone permission needed".toUiSentenceCase()
            onStatus(msg)
            if (onPermissionRequired != null) {
                onPermissionRequired(requiredVoicePermissions(useWatchSpeaker))
            }
            return
        }

        val btGranted = hasWatchBluetoothPermission()
        if (useWatchSpeaker && !btGranted && onPermissionRequired != null) {
            Log.i("WatchVoice", "Requesting BLUETOOTH_CONNECT for watch audio")
            onPermissionRequired(requiredVoicePermissions(true))
            return
        }

        val isOnline = (appContext as? OptiMintApplication)?.connectivityObserver?.checkCurrentlyOnline() ?: false
        val speechIntent = buildRecognizeSpeechIntent(language, isOnline)

        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            Log.w("WatchVoice", "SpeechRecognizer.isRecognitionAvailable=false; falling back to RecognizerIntent activity")
            if (onFallbackIntent != null) {
                onStatus("Opening voice capture...".toUiSentenceCase())
                onFallbackIntent(speechIntent)
            } else {
                val msg = "Voice recognition unavailable on this device.".toUiSentenceCase()
                onStatus(msg)
                speak(msg, language.bcp47)
            }
            return
        }

        scope.launch(Dispatchers.Main.immediate) {
            val scoRouted = if (useWatchSpeaker && btGranted) enableWatchScoAudio() else false
            onStatus(
                (if (scoRouted) "Listening on watch in ${language.displayName}..."
                else "Listening on phone in ${language.displayName}...").toUiSentenceCase()
            )
            Log.i("WatchVoice", "Starting SpeechRecognizer mainThread sco=$scoRouted lang=${language.bcp47} online=$isOnline")

            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            Log.i("WatchVoice", "onReadyForSpeech")
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {
                            onStatus("Translating and processing...".toUiSentenceCase())
                        }

                        override fun onError(error: Int) {
                            releaseScoAudio()
                            val msg = mapSpeechError(error).toUiSentenceCase()
                            Log.w("WatchVoice", "SpeechRecognizer onError code=$error msg=$msg")
                            onStatus(msg)
                            if ((error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_NETWORK) && onFallbackIntent != null) {
                                val fallbackPreferOffline = !((appContext as? OptiMintApplication)?.connectivityObserver?.checkCurrentlyOnline() ?: false)
                                Log.i("WatchVoice", "Retrying via ACTION_RECOGNIZE_SPEECH fallback after code=$error preferOffline=$fallbackPreferOffline")
                                onFallbackIntent(buildRecognizeSpeechIntent(language, isOnline = !fallbackPreferOffline, preferOffline = fallbackPreferOffline))
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            releaseScoAudio()
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val transcript = matches?.firstOrNull()?.trim().orEmpty()
                            Log.i("WatchVoice", "onResults received len=${transcript.length}")
                            if (transcript.isBlank()) {
                                onStatus("No speech heard, try again".toUiSentenceCase())
                                return
                            }
                            scope.launch(Dispatchers.IO) {
                                onPartialResult?.invoke(transcript)
                                val outcome = executeSpokenCommand(transcript, language)
                                speak(outcome.replyText, outcome.detectedLanguage, outcome.englishTranscript)
                                onResult(outcome)
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                            if (partial.isNotBlank()) {
                                Log.i("WatchVoice", "onPartialResults len=${partial.length}")
                                onPartialResult?.invoke(partial)
                            }
                        }
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    startListening(speechIntent)
                }
            } catch (e: Exception) {
                releaseScoAudio()
                Log.w("WatchVoice", "SpeechRecognizer startup failed: ${e.message}")
                if (onFallbackIntent != null) {
                    onFallbackIntent(speechIntent)
                } else {
                    onStatus("Unable to start voice capture, try again".toUiSentenceCase())
                }
            }
        }
    }

    private fun mapSpeechError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_NETWORK -> "Network speech error, try again"
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error, check microphone"
        SpeechRecognizer.ERROR_SERVER -> "Speech server error, try again"
        SpeechRecognizer.ERROR_CLIENT -> "Voice listener reset, try again"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech heard, try again"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice service busy, try again"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline language pack missing"
        else -> "Voice recognition error (code $error), try again"
    }

    fun processTextInLanguage(
        transcript: String,
        language: LanguageOption,
        useWatchSpeaker: Boolean,
        onResult: (VoiceCommandOutcome) -> Unit
    ) {
        if (useWatchSpeaker) enableWatchScoAudio() else releaseScoAudio()
        scope.launch(Dispatchers.IO) {
            val outcome = executeSpokenCommand(transcript, language)
            speak(outcome.replyText, outcome.detectedLanguage, outcome.englishTranscript)
            onResult(outcome)
        }
    }

    suspend fun executeSpokenCommand(
        transcript: String,
        language: LanguageOption = SUPPORTED_LANGUAGES.first()
    ): VoiceCommandOutcome {
        val db = OptiMintDatabase.getInstance(appContext)
        val dao = db.dao()
        val prefs = OptiMintPrefs(appContext)
        val holderId = prefs.holderId
        val api = OptiMintApiClient()
        val app = appContext as? OptiMintApplication
        val isOnline = app?.connectivityObserver?.checkCurrentlyOnline() ?: false

        val initialBalance = dao.countUnspentLeaves(holderId)
        val metrics = dao.getMetrics(holderId) ?: HolderMetricsEntity(holderId)
        val floor = metrics.protectedPrincipalFloorInr.coerceAtLeast(0)
        val initialSurplus = maxOf(0, initialBalance - floor)
        val dueBills = dao.getDueBills(holderId).filter { !it.status.equals("Paid", ignoreCase = true) }

        val contextSnapshot = VoiceContextSnapshot(
            activeLeafBalanceInr = initialBalance,
            protectedPrincipalFloorInr = floor,
            investableSurplusInr = initialSurplus,
            dueBills = dueBills.map {
                DueBillSummary(
                    itemId = it.itemId,
                    title = it.title,
                    amountInr = it.amountInr,
                    dueDate = it.dueDate,
                    billerTag = it.billerTag
                )
            },
            liquidityPreference = prefs.liquidityPreference,
            payoutPreference = prefs.payoutPreference,
            maxHopLimit = TeeKeystoreVault.MAX_HOP_LIMIT,
            isOnline = isOnline,
            pendingOperationSummary = pendingOp?.summaryText.orEmpty()
        )

        val nlu: VoiceNluResult = nluClient.interpretMultilingualVoice(
            transcript = transcript,
            language = language,
            context = contextSnapshot,
            nluEndpoint = prefs.nluEndpoint,
            nluToken = prefs.nluToken
        )

        val detectedLang = nlu.detectedLanguage
        val displayLangObj = SUPPORTED_LANGUAGES.firstOrNull { it.bcp47 == detectedLang } ?: language
        val displayLangLabel = displayLangObj.nativeLabel
        val displaySpoken = if (detectedLang != "en-IN" && nlu.userNativeTranscript.isNotBlank()) {
            nlu.userNativeTranscript
        } else {
            transcript
        }

        when (nlu.action) {
            "CONFIRM_PENDING" -> {
                return confirmPendingOperation(displaySpoken, detectedLang)
            }

            "CANCEL_PENDING" -> {
                return cancelPendingOperation(displaySpoken, detectedLang)
            }

            "CHECK_BALANCE" -> {
                val bal = dao.countUnspentLeaves(holderId)
                val surplus = maxOf(0, bal - floor)
                val reply = nluClient.reconcileSpokenReply(
                    nlu.nativeReply,
                    detectedLang,
                    ExecutionFacts(action = "CHECK_BALANCE", balanceInr = bal, floorInr = floor, surplusInr = surplus)
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = reply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu
                )
            }

            "MINT_VAULT_CASH" -> {
                val amount = nlu.amountInr
                if (amount == null || amount !in 1..50000) {
                    val reply = nluClient.reconcileSpokenReply(
                        "",
                        detectedLang,
                        ExecutionFacts(
                            action = "MINT_VAULT_CASH",
                            balanceInr = initialBalance,
                            floorInr = floor,
                            surplusInr = initialSurplus,
                            errorDetail = nluClient.localizedErrorReply(detectedLang, "INVALID_MINT_AMOUNT")
                        )
                    )
                    return VoiceCommandOutcome(
                        action = "CLARIFY",
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = reply,
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }
                val summary = "Add ₹$amount to vault"
                pendingOp = PendingVoiceOperation.MintVaultCash(
                    amountInr = amount,
                    detectedLang = detectedLang,
                    displayLangLabel = displayLangLabel,
                    summaryText = summary
                )
                return VoiceCommandOutcome(
                    action = "MINT_VAULT_CASH",
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = nluClient.localizedOperationProposalReply(detectedLang, summary),
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    amountInr = amount,
                    awaitsConfirmation = true
                )
            }

            "OPTIBEAM_SEND", "BLE_SEND" -> {
                val amount = nlu.amountInr
                if (amount == null || amount <= 0 || amount > initialBalance) {
                    val errMsg = if (amount == null || amount <= 0) {
                        ""
                    } else {
                        nluClient.localizedErrorReply(detectedLang, "INSUFFICIENT_BALANCE", initialBalance, amount)
                    }
                    val reply = nluClient.reconcileSpokenReply(
                        "",
                        detectedLang,
                        ExecutionFacts(
                            action = if (amount == null || amount <= 0) "CLARIFY" else nlu.action,
                            balanceInr = initialBalance,
                            floorInr = floor,
                            surplusInr = initialSurplus,
                            errorDetail = errMsg
                        )
                    )
                    return VoiceCommandOutcome(
                        action = "CLARIFY",
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = reply,
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }

                val leaves = dao.getUnspentLeaves(holderId, amount)
                val hopTarget = nlu.hopLabel.ifBlank { nlu.targetLabel.take(24).ifBlank { "Nearby contact" } }
                val packet = OptiBeamCodec.buildSignedTransferPacket(leaves, amount, hopTarget)
                if (packet.hopChain.size > TeeKeystoreVault.MAX_HOP_LIMIT) {
                    return VoiceCommandOutcome(
                        action = "CLARIFY",
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = nluClient.localizedErrorReply(detectedLang, "HOP_LIMIT_EXCEEDED"),
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }

                val modeLabel = if (nlu.action == "BLE_SEND") "Bluetooth" else "Optical"
                val summary = "$modeLabel ₹$amount -> $hopTarget (${packet.hopChain.size} of ${TeeKeystoreVault.MAX_HOP_LIMIT} hops)"
                pendingOp = PendingVoiceOperation.SendTransfer(
                    sendAction = nlu.action,
                    amountInr = amount,
                    hopTarget = hopTarget,
                    detectedLang = detectedLang,
                    displayLangLabel = displayLangLabel,
                    summaryText = summary
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = nluClient.localizedOperationProposalReply(detectedLang, summary),
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    amountInr = amount,
                    awaitsConfirmation = true
                )
            }

            "OPEN_RECEIVE_SCANNER" -> {
                val transport = if (nlu.transport == "BLE") "BLE" else "OPTICAL"
                val reply = nluClient.reconcileSpokenReply(
                    nlu.nativeReply,
                    detectedLang,
                    ExecutionFacts(
                        action = "OPEN_RECEIVE_SCANNER",
                        balanceInr = initialBalance,
                        floorInr = floor,
                        surplusInr = initialSurplus,
                        dueSummaryList = transport
                    )
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = reply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    actionRoute = "OPEN_RECEIVE_SCANNER:$transport"
                )
            }

            "CREATE_BILL" -> {
                val amount = nlu.amountInr ?: 250
                val title = nlu.title.ifBlank {
                    nlu.targetLabel.ifBlank { "Utility bill" }
                }.replaceFirstChar { it.uppercase(Locale.ROOT) }
                val dueDate = nlu.dueDate.ifBlank { LocalDate.now().plusDays(3).toString() }
                val tag = nlu.billerTag.ifBlank {
                    title.split(" ").firstOrNull().orEmpty().ifBlank { "Other" }
                }
                val summary = "$title ₹$amount (due $dueDate)"
                pendingOp = PendingVoiceOperation.CreateBill(
                    title = title,
                    amountInr = amount,
                    dueDate = dueDate,
                    billerTag = tag,
                    detectedLang = detectedLang,
                    displayLangLabel = displayLangLabel,
                    summaryText = summary
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = nluClient.localizedOperationProposalReply(detectedLang, summary),
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    amountInr = amount,
                    awaitsConfirmation = true
                )
            }

            "LIST_DUE_BILLS" -> {
                val summary = dueBills.joinToString(", ") { "${it.title} ₹${it.amountInr}" }
                val reply = nluClient.reconcileSpokenReply(
                    nlu.nativeReply,
                    detectedLang,
                    ExecutionFacts(
                        action = "LIST_DUE_BILLS",
                        balanceInr = initialBalance,
                        floorInr = floor,
                        surplusInr = initialSurplus,
                        dueCount = dueBills.size,
                        dueSummaryList = summary
                    )
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = reply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    actionRoute = "OPEN_AUTOPAY"
                )
            }

            "PAY_BILL" -> {
                val match = when {
                    nlu.itemId.isNotBlank() -> dueBills.firstOrNull { it.itemId == nlu.itemId }
                    nlu.targetLabel.isNotBlank() -> {
                        val hit = nluClient.findBestMatchingBill(
                            nlu.targetLabel.lowercase(Locale.ROOT),
                            dueBills.map { DueBillSummary(it.itemId, it.title, it.amountInr, it.dueDate, it.billerTag) }
                        )
                        if (hit != null) dueBills.firstOrNull { it.itemId == hit.itemId } else dueBills.firstOrNull()
                    }
                    else -> dueBills.firstOrNull()
                }
                if (match == null) {
                    val reply = nluClient.reconcileSpokenReply(
                        "",
                        detectedLang,
                        ExecutionFacts(
                            action = "LIST_DUE_BILLS",
                            balanceInr = initialBalance,
                            floorInr = floor,
                            surplusInr = initialSurplus,
                            dueCount = 0
                        )
                    )
                    return VoiceCommandOutcome(
                        action = "LIST_DUE_BILLS",
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = reply,
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }

                if (initialBalance < match.amountInr) {
                    val reply = nluClient.localizedErrorReply(detectedLang, "INSUFFICIENT_BALANCE", initialBalance, match.amountInr)
                    return VoiceCommandOutcome(
                        action = "PAY_BILL",
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = reply,
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }

                val payChannel = if (nlu.channel == "OPTIBEAM_OFFLINE") "OPTIBEAM_OFFLINE" else "WATCH"
                val summary = "Pay ${match.title} ₹${match.amountInr}"
                pendingOp = PendingVoiceOperation.PayBill(
                    bill = match,
                    channel = payChannel,
                    detectedLang = detectedLang,
                    displayLangLabel = displayLangLabel,
                    summaryText = summary
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = nluClient.localizedOperationProposalReply(detectedLang, summary),
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    amountInr = match.amountInr,
                    awaitsConfirmation = true
                )
            }

            "SET_PRINCIPAL_FLOOR" -> {
                val newFloor = nlu.protectedFloorInr ?: nlu.amountInr
                if (newFloor == null || newFloor < 0) {
                    val reply = nluClient.reconcileSpokenReply(
                        "",
                        detectedLang,
                        ExecutionFacts(
                            action = "CLARIFY",
                            balanceInr = initialBalance,
                            floorInr = floor,
                            surplusInr = initialSurplus
                        )
                    )
                    return VoiceCommandOutcome(
                        action = "CLARIFY",
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = reply,
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }
                val summary = "Protected floor ₹$newFloor"
                pendingOp = PendingVoiceOperation.SetPrincipalFloor(
                    newFloorInr = newFloor,
                    detectedLang = detectedLang,
                    displayLangLabel = displayLangLabel,
                    summaryText = summary
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = nluClient.localizedOperationProposalReply(detectedLang, summary),
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    pendingFloorInr = newFloor,
                    awaitsConfirmation = true
                )
            }

            "INVEST_IDLE_SURPLUS" -> {
                val chosenLiquidity = nlu.liquidityPreference.ifBlank { prefs.liquidityPreference }
                val chosenPayout = nlu.payoutPreference.ifBlank { prefs.payoutPreference }
                if (nlu.liquidityPreference.isNotBlank()) prefs.liquidityPreference = chosenLiquidity
                if (nlu.payoutPreference.isNotBlank()) prefs.payoutPreference = chosenPayout

                val dynamicSurplus = maxOf(0, initialBalance - floor)
                val requested = nlu.amountInr
                if (dynamicSurplus <= 0) {
                    val reply = nluClient.reconcileSpokenReply(
                        "",
                        detectedLang,
                        ExecutionFacts(
                            action = "INVEST_IDLE_SURPLUS",
                            balanceInr = initialBalance,
                            floorInr = floor,
                            surplusInr = 0
                        )
                    )
                    return VoiceCommandOutcome(
                        action = nlu.action,
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = reply,
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }
                if (requested != null && requested > dynamicSurplus) {
                    val reply = nluClient.localizedErrorReply(detectedLang, "INSUFFICIENT_BALANCE", dynamicSurplus, requested)
                    return VoiceCommandOutcome(
                        action = "CLARIFY",
                        spokenTranscript = displaySpoken,
                        englishTranscript = nlu.englishTranscript,
                        replyText = reply,
                        languageLabel = displayLangLabel,
                        detectedLanguage = detectedLang,
                        usedCloudNlu = nlu.usedCloudNlu
                    )
                }

                val investAmount = requested ?: dynamicSurplus
                val duration = (nlu.durationMonths ?: 12).coerceIn(3, 60)
                val goal = nlu.financialGoal.ifBlank { "Low risk steady return" }
                val riskPref = nlu.riskPreference
                val forecast = InvestmentPredictor.computeForecast(
                    investmentAmountInr = investAmount,
                    durationMonths = duration,
                    financialGoal = goal,
                    preferenceQuery = "$transcript ${nlu.englishTranscript}",
                    riskPreference = riskPref
                )
                val bestOption = forecast.rankedOptions.first()
                val summary = "${bestOption.title} ₹$investAmount ($duration m)"

                pendingOp = PendingVoiceOperation.Invest(
                    option = bestOption,
                    amountInr = investAmount,
                    floorInr = floor,
                    durationMonths = duration,
                    riskPreference = riskPref,
                    financialGoal = goal,
                    liquidityPreference = chosenLiquidity,
                    payoutPreference = chosenPayout,
                    detectedLang = detectedLang,
                    displayLangLabel = displayLangLabel,
                    summaryText = summary
                )

                val proposalReply = nluClient.localizedInvestmentProposalReply(
                    lang = detectedLang,
                    planTitle = bestOption.title,
                    riskTier = bestOption.riskTier,
                    annualRatePct = bestOption.expectedAnnualRatePct,
                    amountInr = investAmount,
                    durationMonths = duration,
                    projectedReturnInr = bestOption.projectedReturnInr,
                    floorInr = floor
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = proposalReply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    actionRoute = "STAGE_INVEST:$investAmount",
                    amountInr = investAmount,
                    durationMonths = duration,
                    financialGoal = goal,
                    riskPreference = riskPref,
                    pendingFloorInr = floor,
                    liquidityPreference = chosenLiquidity,
                    payoutPreference = chosenPayout,
                    awaitsConfirmation = true,
                    configuredPlan = bestOption
                )
            }

            "SYNC_NOW" -> {
                SyncWorker.enqueueImmediate(appContext)
                if (isOnline) {
                    try {
                        val snap = api.fetchState(prefs.apiBaseUrl, holderId)
                        dao.upsertDueBills(snap.dueBills)
                    } catch (_: Exception) {
                    }
                }
                val pending = dao.getAllPendingSync().size
                val reply = nluClient.reconcileSpokenReply(
                    nlu.nativeReply,
                    detectedLang,
                    ExecutionFacts(
                        action = "SYNC_NOW",
                        balanceInr = initialBalance,
                        floorInr = floor,
                        surplusInr = initialSurplus,
                        pendingCount = pending
                    )
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = reply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    actionRoute = "SYNC_NOW"
                )
            }

            "TEST_REPLAY_GUARD" -> {
                var spentLeaf = dao.getMostRecentSpentLeaf(holderId)
                if (spentLeaf == null) {
                    val sample = dao.getUnspentLeaves(holderId, 1).firstOrNull()
                    if (sample != null) {
                        dao.burnNoncesAtomically(
                            holderId = holderId,
                            voucherId = sample.voucherId,
                            nonces = listOf(sample.nonce),
                            amountInr = 1,
                            hopChain = listOf(holderId, "REPLAY_AUDIT"),
                            isIncomingTransfer = false,
                            note = "Replay guard baseline spend"
                        )
                        spentLeaf = sample
                    }
                }
                var blockedTotal = metrics.blockedReplayCount
                if (spentLeaf != null) {
                    val replayResult = dao.burnNoncesAtomically(
                        holderId = holderId,
                        voucherId = spentLeaf.voucherId,
                        nonces = listOf(spentLeaf.nonce),
                        amountInr = 1,
                        hopChain = listOf(holderId, "REPLAY_TEST"),
                        isIncomingTransfer = false,
                        note = "Replay guard test"
                    )
                    if (replayResult is AtomicBurnResult.ReplayBlocked) {
                        blockedTotal = replayResult.blockedReplayCount
                    }
                }
                val balAfter = dao.countUnspentLeaves(holderId)
                val reply = nluClient.reconcileSpokenReply(
                    nlu.nativeReply,
                    detectedLang,
                    ExecutionFacts(
                        action = "TEST_REPLAY_GUARD",
                        balanceInr = balAfter,
                        floorInr = floor,
                        surplusInr = maxOf(0, balAfter - floor),
                        blockedReplayCount = blockedTotal
                    )
                )
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = reply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu
                )
            }

            "ANSWER_FINANCIAL_QUESTION" -> {
                val queryAmount = (nlu.amountInr ?: initialSurplus.takeIf { it > 0 } ?: initialBalance).coerceAtLeast(0)
                val queryDuration = (nlu.durationMonths ?: 12).coerceIn(3, 60)
                val queryLower = "$transcript ${nlu.englishTranscript} ${nlu.financialGoal}".lowercase(Locale.ROOT)
                val wantsGold = queryLower.contains("jewel") || queryLower.contains("gold") ||
                    queryLower.contains("thangam") || queryLower.contains("தங்கம்") || queryLower.contains("நகை") ||
                    queryLower.contains("सोना") || queryLower.contains("బంగారం") || queryLower.contains("സ്വർണം") || queryLower.contains("ಚಿನ್ನ")
                val wantsMutual = queryLower.contains("mutual") || queryLower.contains("sip")
                val resolvedRisk = when {
                    wantsGold || wantsMutual -> "Moderate risk"
                    nlu.riskPreference.isNotBlank() -> nlu.riskPreference
                    else -> "Lower risk"
                }
                val forecast = InvestmentPredictor.computeForecast(
                    investmentAmountInr = maxOf(queryAmount, 500),
                    durationMonths = queryDuration,
                    financialGoal = if (wantsGold) "Gold savings" else "Weekly capital protection",
                    preferenceQuery = if (wantsGold) "gold jewel" else queryLower,
                    riskPreference = resolvedRisk
                )
                val picked = when {
                    wantsGold -> forecast.rankedOptions.firstOrNull { it.id == "gold_jewellery_reserve" } ?: forecast.rankedOptions.first()
                    wantsMutual -> forecast.rankedOptions.firstOrNull { it.id == "balanced_hybrid_fund" } ?: forecast.rankedOptions.first()
                    else -> forecast.rankedOptions.first()
                }
                val yearlyReturn = ((queryAmount * (picked.expectedAnnualRatePct / 100f))).toInt()
                val monthlyReturn = maxOf(1, kotlin.math.round(yearlyReturn / 12.0).toInt())
                val weeklyReturn = maxOf(1, kotlin.math.round(yearlyReturn / 52.0).toInt())

                val reply = if (nlu.usedCloudNlu && nlu.nativeReply.isNotBlank()) {
                    nluClient.reconcileSpokenReply(
                        nlu.nativeReply,
                        detectedLang,
                        ExecutionFacts(
                            action = "ANSWER_FINANCIAL_QUESTION",
                            balanceInr = initialBalance,
                            floorInr = floor,
                            surplusInr = initialSurplus,
                            amountInr = queryAmount
                        )
                    )
                } else {
                    nluClient.localizedAssetReturnAnswer(
                        lang = detectedLang,
                        assetTitle = picked.title,
                        principalProtected = picked.principalProtected,
                        annualRatePct = picked.expectedAnnualRatePct,
                        amountInr = queryAmount,
                        weeklyReturnInr = if (queryAmount > 0) weeklyReturn else 0,
                        monthlyReturnInr = if (queryAmount > 0) monthlyReturn else 0,
                        yearlyReturnInr = if (queryAmount > 0) yearlyReturn else 0,
                        floorInr = floor
                    )
                }
                return VoiceCommandOutcome(
                    action = nlu.action,
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = reply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu,
                    amountInr = queryAmount,
                    durationMonths = queryDuration,
                    financialGoal = if (wantsGold) "Gold savings" else nlu.financialGoal,
                    riskPreference = resolvedRisk,
                    configuredPlan = picked
                )
            }

            else -> {
                val reply = nluClient.reconcileSpokenReply(
                    nlu.nativeReply,
                    detectedLang,
                    ExecutionFacts(
                        action = "CLARIFY",
                        balanceInr = initialBalance,
                        floorInr = floor,
                        surplusInr = initialSurplus
                    )
                )
                return VoiceCommandOutcome(
                    action = "CLARIFY",
                    spokenTranscript = displaySpoken,
                    englishTranscript = nlu.englishTranscript,
                    replyText = reply,
                    languageLabel = displayLangLabel,
                    detectedLanguage = detectedLang,
                    usedCloudNlu = nlu.usedCloudNlu
                )
            }
        }
    }

    fun shutdown() {
        releaseScoAudio()
        val recognizer = speechRecognizer
        speechRecognizer = null
        if (recognizer != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                recognizer.destroy()
            } else {
                Handler(Looper.getMainLooper()).post { recognizer.destroy() }
            }
        }
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
